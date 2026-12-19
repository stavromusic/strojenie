package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Skala pasku strobo: nieliniowa, symetryczna względem zera. Tablica [table] przypisuje wartościom
 * w centach położenie jako ułamek połowy szerokości paska; między punktami interpolacja liniowa.
 */
class StrobeScale(
    val table: List<Pair<Float, Float>>,
    val labels: List<Float>,
    val ticks: List<Float>,
) {
    /** Położenie (ułamek połowy szerokości, ze znakiem) dla wartości [cents] ct. */
    fun frac(cents: Float): Float {
        val a = abs(cents)
        var f = table.last().second
        if (a < table.last().first) {
            for (i in 1 until table.size) {
                if (a <= table[i].first) {
                    val (c0, f0) = table[i - 1]; val (c1, f1) = table[i]
                    f = f0 + (f1 - f0) * (a - c0) / (c1 - c0)
                    break
                }
            }
        }
        return if (cents < 0f) -f else f
    }
    val maxCents: Float get() = table[table.size - 2].first

    companion object {
        // Szeroki ekran (poziomo): zakres do ±50 ct, opisy 1 5 10 20 30 50 (położenia jak we wzorcu).
        val WIDE = StrobeScale(
            listOf(0f to 0f, 1f to .096f, 2f to .165f, 3f to .22f, 5f to .274f, 7f to .35f, 10f to .427f, 15f to .54f,
                20f to .635f, 30f to .805f, 40f to .91f, 50f to 1f, 100f to 1f),
            listOf(1f, 5f, 10f, 20f, 30f, 50f),
            listOf(1f, 2f, 3f, 4f, 5f, 7f, 10f, 15f, 20f, 30f, 40f, 50f)
        )
        // Wąski ekran (pionowo): zakres do ±50 ct, opisy 1 5 20 50.
        val NARROW = StrobeScale(
            listOf(0f to 0f, 1f to .17f, 2f to .27f, 3f to .34f, 5f to .41f, 10f to .60f, 15f to .69f, 20f to .76f,
                30f to .87f, 40f to .94f, 50f to 1f, 100f to 1f),
            listOf(1f, 5f, 20f, 50f),
            listOf(1f, 2f, 3f, 4f, 5f, 10f, 15f, 20f, 30f, 40f, 50f)
        )
        // Tryb dokładny (dotknięcie paska): zakres do ±10 ct.
        val FINE = StrobeScale(
            listOf(0f to 0f, 1f to .13f, 2f to .25f, 4f to .40f, 6f to .55f, 8f to .70f, 10f to .85f, 20f to 1f),
            listOf(1f, 2f, 4f, 6f, 8f, 10f),
            listOf(0.5f, 1f, 1.5f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f)
        )
    }
}

/** Wygląd jak we wzorcu: czarne tło, kremowe pasma, jasnoszare opisy (we wszystkich skórkach i trybach). */
private val STROBE_BG = Color(0xFF0E0E0F)
private val STROBE_BAR = Color(0xFFCFC7A8)
private val STROBE_TEXT = Color(0xFFE4E2DA)
private val STROBE_LINE = Color(0xFF3A3A3C)

/** Prędkość pasm: 7,5 obrotu na minutę na każdy cent odchylenia. */
internal const val STROBE_RPM_PER_CENT = 7.5f
/** Odchylenie, od którego prędkość już nie rośnie (ct). */
internal const val STROBE_MAX_CENTS = 20f

/**
 * Prędkość pasm (okresów na sekundę) dla odchylenia [c] ct: rośnie liniowo, [STROBE_RPM_PER_CENT]
 * obrotów na minutę na cent, i przy [STROBE_MAX_CENTS] ct osiąga maksimum (po przeliczeniu ok. 0,46 okresu pasm na sekundę).
 */
/** Pomiar z filmu: pasma aplikacji wzorcowej poruszają się ok. 5,4 raza wolniej niż "obroty tarczy" (okres pasm = ok. 48% szerokości). */
private const val BAND_PERIODS_PER_REV = 5.4f

internal fun bandSpeed(c: Float): Float {
    val v = STROBE_RPM_PER_CENT / 60f / BAND_PERIODS_PER_REV * minOf(abs(c), STROBE_MAX_CENTS)
    return if (c < 0f) -v else v
}

/**
 * Pasek strobo. [cents] to odchylenie od dźwięku wzorcowego (null: brak pomiaru). Jasne pasma
 * przesuwają się tym szybciej, im dalej od zera, i stoją w miejscu przy czystym stroju;
 * czerwona/bursztynowa kreska pokazuje wartość na skali.
 */
