package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class IconType { FREEZE, SPEAKER, LOCK, LOCK_OPEN, MORE, STROBE }

/** Ikona rysowana w kwadracie [s] px od punktu (x0, y0); kreska ma stałą grubość w px. */
private fun DrawScope.drawIcon(type: IconType, color: Color, x0: Float, y0: Float, s: Float, w: Float) {
    val st = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun px(v: Float) = x0 + v * s
    fun py(v: Float) = y0 + v * s
    when (type) {
        IconType.FREEZE -> {
            val cx = px(0.5f); val cy = py(0.5f); val r = 0.40f * s
            for (k in 0 until 3) {
                val a = (k * 60.0 + 90.0) * PI / 180.0
                val dx = (cos(a) * r).toFloat(); val dy = (sin(a) * r).toFloat()
                drawLine(color, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), w, StrokeCap.Round)
                for (sign in intArrayOf(-1, 1)) {
                    val tx = cx + sign * dx; val ty = cy + sign * dy
                    for (side in intArrayOf(-1, 1)) {
                        val b = a + (if (sign > 0) PI else 0.0) + side * 0.62
                        val l = 0.17f * s
                        drawLine(color, Offset(tx, ty),
                            Offset(tx + (cos(b) * l).toFloat(), ty + (sin(b) * l).toFloat()), w, StrokeCap.Round)
                    }
                }
            }
        }
        IconType.SPEAKER -> {
            val p = Path().apply {
                moveTo(px(0.12f), py(0.40f)); lineTo(px(0.30f), py(0.40f)); lineTo(px(0.50f), py(0.22f))
                lineTo(px(0.50f), py(0.78f)); lineTo(px(0.30f), py(0.60f)); lineTo(px(0.12f), py(0.60f)); close()
            }
            drawPath(p, color, style = st)
            for (r in floatArrayOf(0.20f, 0.36f)) {
                drawArc(color, -42f, 84f, false,
                    Offset(px(0.50f - r + 0.06f), py(0.5f - r)), Size(2 * r * s, 2 * r * s), style = st)
            }
        }
        IconType.LOCK, IconType.LOCK_OPEN -> {
            val open = type == IconType.LOCK_OPEN
            drawRoundRect(color, Offset(px(0.22f), py(0.46f)), Size(0.56f * s, 0.38f * s),
                CornerRadius(0.07f * s), style = st)
            val sh = Path().apply {
                moveTo(px(0.34f), py(0.46f)); lineTo(px(0.34f), py(0.34f))
                arcTo(androidx.compose.ui.geometry.Rect(px(0.34f), py(0.14f), px(0.66f), py(0.54f)), 180f, 180f, false)
                if (open) lineTo(px(0.66f), py(0.30f)) else lineTo(px(0.66f), py(0.46f))
            }
            drawPath(sh, color, style = st)
            drawCircle(color, w * 0.8f, Offset(px(0.5f), py(0.65f)))
        }
        IconType.STROBE -> {
            // Ramka skali z pionową kreską pośrodku i kreskami podziałki po bokach.
            drawRoundRect(color, Offset(px(0.08f), py(0.26f)), Size(0.84f * s, 0.48f * s), CornerRadius(0.06f * s), style = st)
            drawLine(color, Offset(px(0.5f), py(0.10f)), Offset(px(0.5f), py(0.90f)), w * 1.4f, StrokeCap.Round)
            for (k in floatArrayOf(0.26f, 0.38f, 0.62f, 0.74f)) {
                drawLine(color, Offset(px(k), py(0.26f)), Offset(px(k), py(0.40f)), w * 0.8f, StrokeCap.Round)
                drawLine(color, Offset(px(k), py(0.74f)), Offset(px(k), py(0.60f)), w * 0.8f, StrokeCap.Round)
            }
        }
        IconType.MORE -> {
            for (k in -1..1) drawCircle(color, 0.07f * s, Offset(px(0.5f + k * 0.26f), py(0.5f)))
        }
    }
}

/** Przycisk-ikona: pole dotyku 44 dp, ikona 24 dp. */
@Composable
fun IconButton(type: IconType, active: Boolean, onClick: () -> Unit) {
    val pal = LocalPalette.current
    val tint = if (active) pal.needle else pal.accent
    Box(
        Modifier.size(44.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(26.dp)) {
            drawIcon(type, tint, 0f, 0f, size.width, 1.8.dp.toPx())
        }
    }
}

/** Zaokrąglona grupa ikon, jak w aplikacji wzorcowej. */
@Composable
fun IconPill(content: @Composable () -> Unit) {
    val pal = LocalPalette.current
    Row(
        Modifier.background(pal.pill, RoundedCornerShape(22.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) { content() }
}
