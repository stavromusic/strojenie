package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import pl.strojenie.fortepianow.engine.SpectrumSlice
import pl.strojenie.fortepianow.engine.UnisonView
import androidx.compose.animation.core.animate
import androidx.compose.runtime.LaunchedEffect

private val PL = Locale("pl", "PL")

/** Domyślny i największy widoczny zakres: ±260 ct wokół częstotliwości docelowej. */
private const val FULL = 260f

/** Stała skala domyślna: ±40 ct (struny chóru są wąskimi, rozdzielonymi pikami); szczypanie zmienia ją ręcznie. */
private const val DEFAULT_HALF = 40f

/**
 * Widmo wokół mierzonego alikwotu: oś pozioma w centach (dół) i w Hz (góra). Szczypanie zbliża,
 * przeciągnięcie przesuwa, podwójne dotknięcie przywraca stałą skalę ±40 ct. Czerwona kreska pośrodku jest
 * stała i oznacza częstotliwość docelową; widmo przesuwa się względem niej wraz z wysokością dźwięku.
 */
@Composable
fun SpectrumPanel(
    slice: SpectrumSlice?,
    unison: UnisonView? = null,
    stale: Boolean,
    hint: String? = null,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val measurer = rememberTextMeasurer()
    var half by remember { mutableFloatStateOf(DEFAULT_HALF) }     // połowa widocznego zakresu, ct
    var mid by remember { mutableFloatStateOf(0f) }        // środek widocznego zakresu, ct

    Canvas(
        modifier
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val w = size.width.toFloat()
                    val newHalf = (half / zoom).coerceIn(4f, FULL)
                    // Punkt pod palcami zostaje w miejscu.
                    val cAtFinger = mid + (centroid.x / w - 0.5f) * 2f * half
                    mid = cAtFinger - (centroid.x / w - 0.5f) * 2f * newHalf - pan.x / w * 2f * newHalf
                    half = newHalf
                    mid = mid.coerceIn(-FULL + half, FULL - half)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { half = DEFAULT_HALF; mid = 0f })
            }
    ) {
        val w = size.width
        val h = size.height
        drawRect(pal.panel)
        val topPad = 22.dp.toPx()
        val botPad = 22.dp.toPx()
        val plotH = h - topPad - botPad
        if (plotH <= 10f) return@Canvas

        val small = TextStyle(fontSize = 12.sp, color = pal.dim)
        fun xOf(c: Float) = (c - (mid - half)) / (2f * half) * w
        fun txt(s: String, x: Float, y: Float, st: TextStyle, center: Boolean = true) {
            val r = measurer.measure(s, st, maxLines = 1, softWrap = false)
            drawText(r, topLeft = Offset(if (center) x - r.size.width / 2f else x, y))
        }

        if (hint != null) {
            val r = measurer.measure(hint, TextStyle(fontSize = 16.sp, color = pal.dim), maxLines = 2)
            drawText(r, topLeft = Offset((w - r.size.width) / 2f, (h - r.size.height) / 2f))
            return@Canvas
        }

        // Siatka i opisy: krok tak dobrany, by było ok. 4-8 linii.
        val range = 2f * half
        val steps = floatArrayOf(1f, 2f, 5f, 10f, 20f, 50f)
        var step = steps.last()
        for (s in steps) if (range / s <= 8f) { step = s; break }
        var c = (floor((mid - half) / step) * step)
        val hzStep = (slice?.centerHz ?: 440.0) * Math.log(2.0) / 1200.0 * step
        val hzDecimals = if (hzStep >= 1.0) 0 else if (hzStep >= 0.1) 1 else 2
        while (c <= mid + half + 0.001f) {
            val x = floor(xOf(c)) + 0.5f
            if (x in 0f..w) {
                val isZero = abs(c) < 0.001f
                // Zerowej linii siatki nie rysujemy: w tym miejscu stoi czerwona kreska (inaczej kreska wyglądałaby na podwójną).
                if (!isZero) drawLine(pal.line, Offset(x, topPad), Offset(x, h - botPad), 1f)
                if (slice != null) {
                    val hz = slice.centerHz * 2.0.pow(c / 1200.0)
                    txt(String.format(PL, "%.${hzDecimals}f", hz), x, 3f, small)
                }
                val label = if (isZero) "0" else String.format(PL, "%+d", c.roundToInt())
                txt(label, x, h - botPad + 3f, small)
            }
            c += step
        }
        // Linie poziome (25/50/75 %).
        for (k in 1..3) {
            val y = floor(topPad + plotH * k / 4f) + 0.5f
            drawLine(pal.line.copy(alpha = 0.5f), Offset(0f, y), Offset(w, y), 1f)
        }

        // Zielone linie: ±100 ct (sąsiednie półtony).
        for (g in floatArrayOf(-100f, 100f)) {
            val gx = floor(xOf(g)) + 0.5f
            if (gx in 0f..w) drawLine(Color(0xFF7CC66A), Offset(gx, topPad), Offset(gx, h - botPad), 1f)
        }

        // Stała czerwona kreska: częstotliwość docelowa.
        // Szerokość 2 px na współrzędnej całkowitej obejmuje dokładnie dwie kolumny pikseli (bez rozmycia).
        val cx = floor(xOf(0f)) + 1f
        val centerLine = { drawLine(pal.red, Offset(cx, topPad), Offset(cx, h - botPad), 2f) }

        // Krzywa widma.
        if (slice == null) { if (cx in 0f..w) centerLine(); return@Canvas }
        val useUnison = unison != null && half <= unison.halfRangeCents.toFloat() + 0.5f
        val v = if (useUnison) unison!!.values else slice.values
        val rangeC = if (useUnison) unison!!.halfRangeCents.toFloat() else slice.halfRangeCents.toFloat()
        val n = v.size
        val line = Path()
        var started = false
        val amp = if (stale) 0.5f else 1f
        val baseY = h - botPad
        for (i in 0 until n) {
            val cc = -rangeC + 2f * rangeC * i / (n - 1)
            val x = xOf(cc)
            if (x < -4f || x > w + 4f) continue
            val y = baseY - (if (useUnison) v[i] * v[i] * v[i] * v[i] else v[i] * v[i] * v[i]) * plotH   // potęga zwęża pik, by był ostrą kreską
            if (!started) { line.moveTo(x, y); started = true }
            else { line.lineTo(x, y) }
        }
        if (started) {
            drawPath(line, pal.text.copy(alpha = amp), style = Stroke(width = 1.5f))
        }
        if (cx in 0f..w) centerLine()

        // Rozdzielone struny chóru: znacznik i odległość od zera (ct) nad każdym pikiem.
        if (useUnison) {
            val st = TextStyle(fontSize = 14.sp, color = pal.accent.copy(alpha = amp))
            unison!!.peaks.forEachIndexed { k, pk ->
                val px = xOf(pk.cents.toFloat())
                if (px < 0f || px > w) return@forEachIndexed
                val py = baseY - (pk.rel.toFloat().let { it * it * it * it }) * plotH
                drawLine(pal.accent.copy(alpha = 0.6f * amp), Offset(floor(px) + 0.5f, py), Offset(floor(px) + 0.5f, baseY), 1f)
                drawCircle(pal.accent.copy(alpha = amp), 3.5.dp.toPx(), Offset(px, py))
                val label = String.format(PL, "%+.1f", pk.cents)
                // Etykiety sąsiednich strun na przemian wyżej i niżej, by się nie zasłaniały.
                val ly = (py - 20.dp.toPx() - (k % 2) * 16.dp.toPx()).coerceAtLeast(2f)
                val r = measurer.measure(label, st, maxLines = 1, softWrap = false)
                val lx = (px - r.size.width / 2f).coerceIn(2f, w - r.size.width - 2f)
                drawText(r, topLeft = Offset(lx, ly))
            }
        }
    }
}

