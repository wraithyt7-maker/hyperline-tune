package com.hyperline.tune

class ObdTimeout(msg: String = "ELM327 did not answer in time") : Exception(msg)

enum class Src { MEASURED, CALCULATED, ECU_REQUESTED }
data class Reading(val v: Double, val src: Src = Src.MEASURED)

enum class Param(val label: String, val unit: String) {
    RPM("Engine RPM", "rpm"), SPEED("Vehicle speed", "km/h"), COOLANT("Coolant temp", "°C"),
    IAT("Intake air temp", "°C"), MAP("MAP (absolute)", "kPa"), BARO("Barometric pressure", "kPa"),
    THROTTLE("Throttle position", "%"), LOAD("Engine load", "%"), TIMING("Timing advance", "°"),
    FUEL_PRESSURE("Fuel pressure", "bar"), LAMBDA("Lambda (measured)", ""), LAMBDA_CMD("Lambda (ECU commanded)", ""),
    AFR("AFR (calculated)", ""), VOLTAGE("Control module voltage", "V"), VOLTAGE_ADAPTER("Voltage at OBD port", "V"),
    OIL("Oil temp", "°C"), EGT("Exhaust gas temp", "°C"), BOOST("Boost (gauge, calculated)", "bar"),
    REQ_BOOST_ABS("Requested boost (absolute)", "kPa"), REQ_BOOST("Requested boost (gauge)", "bar"),
    INTAKE_PRESSURE("Intake pressure (absolute)", "kPa"), FUEL_STATUS("Fuel system status", ""),
}

/** One standard Mode 01 PID. [decode] gets the data bytes after the PID byte. */
class Spec(
    val pid: Int,
    val minLen: Int,
    val every: Int,
    val outs: List<Param>,
    val unless: Int = -1,
    val decode: (IntArray) -> List<Pair<Param, Reading>>,
)

private fun m(v: Double) = Reading(v)

object Pids {
    const val STOICH_PETROL = 14.7

    val SPECS: List<Spec> = listOf(
        Spec(0x0C, 2, 1, listOf(Param.RPM)) { listOf(Param.RPM to m((it[0] * 256 + it[1]) / 4.0)) },
        Spec(0x0B, 1, 1, listOf(Param.MAP)) { listOf(Param.MAP to m(it[0].toDouble())) },
        Spec(0x04, 1, 1, listOf(Param.LOAD)) { listOf(Param.LOAD to m(it[0] * 100.0 / 255.0)) },
        Spec(0x11, 1, 1, listOf(Param.THROTTLE)) { listOf(Param.THROTTLE to m(it[0] * 100.0 / 255.0)) },
        Spec(0x0E, 1, 1, listOf(Param.TIMING)) { listOf(Param.TIMING to m(it[0] / 2.0 - 64.0)) },
        // PID 0x70 (SAE J1979 "boost pressure control"): only polled if the ECU itself advertises it.
        Spec(0x70, 3, 2, listOf(Param.REQ_BOOST_ABS)) { b ->
            if ((b[0] and 1) != 0) listOf(Param.REQ_BOOST_ABS to Reading((b[1] * 256 + b[2]) / 32.0, Src.ECU_REQUESTED))
            else emptyList()
        },
        Spec(0x0F, 1, 3, listOf(Param.IAT)) { listOf(Param.IAT to m(it[0] - 40.0)) },
        Spec(0x0D, 1, 3, listOf(Param.SPEED)) { listOf(Param.SPEED to m(it[0].toDouble())) },
        Spec(0x23, 2, 3, listOf(Param.FUEL_PRESSURE)) { listOf(Param.FUEL_PRESSURE to m((it[0] * 256 + it[1]) * 10.0 / 100.0)) },
        Spec(0x0A, 1, 3, listOf(Param.FUEL_PRESSURE), unless = 0x23) { listOf(Param.FUEL_PRESSURE to m(it[0] * 3.0 / 100.0)) },
        Spec(0x24, 2, 2, listOf(Param.LAMBDA, Param.AFR)) {
            val lam = (it[0] * 256 + it[1]) * 2.0 / 65536.0
            listOf(Param.LAMBDA to m(lam), Param.AFR to Reading(lam * Pids.STOICH_PETROL, Src.CALCULATED))
        },
        Spec(0x44, 2, 5, listOf(Param.LAMBDA_CMD)) {
            listOf(Param.LAMBDA_CMD to Reading((it[0] * 256 + it[1]) / 32768.0, Src.ECU_REQUESTED))
        },
        Spec(0x78, 3, 5, listOf(Param.EGT)) { b ->
            if ((b[0] and 1) != 0) listOf(Param.EGT to m((b[1] * 256 + b[2]) / 10.0 - 40.0)) else emptyList()
        },
        Spec(0x6F, 2, 5, listOf(Param.INTAKE_PRESSURE)) { b ->
            if ((b[0] and 1) != 0) listOf(Param.INTAKE_PRESSURE to m(b[1].toDouble())) else emptyList()
        },
        Spec(0x05, 1, 10, listOf(Param.COOLANT)) { listOf(Param.COOLANT to m(it[0] - 40.0)) },
        Spec(0x5C, 1, 10, listOf(Param.OIL)) { listOf(Param.OIL to m(it[0] - 40.0)) },
        Spec(0x42, 2, 10, listOf(Param.VOLTAGE)) { listOf(Param.VOLTAGE to m((it[0] * 256 + it[1]) / 1000.0)) },
        Spec(0x03, 1, 10, listOf(Param.FUEL_STATUS)) { listOf(Param.FUEL_STATUS to m(it[0].toDouble())) },
        Spec(0x33, 1, 30, listOf(Param.BARO)) { listOf(Param.BARO to m(it[0].toDouble())) },
    )

