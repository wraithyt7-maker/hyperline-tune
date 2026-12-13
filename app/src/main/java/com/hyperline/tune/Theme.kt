package com.hyperline.tune

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

val Red = Color(0xFFFF2020)
val RedDeep = Color(0xFF7A0000)
val Amber = Color(0xFFFFC107)
val Green = Color(0xFF3DDC84)

data class Pal(val bg: Color, val top: Color, val bottom: Color, val text: Color, val sub: Color, val dark: Boolean)

val DarkPal = Pal(Color.Black, Color(0xFF1C1C1C), Color(0xFF060606), Color.White, Color(0xFFA8A8A8), true)
val LightPal = Pal(Color(0xFFE9E9E9), Color(0xFFFFFFFF), Color(0xFFE0E0E0), Color(0xFF101010), Color(0xFF555555), false)
val LocalPal = compositionLocalOf { DarkPal }

fun fmtP(bar: Double) = if (S.psi.value) "%.1f".format(bar * 14.5038) else "%.2f".format(bar)
fun unitP() = if (S.psi.value) "psi" else "bar"
fun fmtT(c: Double) = "%.0f".format(if (S.fahrenheit.value) c * 9.0 / 5.0 + 32.0 else c)
fun unitT() = if (S.fahrenheit.value) "°F" else "°C"

/** Rounded dashboard panel with a red illuminated border. */
@Composable
fun Modifier.panel(corner: Dp = 14.dp, glow: Float = 1f, color: Color = Red): Modifier {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(corner)
    return this
        .drawBehind {
            val r = corner.toPx()
            for (i in 4 downTo 1) {
                drawRoundRect(
                    color.copy(alpha = (0.05f * glow * (5 - i)).coerceAtMost(0.9f)),
                    cornerRadius = CornerRadius(r),
                    style = Stroke(width = (i * 3).dp.toPx()),
                )
            }
        }
        .background(Brush.verticalGradient(listOf(pal.top, pal.bottom)), shape)
        .border(1.5.dp, color, shape)
}

/** Black carbon-fibre style background (diagonal weave drawn once and cached). */
@Composable
fun Modifier.carbon(): Modifier {
    val pal = LocalPal.current
    return this.background(pal.bg).drawWithCache {
        val p = Path()
        val step = 6.dp.toPx()
        var x = -size.height
        while (x < size.width) { p.moveTo(x, 0f); p.lineTo(x + size.height, size.height); x += step }
        x = 0f
        while (x < size.width + size.height) { p.moveTo(x, 0f); p.lineTo(x - size.height, size.height); x += step }
        val c = if (pal.dark) Color.White.copy(alpha = 0.035f) else Color.Black.copy(alpha = 0.05f)
        onDrawBehind { drawPath(p, c, style = Stroke(1f)) }
    }
}

@Composable
fun T(
    text: String, size: Float, modifier: Modifier = Modifier, color: Color = LocalPal.current.text,
    bold: Boolean = false, italic: Boolean = false, align: TextAlign? = null, maxLines: Int = 1,
) {
    Text(
        text, modifier, color = color, fontSize = size.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        textAlign = align, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun HBtn(
    modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.panel(12.dp, if (selected) 2.2f else 1f).clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
    )
}

@Composable
fun BtIcon(size: Dp = 18.dp, color: Color = Color.White) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(.25f * w, .3f * h); lineTo(.75f * w, .7f * h); lineTo(.5f * w, .92f * h)
            lineTo(.5f * w, .08f * h); lineTo(.75f * w, .3f * h); lineTo(.25f * w, .7f * h)
        }
        drawPath(p, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun BarcodeIcon(size: Dp = 18.dp, color: Color = Color.White) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val xs = listOf(.08f, .2f, .3f, .46f, .58f, .7f, .86f)
        val ws = listOf(1.5f, 1f, 2.2f, 1f, 2.2f, 1f, 1.5f)
        xs.forEachIndexed { i, x -> drawRect(color, Offset(x * w, .1f * h), Size(ws[i].dp.toPx(), .8f * h)) }
    }
}

