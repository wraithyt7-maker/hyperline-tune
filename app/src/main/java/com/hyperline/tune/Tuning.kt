package com.hyperline.tune

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class Chan(val title: String, val cols: List<Pair<String, Color>>, val unit: String, val note: String? = null)

private val CHANS = listOf(
    Chan("Boost", listOf("boost_actual_bar_calc" to Red, "boost_requested_bar" to Color.White), "bar (gauge)"),
    Chan("Intake air", listOf("intake_air_c" to Red), "°C"),
    Chan("Timing", listOf("timing_deg" to Red), "° BTDC"),
    Chan("Lambda", listOf("lambda_measured" to Red, "lambda_commanded" to Color.White), "λ"),
    Chan("Fuel press.", listOf("fuel_pressure_bar" to Red), "bar"),
    Chan("Load", listOf("load_pct" to Red), "%"),
    Chan("RPM", listOf("rpm" to Red), "rpm"),
    Chan("Knock", emptyList(), "", "N/A – knock retard is not exposed by standard OBD-II. Reading it needs a verified VAG-specific diagnostic protocol, which this app does not fake."),
)

fun shareCsv(ctx: Context, f: File, mime: String = "text/csv") {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
    val i = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, "Export log (CSV)").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun colOf(data: List<Sample>, name: String): FloatArray {
    val ix = Cols.idx(name)
    val step = maxOf(1, data.size / 700)
    val out = ArrayList<Float>()
    var i = 0
    while (i < data.size) { out.add(data[i].v[ix]); i += step }
    return out.toFloatArray()
}

private fun peak(data: List<Sample>, name: String): Pair<Float, Sample>? {
    val ix = Cols.idx(name)
    var best: Sample? = null
    for (s in data) { val v = s.v[ix]; if (!v.isNaN() && (best == null || v > best.v[ix])) best = s }
    return best?.let { it.v[ix] to it }
}

private fun minOfCol(data: List<Sample>, name: String): Float? {
    val ix = Cols.idx(name)
    return data.map { it.v[ix] }.filter { !it.isNaN() }.minOrNull()
}

private fun stats(data: List<Sample>): List<Pair<String, String>> {
    fun v(x: Float?, f: String = "%.1f", u: String = "") = if (x == null) "N/A" else f.format(x) + u
    val iRpm = Cols.idx("rpm"); val iA = Cols.idx("boost_actual_bar_calc"); val iR = Cols.idx("boost_requested_bar")
    val pb = peak(data, "boost_actual_bar_calc")
    var dev: Float? = null
    var above = 0L
    for ((k, s) in data.withIndex()) {
        val a = s.v[iA]; val r = s.v[iR]
        if (!a.isNaN() && !r.isNaN()) { val d = a - r; if (dev == null || kotlin.math.abs(d) > kotlin.math.abs(dev)) dev = d }
        if (!a.isNaN() && S.alarmOn.value && a >= S.alarmBar.value && k > 0) above += s.t - data[k - 1].t
    }
    val dur = if (data.size > 1) (data.last().t - data.first().t) / 1000.0 else 0.0
    return listOf(
        "Samples / duration" to "${data.size} / ${"%.0f".format(dur)} s",
        "Peak boost (calculated)" to (pb?.let { "%.2f bar @ %s rpm".format(it.first, if (it.second.v[iRpm].isNaN()) "N/A" else "%.0f".format(it.second.v[iRpm])) } ?: "N/A"),
        "Peak requested boost (ECU)" to v(peak(data, "boost_requested_bar")?.first, "%.2f", " bar"),
        "Largest actual − requested" to v(dev, "%+.2f", " bar"),
        "Time above boost alarm" to if (S.alarmOn.value && pb != null) "%.1f s".format(above / 1000.0) else "N/A",
        "Max intake air temp" to v(peak(data, "intake_air_c")?.first, "%.0f", " °C"),
        "Max coolant / oil temp" to v(peak(data, "coolant_c")?.first, "%.0f") + " / " + v(peak(data, "oil_c")?.first, "%.0f", " °C"),
        "Max EGT" to v(peak(data, "egt_c")?.first, "%.0f", " °C"),
        "Ignition timing min / max" to v(minOfCol(data, "timing_deg"), "%.1f") + " / " + v(peak(data, "timing_deg")?.first, "%.1f", "°"),
        "Lambda min / max" to v(minOfCol(data, "lambda_measured"), "%.2f") + " / " + v(peak(data, "lambda_measured")?.first, "%.2f"),
        "Fuel pressure min / max" to v(minOfCol(data, "fuel_pressure_bar"), "%.1f") + " / " + v(peak(data, "fuel_pressure_bar")?.first, "%.1f", " bar"),
        "Max engine load" to v(peak(data, "load_pct")?.first, "%.0f", " %"),
        "Max RPM" to v(peak(data, "rpm")?.first, "%.0f", " rpm"),
        "Knock retard" to "N/A (not available via OBD-II)",
    )
}