    fun fuelStatus(code: Int): String = when (code) {
        0 -> "Motor off / n.a."
        1 -> "Open loop (warm-up)"
        2 -> "Closed loop"
        4 -> "Open loop (load / decel)"
        8 -> "Open loop (system fault)"
        16 -> "Closed loop (sensor fault)"
        else -> "Code $code"
    }
}

object Parse {
    private val CONT = Regex("^([0-9A-F]):\\s*(.*)$")
    private val LEN = Regex("^[0-9A-F]{3}$")
    private val HEXLINE = Regex("^[0-9A-F]{2}( ?[0-9A-F]{2})*$")

    fun hexBytes(s: String): MutableList<Int> {
        val t = s.replace(Regex("\\s+"), "")
        if (t.length % 2 != 0) return ArrayList()
        val out = ArrayList<Int>()
        var i = 0
        while (i < t.length) {
            val v = t.substring(i, i + 2).toIntOrNull(16) ?: return ArrayList()
            out.add(v); i += 2
        }
        return out
    }

    /** Splits an ELM327 reply (headers off) into messages; reassembles multi-frame "0:/1:" lines. */
    fun messages(raw: String): List<List<Int>> {
        val out = ArrayList<MutableList<Int>>()
        for (l0 in raw.split('\r', '\n')) {
            val l = l0.trim().uppercase()
            if (l.isEmpty()) continue
            val cont = CONT.find(l)
            if (cont != null) {
                val bytes = hexBytes(cont.groupValues[2])
                if (out.isEmpty()) out.add(bytes) else out.last().addAll(bytes)
                continue
            }
            if (LEN.matches(l)) { out.add(ArrayList()); continue }
            if (!HEXLINE.matches(l)) continue
            val b = hexBytes(l)
            if (b.isNotEmpty()) out.add(b)
        }
        return out.filter { it.isNotEmpty() }
    }

    /** Data bytes following [header, pid] in the first message that starts with them. */
    fun pidData(msgs: List<List<Int>>, header: Int, pid: Int, skip: Int = 0): IntArray? {
        for (m in msgs) {
            if (m.size >= 2 + skip && m[0] == header && m[1] == pid) return m.drop(2 + skip).toIntArray()
        }
        return null
    }

    fun negative(msgs: List<List<Int>>, service: Int): Int? {
        for (m in msgs) if (m.size >= 3 && m[0] == 0x7F && m[1] == service) return m[2]
        return null
    }

