package com.hyperline.tune

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

class TileSpec(val label: String, val text: String?, val unit: String, val tag: String?)

private fun tag(r: Reading?) = when (r?.src) {
    Src.CALCULATED -> "CALC"
    Src.ECU_REQUESTED -> "ECU REQ"
    else -> null
}

private fun gaugeSpecs(v: Map<Param, Reading>): List<GaugeSpec> {
    val boost = v[Param.BOOST]
    return listOf(
        GaugeSpec("TURBO PRESSURE", boost?.v, -1.0, 2.5, boost?.let { fmtP(it.v) } ?: "", unitP()),
        GaugeSpec("INTAKE TEMP", v[Param.IAT]?.v, 0.0, 100.0, v[Param.IAT]?.let { fmtT(it.v) } ?: "", unitT()),
        GaugeSpec("COOLANT TEMP", v[Param.COOLANT]?.v, 40.0, 130.0, v[Param.COOLANT]?.let { fmtT(it.v) } ?: "", unitT()),
        GaugeSpec("OIL TEMP", v[Param.OIL]?.v, 40.0, 150.0, v[Param.OIL]?.let { fmtT(it.v) } ?: "", unitT()),
        GaugeSpec("EXHAUST TEMP", v[Param.EGT]?.v, 0.0, 1000.0, v[Param.EGT]?.let { fmtT(it.v) } ?: "", unitT()),
        GaugeSpec("ENGINE LOAD", v[Param.LOAD]?.v, 0.0, 100.0, v[Param.LOAD]?.let { "%.0f".format(it.v) } ?: "", "%"),
    )
}

private fun tileSpecs(v: Map<Param, Reading>): List<TileSpec> {
    val volt = v[Param.VOLTAGE] ?: v[Param.VOLTAGE_ADAPTER]
    val voltTag = if (v[Param.VOLTAGE] == null && v[Param.VOLTAGE_ADAPTER] != null) "OBD PORT" else null
    return listOf(
        TileSpec("ENGINE RPM", v[Param.RPM]?.let { "%.0f".format(it.v) }, "rpm", null),
        TileSpec("THROTTLE POSITION", v[Param.THROTTLE]?.let { "%.1f".format(it.v) }, "%", null),
        TileSpec("MAP PRESSURE", v[Param.MAP]?.let { fmtP(it.v / 100.0) }, unitP() + " abs", null),
        TileSpec("REQUESTED BOOST", v[Param.REQ_BOOST]?.let { fmtP(it.v) }, unitP(), tag(v[Param.REQ_BOOST])),
        TileSpec("IGNITION TIMING", v[Param.TIMING]?.let { "%.1f".format(it.v) }, "°", null),
        TileSpec("KNOCK RETARD", null, "°", null),
        TileSpec("FUEL PRESSURE", v[Param.FUEL_PRESSURE]?.let { if (S.psi.value) fmtP(it.v) else "%.1f".format(it.v) }, unitP(), null),
        TileSpec("INJECTOR DUTY", null, "%", null),
        TileSpec("AIR/FUEL RATIO", v[Param.AFR]?.let { "%.1f".format(it.v) }, "AFR", tag(v[Param.AFR])),
        TileSpec("BATTERY VOLTAGE", volt?.let { "%.1f".format(it.v) }, "V", voltTag),
        TileSpec("INTAKE PRESSURE", v[Param.INTAKE_PRESSURE]?.let { fmtP(it.v / 100.0) }, unitP() + " abs", null),
        TileSpec("EGT (if available)", v[Param.EGT]?.let { fmtT(it.v) }, unitT(), null),
    )
}

@Composable
fun TileView(t: TileSpec, modifier: Modifier) {
    val pal = LocalPal.current
    val tx = t.text
    Box(modifier.panel(12.dp)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 3.dp), verticalArrangement = Arrangement.Center) {
            T(tr(t.label), 11f, italic = true)
            Row(verticalAlignment = Alignment.Bottom) {
                if (tx != null) {
                    T(tx, 22f, bold = true, italic = true)
                    Spacer(Modifier.width(5.dp))
                    T(t.unit, 11f, color = Red.copy(alpha = 0.9f), modifier = Modifier.padding(bottom = 3.dp))
                } else T("N/A", 20f, color = pal.sub, bold = true, italic = true)
            }
        }
        val tg = t.tag
        if (tg != null) T(tg, 8f, Modifier.align(Alignment.TopEnd).padding(6.dp), color = Amber)
    }
}

