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

enum class IconType { FREEZE, SPEAKER, LOCK, LOCK_OPEN, MORE, STROBE, INHARM, BACK, TRASH, TEMPER, EXPORT, IMPORT, HARMONICS }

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
        IconType.HARMONICS -> {
            // Oś i malejące słupki harmonicznych.
            drawLine(color, Offset(px(0.12f), py(0.86f)), Offset(px(0.90f), py(0.86f)), w, StrokeCap.Round)
            val hs = floatArrayOf(0.70f, 0.52f, 0.60f, 0.38f, 0.26f)
            for (i in hs.indices) {
                val x = px(0.20f + i * 0.16f)
                drawLine(color, Offset(x, py(0.86f)), Offset(x, py(0.86f - hs[i])), w * 1.3f, StrokeCap.Round)
            }
        }
        IconType.INHARM -> {
            // Osie i krzywa rosnąca ku górnemu rogowi z punktami pomiarowymi.
            drawLine(color, Offset(px(0.14f), py(0.12f)), Offset(px(0.14f), py(0.86f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.14f), py(0.86f)), Offset(px(0.90f), py(0.86f)), w, StrokeCap.Round)
            val c = Path().apply {
                moveTo(px(0.20f), py(0.56f)); lineTo(px(0.38f), py(0.66f)); lineTo(px(0.56f), py(0.60f))
                lineTo(px(0.72f), py(0.38f)); lineTo(px(0.86f), py(0.14f))
            }
            drawPath(c, color, style = st)
            for ((a, b) in listOf(0.38f to 0.66f, 0.72f to 0.38f)) drawCircle(color, w * 0.9f, Offset(px(a), py(b)))
        }
        IconType.TEMPER -> {
            // Schody: kolejne kroki temperacji.
            val pts = listOf(0.14f to 0.80f, 0.14f to 0.60f, 0.38f to 0.60f, 0.38f to 0.40f, 0.62f to 0.40f, 0.62f to 0.20f, 0.86f to 0.20f)
            for (i in 0 until pts.size - 1) {
                drawLine(color, Offset(px(pts[i].first), py(pts[i].second)), Offset(px(pts[i + 1].first), py(pts[i + 1].second)), w, StrokeCap.Round)
            }
            drawLine(color, Offset(px(0.14f), py(0.80f)), Offset(px(0.86f), py(0.80f)), w, StrokeCap.Round)
        }
        IconType.EXPORT, IconType.IMPORT -> {
            // Taca z otwartą górą i strzałka: w górę (eksport) albo w dół (import).
            drawLine(color, Offset(px(0.18f), py(0.62f)), Offset(px(0.18f), py(0.84f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.18f), py(0.84f)), Offset(px(0.82f), py(0.84f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.82f), py(0.84f)), Offset(px(0.82f), py(0.62f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.5f), py(0.16f)), Offset(px(0.5f), py(0.66f)), w, StrokeCap.Round)
            val up = type == IconType.EXPORT
            val tipY = if (up) 0.16f else 0.66f
            val baseY = if (up) 0.40f else 0.42f
            drawLine(color, Offset(px(0.5f), py(tipY)), Offset(px(0.30f), py(baseY)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.5f), py(tipY)), Offset(px(0.70f), py(baseY)), w, StrokeCap.Round)
        }
        IconType.BACK -> {
            drawLine(color, Offset(px(0.84f), py(0.5f)), Offset(px(0.18f), py(0.5f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.18f), py(0.5f)), Offset(px(0.42f), py(0.26f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.18f), py(0.5f)), Offset(px(0.42f), py(0.74f)), w, StrokeCap.Round)
        }
        IconType.TRASH -> {
            drawLine(color, Offset(px(0.16f), py(0.26f)), Offset(px(0.84f), py(0.26f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.38f), py(0.26f)), Offset(px(0.38f), py(0.14f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.62f), py(0.26f)), Offset(px(0.62f), py(0.14f)), w, StrokeCap.Round)
            drawLine(color, Offset(px(0.38f), py(0.14f)), Offset(px(0.62f), py(0.14f)), w, StrokeCap.Round)
            val t = Path().apply {
                moveTo(px(0.24f), py(0.26f)); lineTo(px(0.29f), py(0.86f)); lineTo(px(0.71f), py(0.86f)); lineTo(px(0.76f), py(0.26f))
            }
            drawPath(t, color, style = st)
            drawLine(color, Offset(px(0.43f), py(0.40f)), Offset(px(0.44f), py(0.72f)), w * 0.8f, StrokeCap.Round)
            drawLine(color, Offset(px(0.57f), py(0.40f)), Offset(px(0.56f), py(0.72f)), w * 0.8f, StrokeCap.Round)
        }
        IconType.MORE -> {
            for (k in -1..1) drawCircle(color, 0.07f * s, Offset(px(0.5f + k * 0.26f), py(0.5f)))
        }
    }
}

/** Przycisk-ikona: pole dotyku 44 dp, ikona 24 dp. */
@Composable
fun IconButton(type: IconType, active: Boolean, tintOverride: Color? = null, onClick: () -> Unit) {
    val pal = LocalPalette.current
    val tint = tintOverride ?: if (active) pal.needle else pal.accent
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