@Composable
fun TuningScreen(obd: ObdManager) {
    val ctx = LocalContext.current
    val hist by obd.history.collectAsState()
    val rec by obd.recording.collectAsState()
    val st by obd.status.collectAsState()
    var logs by remember { mutableStateOf(LogIO.list(ctx)) }
    var selected by remember { mutableStateOf<File?>(null) }
    var loaded by remember { mutableStateOf<List<Sample>>(emptyList()) }
    var chan by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var showTarget by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(rec == null) { logs = LogIO.list(ctx) }
    LaunchedEffect(selected) {
        val f = selected
        loaded = if (f == null) emptyList() else withContext(Dispatchers.IO) { runCatching { LogIO.load(f) }.getOrDefault(emptyList()) }
    }
    val data = if (selected == null) hist else loaded

    val chart: @Composable () -> Unit = {
        val pal = LocalPal.current
        Column(Modifier.fillMaxWidth().panel(16.dp).padding(10.dp)) {
            T(tr("TUNING ANALYSIS"), 17f, bold = true, italic = true)
            T(if (selected == null) "Source: live data (last ~${"%.0f".format(if (hist.size > 1) (hist.last().t - hist.first().t) / 1000.0 else 0.0)} s)" else "Source: ${selected?.name}", 10f, color = pal.sub)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CHANS.forEachIndexed { i, c ->
                    HBtn(Modifier.height(30.dp), selected = i == chan, onClick = { chan = i }) { T(c.title, 12f, bold = i == chan) }
                }
            }
            val c = CHANS[chan]
            if (c.cols.isEmpty()) T(c.note ?: "", 12f, Modifier.padding(8.dp), color = Amber, maxLines = 6)
            else {
                val series = c.cols.map { (n, col) -> Series(n, col, colOf(data, n)) }
                MiniChart(series, Modifier.fillMaxWidth().height(170.dp), labels = true, zeroLine = chan == 0)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                    c.cols.forEach { (n, col) -> T("■ " + (Cols.all[Cols.idx(n)].label), 10f, color = col) }
                    T(c.unit, 10f, color = pal.sub)
                }
                if (series.all { s -> s.data.all { it.isNaN() } }) T("No data for this channel (N/A) – the ECU/adapter did not provide it.", 10f, color = Amber, maxLines = 3)
            }
        }
    }

    val statsPanel: @Composable () -> Unit = {
        val pal = LocalPal.current
        Column(Modifier.fillMaxWidth().panel(14.dp).padding(12.dp)) {
            T("PERFORMANCE ANALYSIS (measured data only)", 14f, bold = true, italic = true, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            stats(data).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    T(k, 11f, Modifier.weight(1.3f), color = pal.sub, maxLines = 2)
                    T(v, 11f, Modifier.weight(1.4f), bold = true, maxLines = 2, color = if (v.startsWith("N/A")) pal.sub else pal.text)
                }
            }
            Spacer(Modifier.height(6.dp))
            T("These are logged or calculated values, not dyno results. No horsepower figure and no 'safe maximum boost' is estimated – boost pressure alone cannot " +
                "determine either. ECU tuning values are not suggested without validated vehicle and engine data; use a dynamometer and a professional tuner.",
                10f, color = Amber, maxLines = 8)
        }
    }

    val recPanel: @Composable () -> Unit = {
        val pal = LocalPal.current
        Column(Modifier.fillMaxWidth().panel(14.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val r = rec
            HBtn(Modifier.fillMaxWidth().height(44.dp), selected = r != null, onClick = {
                if (r != null) { obd.stopRecording(); msg = "Log saved." }
                else if (st.state != ConnState.CONNECTED) msg = "Connect to the ECU before recording."
                else { if (obd.startRecording()) msg = "" else msg = "Could not create the log file." }
            }) { T(if (r != null) "■ " + tr("STOP RECORDING") else "● " + tr("START RECORDING"), 15f, bold = true, color = if (r != null) Red else pal.text) }
            if (r != null) T("REC ${r.name} – ${r.rows} rows", 10f, color = Red)
            if (msg.isNotEmpty()) T(msg, 11f, color = Amber, maxLines = 2)
            HBtn(Modifier.fillMaxWidth().height(38.dp), onClick = { showTarget = true }) { T("TARGET BOOST CURVE", 12f, bold = true) }
            HBtn(Modifier.fillMaxWidth().height(38.dp), onClick = {
                if (busy) return@HBtn
                if (st.state != ConnState.CONNECTED) { msg = "Connect to the ECU before creating a report."; return@HBtn }
                scope.launch {
                    busy = true; msg = "Creating ECU report… (up to a minute)"
                    val (f, m) = obd.ecuReport()
                    msg = m; busy = false
                    if (f != null) shareCsv(ctx, f, "text/plain")
                }
            }) { T(if (busy) "WORKING…" else "ECU REPORT (share with developer)", 12f, bold = true) }
            T("Interval ${S.logIntervalMs.value} ms (Settings). CSV values are SI units (bar, °C, kPa); blank = N/A.", 10f, color = pal.sub, maxLines = 3)
        }
    }

    val logsPanel: @Composable () -> Unit = {
        val pal = LocalPal.current
        Column(Modifier.fillMaxWidth().panel(14.dp).padding(12.dp)) {
            T("LOGS", 14f, bold = true, italic = true)
            Row(Modifier.fillMaxWidth().clickable { selected = null }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                T((if (selected == null) "● " else "○ ") + "LIVE", 12f, Modifier.weight(1f), bold = selected == null)
            }
            if (logs.isEmpty()) T("No saved logs yet.", 11f, color = pal.sub)
            logs.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    T((if (selected == f) "● " else "○ ") + f.name.removePrefix("hyperline_").removeSuffix(".csv") + "  ${f.length() / 1024} KB", 11f,
                        Modifier.weight(1f).clickable { selected = f }, bold = selected == f)
                    Icon(Icons.Default.Share, "Share", tint = Color.White, modifier = Modifier.size(24.dp).clickable { shareCsv(ctx, f) })
                    Spacer(Modifier.width(14.dp))
                    Icon(Icons.Default.Delete, "Delete", tint = Red, modifier = Modifier.size(24.dp).clickable {
                        if (rec?.name == f.name) obd.stopRecording()
                        f.delete(); if (selected == f) selected = null; logs = LogIO.list(ctx)
                    })
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    chart(); PullPanel(data) { showTarget = true }; statsPanel()
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recPanel(); logsPanel()
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recPanel(); chart(); PullPanel(data) { showTarget = true }; statsPanel(); logsPanel()
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    if (showTarget) TargetCurveDialog { showTarget = false }
}