@Composable
fun BoostPanel(
    req: Reading?, act: Reading?, max: Double?, hist: List<Sample>, alarm: Boolean,
    onResetMax: () -> Unit, modifier: Modifier,
) {
    val pal = LocalPal.current
    val glow = if (alarm) alarmPulse() else 1f
    val iAct = Cols.idx("boost_actual_bar_calc"); val iReq = Cols.idx("boost_requested_bar")
    val recent = if (hist.size > 240) hist.subList(hist.size - 240, hist.size) else hist
    val sa = FloatArray(recent.size) { recent[it].v[iAct] }
    val sr = FloatArray(recent.size) { recent[it].v[iReq] }
    Column(modifier.panel(16.dp, glow).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(tr("BOOST PRESSURE"), 18f, bold = true, italic = true)
            if (alarm) { Spacer(Modifier.width(8.dp)); T("BOOST ALARM", 11f, color = Amber, bold = true) }
            Spacer(Modifier.weight(1f))
            Column(Modifier.clickable(onClick = onResetMax), horizontalAlignment = Alignment.End) {
                T(tr("MAX") + " " + (max?.let { fmtP(it) } ?: "N/A") + " " + unitP(), 12f, color = pal.sub)
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.Bottom) {
                    T(tr("REQUESTED"), 12f, italic = true, modifier = Modifier.width(92.dp))
                    T(req?.let { fmtP(it.v) } ?: "N/A", 20f, bold = true, italic = true, color = if (req == null) pal.sub else pal.text)
                    if (req != null) T(" " + unitP(), 12f, color = pal.sub)
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    T(tr("ACTUAL"), 12f, italic = true, modifier = Modifier.width(92.dp))
                    T(act?.let { fmtP(it.v) } ?: "N/A", 20f, bold = true, italic = true, color = if (act == null) pal.sub else pal.text)
                    if (act != null) T(" " + unitP(), 12f, color = pal.sub)
                }
                if (act?.src == Src.CALCULATED) T("actual = MAP − baro (calculated)", 8f, color = Amber)
            }
            MiniChart(
                listOf(Series("req", Color.White.copy(alpha = 0.8f), sr), Series("act", Red, sa)),
                Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                fixedMin = -1f, fixedMax = 2.5f, zeroLine = true,
            )
        }
        val minV = -1.0; val maxV = 2.5
        val frac = act?.let { ((it.v - minV) / (maxV - minV)).coerceIn(0.0, 1.0).toFloat() } ?: 0f
        val rf = req?.let { ((it.v - minV) / (maxV - minV)).toFloat() }
        SegBar(frac, rf, Modifier.fillMaxWidth().height(14.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp).padding(top = 6.dp)) {
            for (v in listOf(-1.0, 0.0, 1.0, 2.0, 2.5)) {
                val x = maxWidth * ((v - minV) / (maxV - minV)).toFloat()
                T(if (S.psi.value) "%.0f".format(v * 14.5038) else (if (v == 2.5) "2.5" else "%.0f".format(v)), 10f,
                    Modifier.offset(x = (x - 8.dp).coerceAtLeast(0.dp)), color = pal.text)
            }
        }
    }
}

@Composable
fun DashboardScreen(v: Map<Param, Reading>, hist: List<Sample>, maxBoost: Double?, onResetMax: () -> Unit) {
    val ctx = LocalContext.current
    val act = v[Param.BOOST]
    val alarm = S.alarmOn.value && act != null && act.v >= S.alarmBar.value
    LaunchedEffect(alarm) {
        if (alarm) {
            @Suppress("DEPRECATION")
            val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= 26) vib?.vibrate(VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
    val gauges = gaugeSpecs(v)
    val tiles = tileSpecs(v)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.weight(40f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BoostPanel(v[Param.REQ_BOOST], act, maxBoost, hist, alarm, onResetMax, Modifier.weight(34f).fillMaxHeight())
                    Row(Modifier.weight(66f).fillMaxHeight()) {
                        gauges.forEach { GaugeView(it, Modifier.weight(1f).fillMaxHeight().padding(horizontal = 2.dp)) }
                    }
                }
                tiles.chunked(6).forEach { row ->
                    Row(Modifier.weight(20f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { TileView(it, Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BoostPanel(v[Param.REQ_BOOST], act, maxBoost, hist, alarm, onResetMax, Modifier.fillMaxWidth().height(210.dp))
                gauges.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().height(135.dp)) {
                        row.forEach { GaugeView(it, Modifier.weight(1f).fillMaxHeight().padding(horizontal = 3.dp)) }
                    }
                }
                tiles.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth().height(70.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { TileView(it, Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
