package com.hyperline.tune

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnState { DISCONNECTED, CONNECTING, INITIALIZING, WAITING_ECU, CONNECTED, RECONNECTING, ERROR }
data class Status(val state: ConnState, val text: String)
data class RecInfo(val name: String, val rows: Int)

sealed class Q {
    class Ok(val msgs: List<List<Int>>) : Q()
    object NoData : Q()
    class Err(val text: String) : Q()
}

data class DtcItem(val code: String, val desc: String, val status: String)
data class DtcReport(
    val items: List<DtcItem> = emptyList(),
    val milOn: Boolean? = null,
    val ecuCount: Int? = null,
    val freezeAvailable: Boolean? = null,
    val freezeDtc: String? = null,
    val freezeValues: List<Pair<String, String>> = emptyList(),
    val notes: List<String> = emptyList(),
    val error: String? = null,
    val monitors: List<Pair<String, String>> = emptyList(),
)
data class ClearResult(val ok: Boolean, val message: String)
data class VinResult(val vin: String?, val error: String?)

class ObdManager(private val ctx: Context, private val s: Settings) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val io = Mutex()
    @Volatile private var tr: Transport? = null
    private var job: Job? = null
    @Volatile private var userStop = false
    @Volatile private var can = true
    private var t0 = 0L

    val status = MutableStateFlow(Status(ConnState.DISCONNECTED, "Not connected"))
    val values = MutableStateFlow<Map<Param, Reading>>(emptyMap())
    val maxBoost = MutableStateFlow<Double?>(null)
    val vin = MutableStateFlow<String?>(s.vinDetected.value.ifBlank { null })
    val history = MutableStateFlow<List<Sample>>(emptyList())
    val recording = MutableStateFlow<RecInfo?>(null)
    val supported = MutableStateFlow<Set<Int>>(emptySet())

    private val ring = ArrayDeque<Sample>()
    private val recLock = Any()
    private var writer: BufferedWriter? = null
    private var recName = ""
    private var recRows = 0
    private var lastRecT = -1_000_000L

    // ---------------------------------------------------------------- connection

    fun connect(t: Target) {
        disconnect(silent = true)
        userStop = false
        t0 = android.os.SystemClock.elapsedRealtime()
        ring.clear(); history.value = emptyList(); maxBoost.value = null
        job = scope.launch { session(t) }
    }

    fun disconnect(silent: Boolean = false) {
        userStop = true
        job?.cancel(); job = null
        try { tr?.close() } catch (_: Exception) {}
        stopRecording()
        values.value = emptyMap()
        if (!silent) status.value = Status(ConnState.DISCONNECTED, "Disconnected")
    }

    fun resetMax() { maxBoost.value = null }

    private suspend fun session(t: Target) {
        var attempt = 0
        var lastError = ""
        while (currentCoroutineContext().isActive) {
            try {
                status.value = Status(if (attempt == 0) ConnState.CONNECTING else ConnState.RECONNECTING, "Connecting to ${t.name}…")
                val x: Transport = if (t.ble) BleTransport(ctx) else ClassicTransport(ctx)
                tr = x
                x.open(t.address)
                val info = initElm(t)
                attempt = 0
                status.value = Status(ConnState.CONNECTED, info)
                if (s.autoRecord.value && recording.value == null) startRecording()
                pollLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            } finally {
                try { tr?.close() } catch (_: Exception) {}
                tr = null
                values.value = emptyMap()
            }
            if (userStop) return
            if (!s.autoReconnect.value) { status.value = Status(ConnState.ERROR, lastError); return }
            attempt++
            if (attempt > 6) { status.value = Status(ConnState.ERROR, "Gave up after 6 attempts: $lastError"); return }
            status.value = Status(ConnState.RECONNECTING, "Link lost ($lastError). Retry $attempt/6…")
            delay(minOf(1500L * attempt, 8000L))
        }
    }

    private suspend fun cmdText(cmd: String, timeout: Long): String {
        val x = tr ?: throw IOException("Not connected")
        x.clear()
        x.write((cmd + "\r").toByteArray())
        return x.readPrompt(timeout).replace("SEARCHING...", "").trim()
    }

    private val ERR = listOf("UNABLE TO CONNECT", "CAN ERROR", "BUS INIT: ERROR", "BUS ERROR", "BUS BUSY",
        "FB ERROR", "DATA ERROR", "BUFFER FULL", "STOPPED", "ACT ALERT", "LV RESET")

    private suspend fun query(cmd: String, timeout: Long = 3000): Q {
        val raw = cmdText(cmd, timeout)
        val up = raw.uppercase()
        val msgs = Parse.messages(raw)
        if (msgs.isNotEmpty()) return Q.Ok(msgs)
        if (up.contains("NO DATA")) return Q.NoData
        for (e in ERR) if (up.contains(e)) return Q.Err(e.lowercase().replaceFirstChar { it.uppercase() })
        if (up.contains("?")) return Q.Err("Adapter did not understand '$cmd'")
        return Q.Err(if (up.isBlank()) "Empty response" else up.take(40))
    }

    private suspend fun initElm(t: Target): String {
        val x = tr ?: throw IOException("Not connected")
        status.value = Status(ConnState.INITIALIZING, "Initialising ELM327…")
        x.clear()
        var ver = ""
        try {
            ver = cmdText("ATZ", 6000)
        } catch (_: ObdTimeout) {
            try { ver = cmdText("ATI", 4000) } catch (_: ObdTimeout) {
                throw IOException("The adapter did not answer. Is it an ELM327-compatible OBD-II adapter?")
            }
        }
        ver = ver.lines().map { it.trim() }.firstOrNull { it.contains("ELM", true) } ?: "ELM327-compatible"
        for (c in listOf("ATE0", "ATL0", "ATH0", "ATS1", "ATAT1", "ATSP0")) {
            try { cmdText(c, 2500) } catch (_: ObdTimeout) { /* some clones ignore commands */ }
        }
        // Wait for the ECU (ignition must be on).
        var sup = emptySet<Int>()
        while (true) {
            status.value = Status(ConnState.WAITING_ECU, "Adapter OK ($ver). Waiting for ECU – switch ignition ON…")
            val r = try { query("0100", 12000) } catch (_: ObdTimeout) { Q.Err("timeout") }
            if (r is Q.Ok) {
                val d = Parse.pidData(r.msgs, 0x41, 0x00)
                if (d != null && d.size >= 4) { sup = bits(0, d); break }
            }
            delay(2000)
        }
        // Protocol
        var protoNum = 0
        var protoName = ""
        try {
            val p = cmdText("ATDPN", 2000).trim().uppercase().removePrefix("A")
            protoNum = p.firstOrNull()?.digitToIntOrNull(16) ?: 0
            protoName = when (protoNum) {
                1 -> "SAE J1850 PWM"; 2 -> "SAE J1850 VPW"; 3 -> "ISO 9141-2"; 4 -> "ISO 14230 KWP (slow)"
                5 -> "ISO 14230 KWP (fast)"; 6 -> "CAN 11/500"; 7 -> "CAN 29/500"; 8 -> "CAN 11/250"; 9 -> "CAN 29/250"
                else -> ""
            }
        } catch (_: ObdTimeout) {}
        can = protoNum == 0 || protoNum in 6..9
        // Supported PID bitmaps
        val all = HashSet(sup)
        for (base in listOf(0x20, 0x40, 0x60)) {
            if (!all.contains(base)) break
            val r = try { query("01%02X".format(base), 4000) } catch (_: ObdTimeout) { break }
            if (r !is Q.Ok) break
            val d = Parse.pidData(r.msgs, 0x41, base) ?: break
            if (d.size < 4) break
            all.addAll(bits(base, d))
        }
        supported.value = all
        // VIN (optional)
        try {
            val r = query("0902", 6000)
            if (r is Q.Ok) Parse.vin(r.msgs)?.let { vin.value = it; s.vinDetected.value = it }
        } catch (_: ObdTimeout) {}
        return "CONNECTED · $ver" + (if (protoName.isNotEmpty()) " · $protoName" else "") +
            " · ${all.count { it in 0x01..0x80 }} PIDs"
    }

    private fun bits(base: Int, d: IntArray): Set<Int> {
        val out = HashSet<Int>()
        for (i in 0 until 32) {
            val byte = d[i / 8]
            if ((byte shr (7 - i % 8)) and 1 == 1) out.add(base + i + 1)
        }
        return out
    }

    // ---------------------------------------------------------------- live polling

    private suspend fun pollLoop() {
        val cur = HashMap<Param, Reading>()
        val dead = HashSet<Int>()
        val noData = HashMap<Int, Int>()
        val sup = supported.value
        val adapterVoltageUseful = !sup.contains(0x42)
        var cycle = 0
        var fails = 0
        while (currentCoroutineContext().isActive) {
            for (sp in Pids.SPECS) {
                if (cycle % sp.every != 0) continue
                if (!sup.contains(sp.pid) || dead.contains(sp.pid)) continue
                if (sp.unless >= 0 && sup.contains(sp.unless) && !dead.contains(sp.unless)) continue
                val r = try {
                    io.withLock { query("01%02X".format(sp.pid), 2500) }
                } catch (_: ObdTimeout) {
                    fails++
                    if (fails >= 4) throw IOException("ECU/adapter stopped answering")
                    continue
                }
                when (r) {
                    is Q.Ok -> {
                        fails = 0
                        val d = Parse.pidData(r.msgs, 0x41, sp.pid)
                        if (d != null && d.size >= sp.minLen) {
                            val outs = sp.decode(d)
                            for (p in sp.outs) if (outs.none { it.first == p }) cur.remove(p)
                            for ((p, rd) in outs) cur[p] = rd
                        }
                        noData[sp.pid] = 0
                    }
                    is Q.NoData -> {
                        fails = 0
                        val n = (noData[sp.pid] ?: 0) + 1
                        noData[sp.pid] = n
                        if (n >= 3) { dead.add(sp.pid); for (p in sp.outs) cur.remove(p) }
                    }
                    is Q.Err -> {
                        fails++
                        if (fails >= 6) throw IOException(r.text)
                    }
                }
            }
            if (adapterVoltageUseful && cycle % 10 == 0) {
                try {
                    val txt = io.withLock { cmdText("ATRV", 1500) }
                    val v = Regex("([0-9]+(\\.[0-9]+)?)").find(txt)?.groupValues?.get(1)?.toDoubleOrNull()
                    if (v != null && v in 5.0..32.0) cur[Param.VOLTAGE_ADAPTER] = Reading(v) else cur.remove(Param.VOLTAGE_ADAPTER)
                } catch (_: ObdTimeout) {}
            }
            derive(cur)
            publish(cur)
            cycle++
            delay(s.refreshMs.value.toLong())
        }
    }

    private fun derive(cur: MutableMap<Param, Reading>) {
        val map = cur[Param.MAP]; val baro = cur[Param.BARO]; val rq = cur[Param.REQ_BOOST_ABS]
        if (map != null && baro != null) cur[Param.BOOST] = Reading((map.v - baro.v) / 100.0, Src.CALCULATED)
        else cur.remove(Param.BOOST)
        if (rq != null && baro != null) cur[Param.REQ_BOOST] = Reading((rq.v - baro.v) / 100.0, Src.ECU_REQUESTED)
        else cur.remove(Param.REQ_BOOST)
        val b = cur[Param.BOOST]
        if (b != null) { val m = maxBoost.value; if (m == null || b.v > m) maxBoost.value = b.v }
    }

    private fun publish(cur: Map<Param, Reading>) {
        val snap = HashMap(cur)
        values.value = snap
        val t = android.os.SystemClock.elapsedRealtime() - t0
        val sample = Sample(t, FloatArray(Cols.all.size) { i -> snap[Cols.all[i].param]?.v?.toFloat() ?: Float.NaN })
        ring.addLast(sample)
        while (ring.size > 900) ring.removeFirst()
        history.value = ArrayList(ring)
        synchronized(recLock) {
            val w = writer
            if (w != null && t - lastRecT >= s.logIntervalMs.value) {
                lastRecT = t
                try {
                    w.write(LogIO.row(t, snap)); w.newLine(); w.flush()
                    recRows++
                    recording.value = RecInfo(recName, recRows)
                } catch (_: IOException) { /* disk full etc. – keep driving, stop logging */ stopRecordingLocked() }
            }
        }
    }

    // ---------------------------------------------------------------- recording

    fun startRecording(): Boolean = synchronized(recLock) {
        if (writer != null) return true
        try {
            val name = "hyperline_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
            val f = File(LogIO.dir(ctx), name)
            val w = BufferedWriter(FileWriter(f))
            w.write(LogIO.header()); w.newLine(); w.flush()
            writer = w; recName = name; recRows = 0; lastRecT = -1_000_000L
            recording.value = RecInfo(name, 0)
            true
        } catch (_: IOException) { false }
    }

    fun stopRecording() { synchronized(recLock) { stopRecordingLocked() } }

    private fun stopRecordingLocked() {
        try { writer?.flush(); writer?.close() } catch (_: IOException) {}
        writer = null
        recording.value = null
    }

    // ---------------------------------------------------------------- diagnostics

    private fun connected() = status.value.state == ConnState.CONNECTED && tr != null

    suspend fun readVin(): VinResult = withContext(Dispatchers.IO) {
        if (!connected()) return@withContext VinResult(null, "Not connected to the ECU.")
        try {
            val r = io.withLock { query("0902", 6000) }
            when (r) {
                is Q.Ok -> {
                    val v = Parse.vin(r.msgs)
                    if (v != null) { vin.value = v; s.vinDetected.value = v; VinResult(v, null) }
                    else VinResult(null, "The ECU answered, but the reply did not contain a valid VIN.")
                }
                is Q.NoData -> VinResult(null, "This ECU does not provide the VIN over OBD-II. Enter it manually.")
                is Q.Err -> VinResult(null, r.text)
            }
        } catch (e: Exception) { VinResult(null, e.message ?: "Read failed") }
    }

    suspend fun readDtcs(): DtcReport = withContext(Dispatchers.IO) {
        if (!connected()) return@withContext DtcReport(error = "Not connected to the ECU. Connect the adapter first.")
        try {
            io.withLock {
                val notes = ArrayList<String>()
                var mil: Boolean? = null
                var cnt: Int? = null
                var mons: List<Pair<String, String>> = emptyList()
                val st = query("0101", 3000)
                if (st is Q.Ok) {
                    val d = Parse.pidData(st.msgs, 0x41, 0x01)
                    if (d != null && d.isNotEmpty()) { mil = (d[0] and 0x80) != 0; cnt = d[0] and 0x7F; mons = monitors(d) }
                }
                val found = LinkedHashMap<String, MutableList<String>>()
                suspend fun readMode(cmd: String, header: Int, label: String) {
                    when (val r = query(cmd, 5000)) {
                        is Q.Ok -> {
                            val neg = Parse.negative(r.msgs, cmd.take(2).toInt(16))
                            if (neg != null) notes.add("$label codes: ECU refused (${Parse.nrc(neg)}).")
                            else for (c in Parse.parseDtcs(r.msgs, header, can)) found.getOrPut(c) { ArrayList() }.add(label)
                        }
                        is Q.NoData -> if (label == "Permanent") notes.add("Permanent codes: no answer (not supported by this ECU, or none).")
                        is Q.Err -> notes.add("$label codes: ${r.text}")
                    }
                }
                readMode("03", 0x43, "Stored")
                readMode("07", 0x47, "Pending")
                readMode("0A", 0x4A, "Permanent")
                // Freeze frame
                var ffDtc: String? = null
                var ffAvail: Boolean? = null
                val ffVals = ArrayList<Pair<String, String>>()
                val ff = query("0202", 3000)
                if (ff is Q.Ok) {
                    val d = Parse.pidData(ff.msgs, 0x42, 0x02)
                    if (d != null && d.size >= 3) {
                        if (d[1] == 0 && d[2] == 0) ffAvail = false
                        else {
                            ffAvail = true
                            ffDtc = Dtc.decode(d[1], d[2])
                            for (pid in listOf(0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11)) {
                                val sp = Pids.SPECS.first { it.pid == pid }
                                val rr = query("02%02X00".format(pid), 3000)
                                if (rr is Q.Ok) {
                                    val dd = Parse.pidData(rr.msgs, 0x42, pid, skip = 1)
                                    if (dd != null && dd.size >= sp.minLen) {
                                        for ((p, rd) in sp.decode(dd)) ffVals.add(p.label to "%.1f %s".format(rd.v, p.unit).trim())
                                    }
                                }
                            }
                        }
                    } else ffAvail = false
                } else if (ff is Q.NoData) ffAvail = false
                val items = found.map { (code, sts) -> DtcItem(code, Dtc.describe(code), sts.distinct().joinToString(" + ")) }
                if (cnt != null && cnt != items.count { it.status.contains("Stored") } && cnt > 0 && items.isEmpty())
                    notes.add("The ECU reports $cnt confirmed code(s) but did not return them via Mode 03.")
                DtcReport(items, mil, cnt, ffAvail, ffDtc, ffVals, notes, monitors = mons)
            }
        } catch (e: ObdTimeout) {
            DtcReport(error = "The adapter stopped answering while reading codes.")
        } catch (e: IOException) {
            DtcReport(error = e.message ?: "Communication error")
        }
    }

    private fun monitors(d: IntArray): List<Pair<String, String>> {
        if (d.size < 4) return emptyList()
        val b = d[1]; val c = d[2]; val dd = d[3]
        val out = ArrayList<Pair<String, String>>()
        fun add(name: String, sup: Boolean, incomplete: Boolean) {
            if (name.isNotEmpty() && sup) out.add(name to if (incomplete) "Not ready" else "Ready")
        }
        add("Misfire", (b and 0x01) != 0, (b and 0x10) != 0)
        add("Fuel system", (b and 0x02) != 0, (b and 0x20) != 0)
        add("Components", (b and 0x04) != 0, (b and 0x40) != 0)
        val spark = (b and 0x08) == 0
        val names = if (spark) listOf("Catalyst", "Heated catalyst", "EVAP system", "Secondary air", "A/C refrigerant", "O2 sensor", "O2 sensor heater", "EGR / VVT")
        else listOf("NMHC catalyst", "NOx / SCR", "", "Boost pressure", "", "Exhaust gas sensor", "PM filter", "EGR / VVT")
        for (i in 0..7) add(names[i], ((c shr i) and 1) == 1, ((dd shr i) and 1) == 1)
        return out
    }

    /** Collects raw adapter/ECU answers into a text file so support for this car can be built on facts. */
    suspend fun ecuReport(): Pair<File?, String> = withContext(Dispatchers.IO) {
        if (!connected()) return@withContext Pair<File?, String>(null, "Connect to the ECU first (ignition ON).")
        try {
            io.withLock {
                suspend fun raw(cmd: String, to: Long = 3000): String =
                    try { cmdText(cmd, to).replace('\r', ' ').replace('\n', ' ').trim() } catch (_: ObdTimeout) { "TIMEOUT" }
                val sb = StringBuilder()
                sb.appendLine("HyperLine TUNE 1.1.0 – ECU report")
                sb.appendLine("Date: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
                sb.appendLine("Vehicle profile: " + Vehicles.selected.title)
                sb.appendLine("Vehicle ECU label: " + Vehicles.selected.ecu)
                sb.appendLine("Status: " + status.value.text)
                sb.appendLine("Adapter ATI: " + raw("ATI"))
                sb.appendLine("Protocol ATDP: " + raw("ATDP"))
                sb.appendLine("Protocol number ATDPN: " + raw("ATDPN"))
                sb.appendLine("Adapter voltage ATRV: " + raw("ATRV"))
                sb.appendLine("VIN (app): " + (vin.value ?: "N/A"))
                val sup = supported.value.sorted()
                sb.appendLine("Supported Mode 01 PIDs (" + sup.size + "): " + sup.joinToString(" ") { "%02X".format(it) })
                sb.appendLine()
                sb.appendLine("--- raw Mode 01 answers for every advertised PID ---")
                for (p in sup) { if (p == 0x00 || p == 0x20 || p == 0x40 || p == 0x60 || p == 0x80) continue
                    sb.appendLine("01%02X -> %s".format(p, raw("01%02X".format(p), 2500))) }
                sb.appendLine()
                sb.appendLine("--- probes for PIDs of interest (also if not advertised) ---")
                for (p in listOf(0x33, 0x23, 0x24, 0x44, 0x5C, 0x6F, 0x70, 0x78)) if (p !in sup) sb.appendLine("01%02X -> %s".format(p, raw("01%02X".format(p), 2500)))
                sb.appendLine()
                sb.appendLine("--- other modes ---")
                for (c in listOf("0900", "0902", "0904", "090A", "0600", "0101", "03", "07", "0A")) sb.appendLine("$c -> " + raw(c, 5000))
                val f = File(LogIO.dir(ctx), "ecu_report_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt")
                f.writeText(sb.toString())
                Pair<File?, String>(f, "Report saved (" + sb.lines().size + " lines).")
            }
        } catch (e: Exception) { Pair<File?, String>(null, e.message ?: "Report failed") }
    }

    suspend fun clearDtcs(): ClearResult = withContext(Dispatchers.IO) {
        if (!connected()) return@withContext ClearResult(false, "Not connected to the ECU.")
        try {
            io.withLock {
                when (val r = query("04", 6000)) {
                    is Q.Ok -> {
                        val neg = Parse.negative(r.msgs, 0x04)
                        when {
                            neg != null -> ClearResult(false, "ECU refused to clear codes: ${Parse.nrc(neg)}.")
                            r.msgs.any { it.isNotEmpty() && it[0] == 0x44 } -> ClearResult(true, "ECU accepted the clear command.")
                            else -> ClearResult(false, "Unexpected ECU reply to the clear command.")
                        }
                    }
                    is Q.NoData -> ClearResult(false, "The ECU did not answer the clear command.")
                    is Q.Err -> ClearResult(false, "Clear failed: ${r.text}")
                }
            }
        } catch (e: Exception) { ClearResult(false, e.message ?: "Clear failed") }
    }
}
