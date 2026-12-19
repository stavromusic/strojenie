package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import pl.strojenie.fortepianow.engine.Partial

private const val HARM_COUNT = 10
private const val HARM_RANGE_DB = 40.0
/** Dwie harmoniczne uznajemy za wspólne, gdy różnią się o mniej niż tyle centów. */
private const val COMMON_CENTS = 30.0

val HARM_YELLOW = Color(0xFFE2B93B)
val HARM_RED = Color(0xFFD9473B)
val HARM_BLUE = Color(0xFF4A90E2)

private fun midiOf(f: Double) = 69.0 + 12.0 * ln(f / 440.0) / ln(2.0)

/**
 * Harmoniczne (do 10) jako pionowe słupki o szerokości czarnego klawisza, wycentrowane na klawiszach,
 * na które wypadają ich częstotliwości. Nad słupkiem numer harmonicznej. Wysokość: poziom względem
 * najsilniejszej harmonicznej danego dźwięku (dB). Zestaw [a] żółty, zestaw [b] czerwony, harmoniczne
 * wspólne obu zestawów (ten sam klawisz) niebieskie. Położenie z klawiatury [geom] (przesuwa się razem z nią).
 */
@Composable
fun HarmonicsView(
    a: List<Partial>,
    b: List<Partial>,
    stale: Boolean,
    geom: KeyGeom,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val measurer = rememberTextMeasurer()
    Canvas(modifier.clipToBounds()) {
        drawRect(pal.panel)
        val h = size.height
        val w = geom.whiteW
        val scroll = geom.left * w
        for (i in 1..2) {
            val y = (h * i / 3f).toInt() + 0.5f
            drawLine(pal.line.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f)
        }
        val la = a.filter { it.n in 1..HARM_COUNT }
        val lb = b.filter { it.n in 1..HARM_COUNT }
        val maxA = la.firstOrNull { it.n == 1 }?.amplitude ?: la.maxOfOrNull { it.amplitude } ?: 0.0
        val maxB = lb.firstOrNull { it.n == 1 }?.amplitude ?: lb.maxOfOrNull { it.amplitude } ?: 0.0
        val barW = w * 0.6f                        // szerokość czarnego klawisza
        val labelStyle = TextStyle(fontSize = 11.sp, color = pal.text)
        val labelH = 13.sp.toPx()
        val top = labelH * 2f + 4f
        val alpha = if (stale) 0.9f else 1f

        fun key(p: Partial) = midiOf(p.freq).roundToInt()
        // Pas klawisza: ta sama geometria co czarny klawisz (górna powierzchnia, bez fazowania), kąty proste.
        val inset = w * 0.6f * 0.13f
        fun barX(m: Int): Pair<Float, Float> {
            val c = KeyLayout.center(m) * w - scroll
            val x0 = (c - w * 0.6f / 2f).roundToInt().toFloat() + inset
            val x1 = (c + w * 0.6f / 2f).roundToInt().toFloat() - inset
            return x0.roundToInt().toFloat() to x1.roundToInt().toFloat().coerceAtLeast(x0.roundToInt() + 2f)
        }
        fun frac(p: Partial, maxAmp: Double): Float {
            if (p.n == 1) return 1f
            val db = 20.0 * log10(p.amplitude / maxAmp)
            return (0.70 + 0.25 * (1.0 + db / HARM_RANGE_DB).coerceIn(0.0, 1.0)).toFloat()
        }
        fun label(text: String, cx: Float, yBottom: Float) {
            val t = measurer.measure(text, labelStyle, maxLines = 1, softWrap = false)
            drawText(t, topLeft = Offset(cx - t.size.width / 2f, yBottom - t.size.height))
        }
        fun draw(p: Partial, maxAmp: Double, color: Color, other: Partial?) {
            val m = key(p)
            if (m < KeyLayout.FIRST || m > KeyLayout.LAST || maxAmp <= 0.0) return
            val (x0, x1) = barX(m)
            if (x1 < 0f || x0 > size.width) return
            val y0 = h - (h - top) * frac(p, maxAmp)
            drawRect(color.copy(alpha = alpha), Offset(x0, y0), Size(x1 - x0, h - y0))
            if (other == null) label(p.n.toString(), (x0 + x1) / 2f, y0 - 1f)
        }
        /** Harmoniczna wspólna: jeden niebieski słupek (wyższy z dwóch); numer pierwszego dźwięku na górze, drugiego pod nim. */
        fun drawCommon(pa: Partial, pb: Partial) {
            val m = key(pa)
            if (m < KeyLayout.FIRST || m > KeyLayout.LAST) return
            val (x0, x1) = barX(m)
            if (x1 < 0f || x0 > size.width) return
            val fa = if (maxA > 0.0) frac(pa, maxA) else 0f
            val fb = if (maxB > 0.0) frac(pb, maxB) else 0f
            val y0 = h - (h - top) * max(fa, fb)
            drawRect(HARM_BLUE.copy(alpha = alpha), Offset(x0, y0), Size(x1 - x0, h - y0))
            val cx = (x0 + x1) / 2f
            label(pb.n.toString(), cx, y0 - 1f)
            label(pa.n.toString(), cx, y0 - 1f - labelH)
        }
        fun match(p: Partial, other: List<Partial>) = other.firstOrNull {
            abs(1200.0 * ln(p.freq / it.freq) / ln(2.0)) < COMMON_CENTS || key(it) == key(p)
        }

        for (p in la) { if (match(p, lb) == null) draw(p, maxA, HARM_YELLOW, null) }
        for (p in lb) { if (match(p, la) == null) draw(p, maxB, HARM_RED, null) }
        for (p in la) { val q = match(p, lb); if (q != null) drawCommon(p, q) }
    }
}
