package com.hyperline.tune

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Target boost curve entered by the user: (rpm, gauge bar). Never invented by the app. */
object TargetCurve {
    /** Returns the curve and an error text (null when the text is valid or empty). */
    fun parse(text: String): Pair<List<Pair<Float, Float>>, String?> {
        val pts = ArrayList<Pair<Float, Float>>()
        for ((i, line) in text.lines().withIndex()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val tok = t.split(Regex("[\\s=:;]+")).map { it.replace(',', '.') }
            val rpm = tok.getOrNull(0)?.toFloatOrNull()
            val bar = tok.getOrNull(1)?.toFloatOrNull()
            if (rpm == null || bar == null || rpm < 500f || rpm > 9000f || bar < -1f || bar > 4f)
                return Pair(emptyList(), "Line ${i + 1}: use 'RPM boost' (RPM 500-9000, boost in bar gauge, -1 to 4).")
            pts.add(rpm to bar)
        }
        return Pair(pts.sortedBy { it.first }, null)
    }

    fun current(): List<Pair<Float, Float>> {
        val c = parse(S.targetCurve.value).first
        return if (c.size >= 2) c else emptyList()
    }

    /** Linear interpolation; null outside the entered RPM range (no extrapolation). */
    fun at(c: List<Pair<Float, Float>>, rpm: Float): Float? {
        if (c.size < 2 || rpm < c.first().first || rpm > c.last().first) return null
        for (i in 1 until c.size) {
            val (r0, b0) = c[i - 1]; val (r1, b1) = c[i]
            if (rpm <= r1) return if (r1 == r0) b1 else b0 + (b1 - b0) * (rpm - r0) / (r1 - r0)
        }
        return null
    }
}

class BinRow(val rpm: Int, val actual: Float?, val target: Float?)
class Pull(
    val durationS: Double, val rpmFrom: Float, val rpmTo: Float, val peakBoost: Float?, val peakRpm: Float?,
    val rows: List<BinRow>, val worstShort: Float?, val worstShortRpm: Int?,
)

/** A pull = steady full throttle (>= 85 %) above 1800 rpm for >= 2 s with rpm rising >= 800. Needs the throttle PID. */
fun findPulls(data: List<Sample>): List<Pull> {
    val iT = Cols.idx("throttle_pct"); val iR = Cols.idx("rpm"); val iB = Cols.idx("boost_actual_bar_calc")
    val curve = TargetCurve.current()
    val out = ArrayList<Pull>()
    var start = -1; var last = -1; var miss = 0
    fun close() {
        if (start >= 0 && last > start) {
            val seg = data.subList(start, last + 1)
            val dur = (seg.last().t - seg.first().t) / 1000.0
            val r0 = seg.first().v[iR]; val r1 = seg.last().v[iR]
            if (dur >= 2.0 && !r0.isNaN() && !r1.isNaN() && r1 - r0 >= 800f) out.add(analyse(seg, dur, r0, r1, iR, iB, curve))
        }
        start = -1; last = -1; miss = 0
    }
    for (k in data.indices) {
        val s = data[k]
        val thr = s.v[iT]; val rpm = s.v[iR]
        val on = !thr.isNaN() && thr >= 85f && !rpm.isNaN() && rpm >= 1800f
        if (on) { if (start < 0) start = k; last = k; miss = 0 }
        else if (start >= 0) { miss++; if (miss >= 3) close() }
    }
    close()
    return out
}

private fun analyse(seg: List<Sample>, dur: Double, r0: Float, r1: Float, iR: Int, iB: Int, curve: List<Pair<Float, Float>>): Pull {
    var pk: Float? = null; var pkR: Float? = null
    for (s in seg) { val b = s.v[iB]; if (!b.isNaN() && (pk == null || b > pk)) { pk = b; pkR = s.v[iR] } }
    val rows = ArrayList<BinRow>()
    var worst: Float? = null; var worstR: Int? = null
    var bin = ((minOf(r0, r1) / 500f).toInt() + 1) * 500
    while (bin <= maxOf(r0, r1)) {
        val near = seg.filter { !it.v[iR].isNaN() && kotlin.math.abs(it.v[iR] - bin) <= 200f && !it.v[iB].isNaN() }
        val act = if (near.isEmpty()) null else near.map { it.v[iB] }.average().toFloat()
        val tgt = TargetCurve.at(curve, bin.toFloat())
        rows.add(BinRow(bin, act, tgt))
        if (act != null && tgt != null) { val sh = tgt - act; if (worst == null || sh > worst) { worst = sh; worstR = bin } }
        bin += 500
    }
    return Pull(dur, r0, r1, pk, pkR, rows, worst, worstR)
}