@Composable
fun PulseIcon(size: Dp = 20.dp, color: Color = Color.White) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(0f, .55f * h); lineTo(.28f * w, .55f * h); lineTo(.4f * w, .15f * h)
            lineTo(.58f * w, .9f * h); lineTo(.7f * w, .55f * h); lineTo(w, .55f * h)
        }
        drawPath(p, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

class GaugeSpec(val label: String, val value: Double?, val min: Double, val max: Double, val text: String, val unit: String)

@Composable
fun GaugeView(g: GaugeSpec, modifier: Modifier) {
    val gv = g.value
    val frac = if (gv == null) 0f else ((gv - g.min) / (g.max - g.min)).coerceIn(0.0, 1.0).toFloat()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val d = minOf(maxWidth, maxHeight)
            Box(Modifier.size(d), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val s = size.minDimension
                    val c = center
                    val stroke = s * 0.075f
                    val rr = s / 2f - stroke * 1.1f
                    drawCircle(
                        Brush.linearGradient(listOf(Color(0xFFB0B0B0), Color(0xFF1A1A1A), Color(0xFF7A7A7A)), Offset(0f, 0f), Offset(s, s)),
                        radius = s / 2f - s * 0.015f, style = Stroke(s * 0.03f),
                    )
                    drawCircle(Color(0xFF070707), radius = s / 2f - s * 0.03f)
                    val tl = Offset(c.x - rr, c.y - rr)
                    val sz = Size(rr * 2, rr * 2)
                    drawArc(RedDeep.copy(alpha = 0.45f), 135f, 270f, false, tl, sz, style = Stroke(stroke))
                    if (gv != null && frac > 0f) {
                        drawArc(Red.copy(alpha = 0.25f), 135f, 270f * frac, false, tl, sz, style = Stroke(stroke * 2f, cap = StrokeCap.Round))
                        drawArc(Red, 135f, 270f * frac, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                    val ro = rr - stroke * 0.9f
                    for (i in 0..30) {
                        val a = Math.toRadians((135 + 9 * i).toDouble())
                        val len = if (i % 5 == 0) s * 0.07f else s * 0.035f
                        val p1 = Offset(c.x + (ro * cos(a)).toFloat(), c.y + (ro * sin(a)).toFloat())
                        val p2 = Offset(c.x + ((ro - len) * cos(a)).toFloat(), c.y + ((ro - len) * sin(a)).toFloat())
                        drawLine(Color.White.copy(alpha = 0.75f), p1, p2, strokeWidth = 1.2f)
                    }
                }
                val fs = (d.value * 0.19f).coerceIn(11f, 30f)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (gv != null) {
                        T(g.text, fs, color = Color.White, bold = true, italic = true)
                        T(g.unit, fs * 0.62f, color = Red)
                    } else T("N/A", fs * 0.8f, color = Color(0xFF9A9A9A), bold = true)
                }
            }
        }
        T(tr(g.label), 11f, bold = true, italic = true, align = TextAlign.Center)
    }
}

@Composable
fun SegBar(frac: Float, reqFrac: Float?, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val n = 44
        val gap = 2.dp.toPx()
        val w = (size.width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val on = (i + 0.5f) / n <= frac
            val col = if (on) lerp(RedDeep, Red, i / (n - 1f)) else Color(0xFF2B2B2B)
            drawRect(col, Offset(i * (w + gap), 0f), Size(w, size.height))
        }
        if (reqFrac != null) {
            val x = reqFrac.coerceIn(0f, 1f) * size.width
            val p = Path().apply { moveTo(x, size.height); lineTo(x - 5.dp.toPx(), size.height + 6.dp.toPx()); lineTo(x + 5.dp.toPx(), size.height + 6.dp.toPx()); close() }
            drawPath(p, Color.White)
        }
    }
}

class Series(val name: String, val color: Color, val data: FloatArray)

@Composable
fun MiniChart(
    series: List<Series>, modifier: Modifier, fixedMin: Float? = null, fixedMax: Float? = null,
    labels: Boolean = false, zeroLine: Boolean = false,
) {
    var lo = fixedMin ?: Float.MAX_VALUE
    var hi = fixedMax ?: -Float.MAX_VALUE
    for (s in series) for (v in s.data) if (!v.isNaN()) {
        if (fixedMin == null && v < lo) lo = v
        if (fixedMax == null && v > hi) hi = v
    }
    val hasData = lo <= hi
    if (hasData && (fixedMin == null || fixedMax == null)) {
        val pad = maxOf((hi - lo) * 0.08f, 0.05f)
        if (fixedMin == null) lo -= pad
        if (fixedMax == null) hi += pad
    }
    val l = lo; val h = hi
    Box(modifier) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            for (i in 0..4) {
                val y = size.height * i / 4f
                drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, y), Offset(size.width, y), 1f)
            }
            if (!hasData) return@Canvas
            val span = h - l
            if (zeroLine && l < 0f && h > 0f) {
                val y = size.height * (1f - (0f - l) / span)
                drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), 1.5f)
            }
            for (s in series) {
                val n = s.data.size
                if (n < 2) continue
                val p = Path()
                var pen = false
                for (i in 0 until n) {
                    val v = s.data[i]
                    if (v.isNaN()) { pen = false; continue }
                    val x = size.width * i / (n - 1f)
                    val y = size.height * (1f - (v - l) / span)
                    if (!pen) { p.moveTo(x, y); pen = true } else p.lineTo(x, y)
                }
                drawPath(p, s.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        if (labels && hasData) {
            T("%.2f".format(h), 9f, Modifier.align(Alignment.TopStart).padding(2.dp), color = LocalPal.current.sub)
            T("%.2f".format(l), 9f, Modifier.align(Alignment.BottomStart).padding(2.dp), color = LocalPal.current.sub)
        }
        if (!hasData) T("N/A", 14f, Modifier.align(Alignment.Center), color = LocalPal.current.sub, bold = true)
    }
}

@Composable
fun alarmPulse(): Float {
    val t = rememberInfiniteTransition(label = "alarm")
    val v by t.animateFloat(0.5f, 2.2f, infiniteRepeatable(tween(280), RepeatMode.Reverse), label = "pulse")
    return v
}
