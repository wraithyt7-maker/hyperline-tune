package com.hyperline.tune

import android.content.Context
import java.io.File

class Sample(val t: Long, val v: FloatArray)
class Col(val name: String, val label: String, val param: Param)

object Cols {
    val all = listOf(
        Col("rpm", "RPM", Param.RPM),
        Col("speed_kmh", "Speed", Param.SPEED),
        Col("boost_actual_bar_calc", "Boost (actual)", Param.BOOST),
        Col("boost_requested_bar", "Boost (requested)", Param.REQ_BOOST),
        Col("map_kpa_abs", "MAP", Param.MAP),
        Col("baro_kpa", "Baro", Param.BARO),
        Col("intake_air_c", "Intake air", Param.IAT),
        Col("coolant_c", "Coolant", Param.COOLANT),
        Col("oil_c", "Oil", Param.OIL),
        Col("egt_c", "EGT", Param.EGT),
        Col("load_pct", "Load", Param.LOAD),
        Col("throttle_pct", "Throttle", Param.THROTTLE),
        Col("timing_deg", "Timing", Param.TIMING),
        Col("fuel_pressure_bar", "Fuel pressure", Param.FUEL_PRESSURE),
        Col("lambda_measured", "Lambda", Param.LAMBDA),
        Col("afr_calc", "AFR (calc)", Param.AFR),
        Col("lambda_commanded", "Lambda (cmd)", Param.LAMBDA_CMD),
        Col("battery_v", "Battery", Param.VOLTAGE),
        Col("obd_port_v", "OBD port V", Param.VOLTAGE_ADAPTER),
        Col("intake_pressure_kpa_abs", "Intake press.", Param.INTAKE_PRESSURE),
        Col("fuel_system_status_code", "Fuel status", Param.FUEL_STATUS),
    )
    fun idx(name: String) = all.indexOfFirst { it.name == name }
}

object LogIO {
    fun dir(ctx: Context): File = File(ctx.filesDir, "logs").apply { mkdirs() }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.extension == "csv" }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun header(): String = "time_s," + Cols.all.joinToString(",") { it.name }

    fun row(t: Long, values: Map<Param, Reading>): String {
        val sb = StringBuilder()
        sb.append(String.format(java.util.Locale.US, "%.3f", t / 1000.0))
        for (c in Cols.all) {
            sb.append(',')
            val r = values[c.param]
            if (r != null) sb.append(String.format(java.util.Locale.US, "%.4f", r.v))
        }
        return sb.toString()
    }

    fun load(f: File): List<Sample> {
        val out = ArrayList<Sample>()
        var map: IntArray? = null
        f.bufferedReader().useLines { lines ->
            for (line in lines) {
                val parts = line.split(',')
                if (map == null) {
                    map = IntArray(parts.size) { i -> Cols.idx(parts[i].trim()) }
                    continue
                }
                val m = map ?: continue
                val t = parts[0].toDoubleOrNull() ?: continue
                val v = FloatArray(Cols.all.size) { Float.NaN }
                for (i in 1 until minOf(parts.size, m.size)) {
                    val ci = m[i]
                    if (ci >= 0) v[ci] = parts[i].toFloatOrNull() ?: Float.NaN
                }
                out.add(Sample((t * 1000).toLong(), v))
            }
        }
        return out
    }
}