    fun nrc(code: Int): String = when (code) {
        0x10 -> "general reject"
        0x11 -> "service not supported"
        0x12 -> "sub-function not supported"
        0x21 -> "busy, repeat request"
        0x22 -> "conditions not correct (try ignition ON with the engine stopped)"
        0x33 -> "security access denied"
        0x78 -> "response pending"
        else -> "code 0x%02X".format(code)
    }

    fun parseDtcs(msgs: List<List<Int>>, header: Int, can: Boolean): List<String> {
        val out = ArrayList<String>()
        for (m in msgs) {
            if (m.isEmpty() || m[0] != header) continue
            var d = m.drop(1)
            if (can && d.isNotEmpty()) d = d.drop(1) // CAN replies carry a DTC-count byte
            var i = 0
            while (i + 1 < d.size) {
                val a = d[i]; val b = d[i + 1]; i += 2
                if (a == 0 && b == 0) continue
                out.add(Dtc.decode(a, b))
            }
        }
        return out.distinct()
    }

    fun vin(msgs: List<List<Int>>): String? {
        val sb = StringBuilder()
        for (m in msgs) {
            if (m.size > 3 && m[0] == 0x49 && m[1] == 0x02) {
                for (b in m.drop(3)) if (b in 0x30..0x5A && b != 0x3A && b !in 0x3B..0x40) sb.append(b.toChar())
            }
        }
        val s = sb.toString()
        return if (s.length >= 17) s.takeLast(17) else null
    }
}

object Dtc {
    fun decode(b1: Int, b2: Int): String {
        val t = "PCBU"[(b1 shr 6) and 3]
        val d1 = (b1 shr 4) and 3
        val d2 = b1 and 0xF
        return "%s%d%X%02X".format(t, d1, d2, b2)
    }

    fun describe(code: String): String {
        TABLE[code]?.let { return it }
        return if (code.startsWith("P") && (code[1] == '0' || code[1] == '2'))
            "Generic powertrain code (no description in the built-in table)"
        else "Manufacturer-specific code (no description available offline)"
    }