@Composable
fun PullPanel(data: List<Sample>, onEditTarget: () -> Unit) {
    val pal = LocalPal.current
    val curveText = S.targetCurve.value
    val pulls = remember(data.lastOrNull()?.t, data.size, curveText) { findPulls(data) }
    val hasCurve = TargetCurve.current().isNotEmpty()
    Column(Modifier.fillMaxWidth().panel(14.dp).padding(12.dp)) {
        T("PULL ANALYSIS", 14f, bold = true, italic = true)
        T("Detects full-throttle pulls (throttle ≥ 85 %, ≥ 2 s, RPM rising ≥ 800) in the selected data.", 10f, color = pal.sub, maxLines = 3)
        if (!hasCurve) T("No target curve entered – showing measured boost only. Tap TARGET BOOST CURVE to enter your own targets.", 10f, Modifier.padding(top = 4.dp), color = Amber, maxLines = 3)
        if (pulls.isEmpty()) {
            T("No pull found yet. Needs a throttle-position reading and a full-throttle run on a safe, legal road or track.", 11f, Modifier.padding(top = 6.dp), color = pal.sub, maxLines = 4)
        }
        pulls.takeLast(4).reversed().forEachIndexed { n, p ->
            Spacer(Modifier.height(8.dp))
            T("Pull ${pulls.size - n}: %.0f → %.0f rpm, %.1f s".format(p.rpmFrom, p.rpmTo, p.durationS), 12f, bold = true)
            T(if (p.peakBoost != null) "Peak boost %s %s at %.0f rpm (calculated)".format(fmtP(p.peakBoost.toDouble()), unitP(), p.peakRpm ?: 0f) else "Peak boost: N/A (MAP or barometric pressure not available)", 11f,
                color = if (p.peakBoost == null) Amber else pal.text, maxLines = 2)
            if (p.rows.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                    T("RPM", 10f, Modifier.weight(1f), color = pal.sub); T("Actual", 10f, Modifier.weight(1f), color = pal.sub)
                    T("Target", 10f, Modifier.weight(1f), color = pal.sub); T("Diff", 10f, Modifier.weight(1f), color = pal.sub)
                }
                p.rows.forEach { r ->
                    val d = if (r.actual != null && r.target != null) r.actual - r.target else null
                    Row(Modifier.fillMaxWidth()) {
                        T("${r.rpm}", 11f, Modifier.weight(1f))
                        T(r.actual?.let { fmtP(it.toDouble()) } ?: "N/A", 11f, Modifier.weight(1f))
                        T(r.target?.let { fmtP(it.toDouble()) } ?: "–", 11f, Modifier.weight(1f))
                        T(d?.let { "%+.2f".format(it) } ?: "–", 11f, Modifier.weight(1f), color = if (d != null && d < -0.1f) Red else pal.text, bold = d != null && d < -0.1f)
                    }
                }
            }
            val w = p.worstShort
            if (w != null) {
                T(if (w > 0.05f) "Largest shortfall vs target: %.2f bar at %d rpm".format(w, p.worstShortRpm ?: 0) else "No shortfall against your target curve (within 0.05 bar).", 11f,
                    Modifier.padding(top = 3.dp), color = if (w > 0.05f) Red else Green, bold = true, maxLines = 2)
            }
        }
        if (pulls.isNotEmpty()) T("Diff = actual − target (bar, gauge). A shortfall that repeats at the same RPM across several pulls is more meaningful than a single pull. " +
            "This compares against the curve you entered, not against what the ECU actually requests (limiters and corrections can change that). It is not a diagnosis.",
            10f, Modifier.padding(top = 8.dp), color = pal.sub, maxLines = 6)
        HBtn(Modifier.padding(top = 8.dp).fillMaxWidth().height(34.dp), onClick = onEditTarget) { T("TARGET BOOST CURVE", 12f, bold = true) }
    }
}

@Composable
fun TargetCurveDialog(onClose: () -> Unit) {
    val pal = LocalPal.current
    var text by remember { mutableStateOf(S.targetCurve.value) }
    val (pts, err) = TargetCurve.parse(text)
    DlgFrame("Target boost curve", onClose) {
        T("Enter the boost your remap is supposed to reach, one point per line: RPM, then boost in bar (gauge, i.e. above atmospheric). " +
            "Take the numbers from your map software. The app does not guess them. Values are always bar even if the display is set to psi.", 11f, color = pal.sub, maxLines = 8)
        T("Format:  RPM  boost", 11f, Modifier.padding(top = 4.dp), color = Amber)
        BasicTextField(
            value = text, onValueChange = { text = it },
            textStyle = TextStyle(color = pal.text, fontSize = 15.sp),
            cursorBrush = SolidColor(Red),
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp).padding(top = 6.dp).panel(10.dp).padding(10.dp),
        )
        if (err != null) T(err, 11f, Modifier.padding(top = 4.dp), color = Red, maxLines = 3)
        else if (text.isNotBlank() && pts.size < 2) T("Enter at least 2 points.", 11f, Modifier.padding(top = 4.dp), color = Amber)
        else if (pts.size >= 2) T("${pts.size} points, ${pts.first().first.toInt()}–${pts.last().first.toInt()} rpm.", 11f, Modifier.padding(top = 4.dp), color = Green)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HBtn(Modifier.weight(1f).height(42.dp), onClick = { text = "" }) { T("CLEAR", 13f, bold = true) }
            HBtn(Modifier.weight(1f).height(42.dp), selected = true, onClick = {
                if (err == null && (text.isBlank() || pts.size >= 2)) { S.targetCurve.value = text.trim(); onClose() }
            }) { T(tr("SAVE"), 13f, bold = true, color = Red) }
        }
    }
}