@Composable
fun StrobeView(
    cents: Double?,
    stale: Boolean,
    zoom: Float,
    onZoom: (Float) -> Unit,
    bands: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val target by rememberUpdatedState(cents)
    val isStale by rememberUpdatedState(stale)
    var shown by remember { mutableFloatStateOf(0f) }
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { t ->
                val dt = if (last == 0L) 0f else ((t - last) / 1e9f).coerceIn(0f, 0.1f)
                last = t
                val c = target
                if (c != null) {
                    val cc = c.toFloat().coerceIn(-200f, 200f)
                    shown += (cc - shown) * (1f - exp(-dt * 14f))
                    phase += bandSpeed(cc) * dt
                }
            }
        }
    }

    val zoomNow by rememberUpdatedState(zoom)
    // Powiększenie skali tylko w poziomie: rozsunięcie dwoma palcami (liczy się wyłącznie zmiana skali).
    Canvas(modifier.pointerInput(Unit) {
        detectTransformGestures { _, _, z, _ -> onZoom((zoomNow * z).coerceIn(1f, 12f)) }
    }) {
        val w = size.width
        val h = size.height
        val wide = w > 600.dp.toPx()
        // Od powiększenia 3x skala przechodzi na dokładną tabelę (do +-20 ct), dalej rozciąga się ją dalej.
        val sc = if (zoom >= 3f) StrobeScale.FINE else if (wide) StrobeScale.WIDE else StrobeScale.NARROW
        val zEff = if (zoom >= 3f) zoom / 3f else zoom
        val cx = (w / 2f).roundToInt().toFloat()
        val half = w / 2f * zEff
        val one = 1f
        val hasValue = target != null

        drawRect(STROBE_BG)

        // Jasne pasma strobo: wszystkie tej samej grubości i w tych samych odstępach, miękkie brzegi,
        // między nimi czarne tło (jak we wzorcu). Przesuwają się także po wybrzmieniu dźwięku.
        if (hasValue && bands) {
            val period = if (wide) w / 2.2f else w / 1.8f
            val ph = phase - floor(phase)
            val half = period * 0.19f                 // połowa szerokości pasma (całe pasmo ok. 38% okresu)
            val c0 = STROBE_BAR.copy(alpha = 0f)
            val c1 = STROBE_BAR.copy(alpha = 0.40f)
            val c2 = STROBE_BAR.copy(alpha = 0.92f)
            val kmax = (w / period).toInt() + 2
            for (k in -kmax..kmax) {
                val bx = cx + (ph + k) * period
                if (bx + half < 0f || bx - half > w) continue
                drawRect(
                    Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0f to c0, 0.15f to c1, 0.33f to c2, 0.67f to c2, 0.85f to c1, 1f to c0
                        ),
                        startX = bx - half, endX = bx + half
                    ),
                    topLeft = Offset(bx - half, one), size = androidx.compose.ui.geometry.Size(2 * half, h - 2 * one)
                )
            }
        }

        // Ramki górna i dolna (linie 1 px).
        drawLine(STROBE_LINE, Offset(0f, 0.5f), Offset(w, 0.5f), 1f)
        drawLine(STROBE_LINE, Offset(0f, h - 0.5f), Offset(w, h - 0.5f), 1f)

        // Podziałka.
        val tickShort = 8.dp.toPx()
        val tickLong = 14.dp.toPx()
        fun tickAt(x: Float, len: Float, color: Color, wd: Float) {
            val xx = floor(x) + 0.5f
            drawLine(color, Offset(xx, one), Offset(xx, one + len), wd)
            drawLine(color, Offset(xx, h - one), Offset(xx, h - one - len), wd)
        }
        for (t in sc.ticks) {
            if (t > sc.maxCents * 1.001f) continue
            if (sc.frac(t) * zEff > 1.001f) continue
            for (sgn in intArrayOf(-1, 1)) {
                val isLabel = sc.labels.contains(t)
                tickAt(cx + sgn * sc.frac(t) * half, if (isLabel) tickLong else tickShort, STROBE_TEXT, 1f)
            }
        }
        tickAt(cx.toFloat(), tickLong * 1.4f, STROBE_TEXT, 2f)

        // Opisy skali.
        val fs = if (h > 70.dp.toPx()) 20.sp else 17.sp
        val style = TextStyle(fontSize = fs, color = STROBE_TEXT, fontWeight = FontWeight.Medium)
        fun label(text: String, x: Float, st: TextStyle) {
            val r = measurer.measure(text, st, maxLines = 1, softWrap = false)
            val tl = Offset(x - r.size.width / 2f, (h - r.size.height) / 2f)
            // Obrys w kolorze tła: opisy czytelne także na jasnych pasmach.
            val halo = measurer.measure(text, st.copy(color = STROBE_BG), maxLines = 1, softWrap = false)
            for (dx in intArrayOf(-2, 0, 2)) for (dy in intArrayOf(-2, 0, 2)) {
                if (dx != 0 || dy != 0) drawText(halo, topLeft = Offset(tl.x + dx, tl.y + dy))
            }
            drawText(r, topLeft = tl)
        }
        label("0", cx, TextStyle(fontSize = fs, color = STROBE_TEXT))
        for (t in sc.labels) {
            if (sc.frac(t) * zEff > 1.001f) continue
            val txt = if (t == floor(t)) t.toInt().toString() else t.toString()
            for (sgn in intArrayOf(-1, 1)) label(txt, cx + sgn * sc.frac(t) * half, style)
        }

        // Wskazówka pomiaru.
        if (hasValue) {
            val x = (cx + sc.frac(shown) * half).coerceIn(2f, w - 2f)
            val nx = floor(x) + 0.5f
            val nw = (2.dp.toPx()).roundToInt().coerceAtLeast(2).toFloat()
            val color = pal.red
            drawLine(color, Offset(nx, one), Offset(nx, h - one), nw)
        }
    }
}