    private val TABLE = mapOf(
        "P0016" to "Crankshaft/Camshaft Position Correlation (Bank 1 Sensor A)",
        "P0087" to "Fuel Rail/System Pressure Too Low",
        "P0088" to "Fuel Rail/System Pressure Too High",
        "P0089" to "Fuel Pressure Regulator 1 Performance",
        "P0101" to "Mass or Volume Air Flow Circuit Range/Performance",
        "P0102" to "Mass or Volume Air Flow Circuit Low Input",
        "P0103" to "Mass or Volume Air Flow Circuit High Input",
        "P0106" to "MAP/Barometric Pressure Circuit Range/Performance",
        "P0107" to "MAP/Barometric Pressure Circuit Low Input",
        "P0108" to "MAP/Barometric Pressure Circuit High Input",
        "P0111" to "Intake Air Temperature Sensor 1 Range/Performance",
        "P0112" to "Intake Air Temperature Sensor 1 Circuit Low",
        "P0113" to "Intake Air Temperature Sensor 1 Circuit High",
        "P0116" to "Engine Coolant Temperature Circuit Range/Performance",
        "P0117" to "Engine Coolant Temperature Circuit Low",
        "P0118" to "Engine Coolant Temperature Circuit High",
        "P0121" to "Throttle/Pedal Position Sensor A Range/Performance",
        "P0122" to "Throttle/Pedal Position Sensor A Circuit Low",
        "P0123" to "Throttle/Pedal Position Sensor A Circuit High",
        "P0128" to "Coolant Temperature Below Thermostat Regulating Temperature",
        "P0130" to "O2 Sensor Circuit (Bank 1 Sensor 1)",
        "P0131" to "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 1)",
        "P0132" to "O2 Sensor Circuit High Voltage (Bank 1 Sensor 1)",
        "P0133" to "O2 Sensor Circuit Slow Response (Bank 1 Sensor 1)",
        "P0134" to "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 1)",
        "P0135" to "O2 Sensor Heater Circuit (Bank 1 Sensor 1)",
        "P0136" to "O2 Sensor Circuit (Bank 1 Sensor 2)",
        "P0141" to "O2 Sensor Heater Circuit (Bank 1 Sensor 2)",
        "P0171" to "System Too Lean (Bank 1)",
        "P0172" to "System Too Rich (Bank 1)",
        "P0174" to "System Too Lean (Bank 2)",
        "P0175" to "System Too Rich (Bank 2)",
        "P0190" to "Fuel Rail Pressure Sensor A Circuit",
        "P0191" to "Fuel Rail Pressure Sensor A Range/Performance",
        "P0192" to "Fuel Rail Pressure Sensor A Circuit Low",
        "P0193" to "Fuel Rail Pressure Sensor A Circuit High",
        "P0201" to "Injector Circuit/Open - Cylinder 1",
        "P0202" to "Injector Circuit/Open - Cylinder 2",
        "P0203" to "Injector Circuit/Open - Cylinder 3",
        "P0204" to "Injector Circuit/Open - Cylinder 4",
        "P0221" to "Throttle/Pedal Position Sensor B Range/Performance",
        "P0234" to "Turbocharger/Supercharger A Overboost Condition",
        "P0235" to "Turbocharger/Supercharger Boost Sensor A Circuit",
        "P0236" to "Turbocharger/Supercharger Boost Sensor A Range/Performance",
        "P0237" to "Turbocharger/Supercharger Boost Sensor A Circuit Low",
        "P0238" to "Turbocharger/Supercharger Boost Sensor A Circuit High",
        "P0243" to "Turbocharger/Supercharger Wastegate Solenoid A",
        "P0245" to "Turbocharger/Supercharger Wastegate Solenoid A Low",
        "P0246" to "Turbocharger/Supercharger Wastegate Solenoid A High",
        "P0299" to "Turbocharger/Supercharger A Underboost Condition",
        "P0300" to "Random/Multiple Cylinder Misfire Detected",
        "P0301" to "Cylinder 1 Misfire Detected",
        "P0302" to "Cylinder 2 Misfire Detected",
        "P0303" to "Cylinder 3 Misfire Detected",
        "P0304" to "Cylinder 4 Misfire Detected",
        "P0325" to "Knock Sensor 1 Circuit (Bank 1)",
        "P0326" to "Knock Sensor 1 Range/Performance (Bank 1)",
        "P0327" to "Knock Sensor 1 Circuit Low (Bank 1)",
        "P0328" to "Knock Sensor 1 Circuit High (Bank 1)",
        "P0335" to "Crankshaft Position Sensor A Circuit",
        "P0336" to "Crankshaft Position Sensor A Range/Performance",
        "P0340" to "Camshaft Position Sensor A Circuit (Bank 1)",
        "P0341" to "Camshaft Position Sensor A Range/Performance (Bank 1)",
        "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1)",
        "P0441" to "EVAP System Incorrect Purge Flow",
        "P0442" to "EVAP System Leak Detected (Small Leak)",
        "P0455" to "EVAP System Leak Detected (Large Leak)",
        "P0456" to "EVAP System Leak Detected (Very Small Leak)",
        "P0500" to "Vehicle Speed Sensor A",
        "P0506" to "Idle Control System RPM Lower Than Expected",
        "P0507" to "Idle Control System RPM Higher Than Expected",
        "P0562" to "System Voltage Low",
        "P0563" to "System Voltage High",
        "P0601" to "Internal Control Module Memory Check Sum Error",
        "P0606" to "Control Module Processor",
        "P0638" to "Throttle Actuator Control Range/Performance (Bank 1)",
        "P2004" to "Intake Manifold Runner Control Stuck Open (Bank 1)",
        "P2096" to "Post Catalyst Fuel Trim System Too Lean (Bank 1)",
        "P2187" to "System Too Lean at Idle (Bank 1)",
        "P2188" to "System Too Rich at Idle (Bank 1)",
        "P2279" to "Intake Air System Leak",
    )
}
