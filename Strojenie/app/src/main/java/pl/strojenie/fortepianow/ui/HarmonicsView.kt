package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import pl.strojenie.fortepianow.engine.Partial

private const val HARM_COUNT = 10
private const val HARM_RANGE_DB = 30.0
/** Dwie harmoniczne uznajemy za wspólne, gdy różnią się o mniej niż tyle centów. */
private const val COMMON_CENTS = 30.0

val HARM_YELLOW = Color(0xFFFFC800)
val HARM_RED = Color(0xFFE5483C)
val HARM_BLUE = Color(0xFF3F8FE8)

private fun midiOf(f: Double) = 69.0 + 12.0 * ln(f / 440.0) / ln(2.0)

/**
 * Harmoniczne (do 10) jako pionowe słupki o szerokości czarnego klawisza, wycentrowane na widocznej górnej
 * części klawisza (białego między czarnymi, czarnego pośrodku). Numer białą cyfrą w środku, u góry słupka.
 * Najsilniejsza harmoniczna ma pełną wysokość, pozostałe 72–100%. Zestaw [a] żółty, [b] czerwony,
 * wspólne (ten sam klawisz) niebieskie. Położenie z klawiatury [geom], więc słupki jadą razem z nią.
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
        val maxA = la.maxOfOrNull { it.amplitude } ?: 0.0
        val maxB = lb.maxOfOrNull { it.amplitude } ?: 0.0
        val alpha = if (stale) 0.9f else 1f
        val barW = (w * 0.56f).roundToInt().toFloat().coerceAtLeast(3f)     // nieco węższy niż czarny klawisz, żeby sąsiednie słupki się nie zlewały
        val outline = max(1.5f, density * 1.2f)                          // obwódka w kolorze tła rozdzielająca słupki
        val rad = barW * 0.2f                                                  // lekko zaokrąglona tylko góra
        val topGap = 3.dp.toPx()

        // Rozmiar cyfr: jak największy, aby "10" mieściło się w słupku; 1–9 dużo większe jak na wzorcu.
        fun style(px: Float) = TextStyle(
            fontSize = TextUnit(px / density, TextUnitType.Sp), color = Color.White, fontWeight = FontWeight.Medium
        )
        var px1 = barW * 0.78f
        var px2 = barW * 0.56f
        while (px2 > 6f && measurer.measure("10", style(px2), maxLines = 1, softWrap = false).size.width > barW - 2f) px2 -= 1f
        px1 = min(px1, px2 * 1.45f).coerceAtLeast(px2)
        val h1 = measurer.measure("1", style(px1), maxLines = 1, softWrap = false).size.height.toFloat()

        fun key(p: Partial) = midiOf(p.freq).roundToInt()
        fun barLeft(m: Int): Float = (KeyLayout.topCenter(m) * w - scroll - barW / 2f).roundToInt().toFloat()
        fun frac(p: Partial, maxAmp: Double): Float {
            val db = 20.0 * log10(p.amplitude / maxAmp)
            return (0.72 + 0.28 * (1.0 + db / HARM_RANGE_DB).coerceIn(0.0, 1.0)).toFloat()
        }
        fun bar(x0: Float, y0: Float, base: Color) {
            val c = base.copy(alpha = alpha)
            val path = Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(
                    left = x0, top = y0, right = x0 + barW, bottom = h + rad,
                    topLeftCornerRadius = CornerRadius(rad, rad), topRightCornerRadius = CornerRadius(rad, rad),
                    bottomRightCornerRadius = CornerRadius.Zero, bottomLeftCornerRadius = CornerRadius.Zero))
            }
            // Obwódka w kolorze tła: odcina słupek od sąsiadów.
            drawRect(pal.panel, Offset(x0 - outline, y0 - outline), Size(barW + 2f * outline, h - y0 + outline))
            // Jednolity kolor + efekt 3D: jasny pas z lewej, cień z prawej, jasna czapka u góry (walec).
            drawPath(path, c)
            clipPath(path) {
                drawRect(Color.White.copy(alpha = 0.30f * alpha), Offset(x0, y0), Size(barW * 0.22f, h))
                drawRect(Color.White.copy(alpha = 0.12f * alpha), Offset(x0 + barW * 0.22f, y0), Size(barW * 0.16f, h))
                drawRect(Color.Black.copy(alpha = 0.18f * alpha), Offset(x0 + barW * 0.70f, y0), Size(barW * 0.30f, h))
                drawRect(Color.White.copy(alpha = 0.22f * alpha), Offset(x0, y0), Size(barW, max(2f, barW * 0.12f)))
            }
        }
        fun number(n: Int, x0: Float, yTop: Float) {
            val st = if (n >= 10) style(px2) else style(px1)
            val t = measurer.measure(n.toString(), st, maxLines = 1, softWrap = false)
            drawText(t, topLeft = Offset(x0 + (barW - t.size.width) / 2f, yTop + (h1 - t.size.height) / 2f))
        }
        fun visible(x0: Float) = x0 + barW >= 0f && x0 <= size.width
        fun valid(m: Int) = m >= KeyLayout.FIRST && m <= KeyLayout.LAST

        fun match(p: Partial, other: List<Partial>) = other.firstOrNull {
            abs(1200.0 * ln(p.freq / it.freq) / ln(2.0)) < COMMON_CENTS || key(it) == key(p)
        }
        val bars = topGap
        for (p in la) {
            if (match(p, lb) != null || maxA <= 0.0 || !valid(key(p))) continue
            val x0 = barLeft(key(p)); if (!visible(x0)) continue
            val y0 = h - (h - bars) * frac(p, maxA)
            bar(x0, y0, HARM_YELLOW); number(p.n, x0, y0 + 2f)
        }
        for (p in lb) {
            if (match(p, la) != null || maxB <= 0.0 || !valid(key(p))) continue
            val x0 = barLeft(key(p)); if (!visible(x0)) continue
            val y0 = h - (h - bars) * frac(p, maxB)
            bar(x0, y0, HARM_RED); number(p.n, x0, y0 + 2f)
        }
        // Wspólne: jeden niebieski słupek (wyższy z dwóch); numer pierwszego dźwięku u góry, drugiego pod nim.
        for (pa in la) {
            val pb = match(pa, lb) ?: continue
            if (maxA <= 0.0 || maxB <= 0.0 || !valid(key(pa))) continue
            val x0 = barLeft(key(pa)); if (!visible(x0)) continue
            val y0 = h - (h - bars) * max(frac(pa, maxA), frac(pb, maxB))
            bar(x0, y0, HARM_BLUE)
            number(pa.n, x0, y0 + 2f)
            number(pb.n, x0, y0 + 2f + h1 * 1.05f)
        }
    }
}
