package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.strojenie.fortepianow.engine.PianoGeometry
import pl.strojenie.fortepianow.engine.SpectrumSlice
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sign

/* ------------------------------------------------------------------------------------------
 * Klawiatura 88 klawiszy
 * ---------------------------------------------------------------------------------------- */

private val WhiteKey = Color(0xFFE6EEF0)
private val BlackKey = Color(0xFF1A2226)

/**
 * Klawiatura fortepianu. Kolory: turkusowy = aktualnie grany/rozpoznany, zielony = zmierzony,
 * bursztynowy = do sprawdzenia, czerwony = następny do zmierzenia, obrys = wybrany (zablokowany) klawisz.
 */
@Composable
fun PianoKeyboard(
    modifier: Modifier = Modifier,
    selected: Int? = null,
    active: Int? = null,
    measured: Set<Int> = emptySet(),
    flagged: Set<Int> = emptySet(),
    target: Int? = null,
    onKey: ((Int) -> Unit)? = null
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Color(0xFF53636A), fontSize = 9.sp)
    val currentOnKey by rememberUpdatedState(onKey)

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectTapGestures { pos ->
                val handler = currentOnKey ?: return@detectTapGestures
                val key = PianoGeometry.keyAt(
                    (pos.x / size.width).toDouble(), (pos.y / size.height).toDouble()
                )
                if (key != null) handler(key)
            }
        }
    ) {
        val w = size.width
        val h = size.height
        val kw = w / PianoGeometry.whiteCount

        fun fill(m: Int, black: Boolean): Color = when {
            m == active -> Accent
            m == target -> Bad
            m in flagged -> Warm
            m in measured -> if (black) Good.copy(alpha = 0.85f) else Good
            else -> if (black) BlackKey else WhiteKey
        }

        for ((i, m) in PianoGeometry.whiteKeys.withIndex()) {
            drawRect(fill(m, false), Offset(i * kw + 0.6f, 0f), Size(kw - 1.2f, h))
            if (PianoGeometry.isC(m)) {
                drawText(
                    measurer, "C${PianoGeometry.octaveOf(m)}",
                    topLeft = Offset(i * kw + 2f, h - 14.dp.toPx()), style = labelStyle
                )
            }
        }
        val bw = kw * PianoGeometry.BLACK_WIDTH_FRACTION.toFloat()
        val bh = h * PianoGeometry.BLACK_HEIGHT_FRACTION.toFloat()
        for (m in PianoGeometry.blackKeys) {
            val cx = (PianoGeometry.centerFraction(m) * w).toFloat()
            drawRect(fill(m, true), Offset(cx - bw / 2f, 0f), Size(bw, bh))
        }
        if (selected != null && selected in PianoGeometry.FIRST..PianoGeometry.LAST) {
            val black = PianoGeometry.isBlack(selected)
            val cx = (PianoGeometry.centerFraction(selected) * w).toFloat()
            val width = if (black) bw else kw
            val height = if (black) bh else h
            drawRect(
                Accent, Offset(cx - width / 2f, 0f), Size(width, height),
                style = Stroke(width = 2.5.dp.toPx())
            )
        }
    }
}

/* ------------------------------------------------------------------------------------------
 * Skala centów (nieliniowa: dokładniejsza przy zerze)
 * ---------------------------------------------------------------------------------------- */

internal fun centsColor(c: Double?): Color = when {
    c == null -> TextDim
    abs(c) <= 1.0 -> Good
    abs(c) <= 5.0 -> Warm
    else -> Bad
}

/** Pozycja na skali nieliniowej: -1..1 dla -100..+100 ct. */
internal fun rulerPosition(cents: Double): Double =
    (sign(cents) * ln(1.0 + abs(cents)) / ln(101.0)).coerceIn(-1.0, 1.0)

@Composable
fun CentsRuler(cents: Double?, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val tickStyle = TextStyle(color = TextDim, fontSize = 10.sp)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val pad = 14.dp.toPx()
        val mid = w / 2f
        fun x(c: Double): Float = (mid + rulerPosition(c) * (mid - pad)).toFloat()

        drawRoundRect(Panel, size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        drawRect(Good.copy(alpha = 0.16f), Offset(x(-1.0), 0f), Size(x(1.0) - x(-1.0), h))

        for (v in listOf(0.0, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0)) {
            for (sg in listOf(-1, 1)) {
                if (v == 0.0 && sg == 1) continue
                val px = x(sg * v)
                val major = v == 0.0 || v == 10.0 || v == 100.0
                drawLine(
                    TextDim, Offset(px, h * 0.12f), Offset(px, h * (if (major) 0.5f else 0.38f)),
                    strokeWidth = if (v == 0.0) 2.dp.toPx() else 1.dp.toPx()
                )
                if (v in listOf(0.0, 1.0, 5.0, 10.0, 50.0, 100.0)) {
                    val layout = measurer.measure(v.toInt().toString(), tickStyle)
                    drawText(layout, topLeft = Offset(px - layout.size.width / 2f, h * 0.55f))
                }
            }
        }
        if (cents != null) {
            val px = x(cents)
            drawLine(centsColor(cents), Offset(px, 0f), Offset(px, h), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/* ------------------------------------------------------------------------------------------
 * Stroboskop: paski przesuwają się w prawo, gdy dźwięk jest za wysoki, i w lewo, gdy za niski.
 * Stoją w miejscu, gdy dźwięk jest w stroju.
 * ---------------------------------------------------------------------------------------- */

@Composable
fun StrobeView(cents: Double?, modifier: Modifier = Modifier) {
    var phase by remember { mutableStateOf(0f) }
    val centsNow by rememberUpdatedState(cents)

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = (now - last) / 1_000_000_000f
                    val c = centsNow
                    val speed = if (c == null || abs(c) < 0.25) 0f
                    else (sign(c) * min(abs(c), 40.0)).toFloat() * 0.35f      // pasków na sekundę
                    phase = (phase + speed * dt) % 2f
                }
                last = now
            }
        }
    }

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stripe = 26.dp.toPx()
        val c = cents
        val bright = when {
            c == null -> PanelHigh
            abs(c) <= 1.0 -> Good
            else -> Warm
        }
        drawRoundRect(Panel, size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        clipRect(0f, 0f, w, h) {
            var i = -2
            val shift = ((phase % 2f) + 2f) % 2f * stripe
            while (i * stripe < w + 2 * stripe) {
                val color = if (i % 2 == 0) bright else bright.copy(alpha = 0.18f)
                drawRect(color, Offset(i * stripe + shift, h * 0.12f), Size(stripe, h * 0.76f))
                i++
            }
        }
    }
}

/* ------------------------------------------------------------------------------------------
 * Widmo wokół strojonego alikwotu
 * ---------------------------------------------------------------------------------------- */

/**
 * Widmo wokół strojonego alikwotu. Oś pozioma: centy względem celu (u góry: częstotliwość w Hz).
 * Powiększanie: szczypnięcie dwoma palcami, przesuwanie jednym palcem, podwójne dotknięcie
 * przełącza widok pełny / powiększony x4 wokół celu.
 */
@Composable
fun SpectrumView(slice: SpectrumSlice?, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val dim = TextStyle(color = TextDim, fontSize = 10.sp)
    val hzStyle = TextStyle(color = Accent.copy(alpha = 0.85f), fontSize = 10.sp)
    var zoom by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(0f) }          // środek widoku w ct względem celu
    val fullHalf = 100f

    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTransformGestures { _, panChange, zoomChange, _ ->
                    val newZoom = (zoom * zoomChange).coerceIn(1f, 10f)
                    val visibleHalf = fullHalf / newZoom
                    val centsPerPx = 2f * visibleHalf / size.width.coerceAtLeast(1)
                    val limit = fullHalf - visibleHalf
                    zoom = newZoom
                    pan = (pan - panChange.x * centsPerPx).coerceIn(-limit, limit)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (zoom > 1.01f) { zoom = 1f; pan = 0f } else { zoom = 4f; pan = 0f }
                })
            }
    ) {
        val w = size.width
        val h = size.height
        drawRoundRect(Panel, size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        if (slice == null) {
            val layout = measurer.measure(
                "Zagraj dźwięk – rozpoznam go automatycznie",
                TextStyle(color = TextDim, fontSize = 13.sp)
            )
            drawText(layout, topLeft = Offset((w - layout.size.width) / 2f, (h - layout.size.height) / 2f))
            return@Canvas
        }
        val top = 32.dp.toPx()
        val bottom = 16.dp.toPx()
        val plotH = h - top - bottom
        val n = slice.values.size
        val half = slice.halfRangeCents.toFloat()
        val visibleHalf = fullHalf / zoom
        val left = pan - visibleHalf
        val right = pan + visibleHalf
        fun xOf(c: Float): Float = (c - left) / (right - left) * w

        // podziałka: tak dobrana, by było 3-8 kresek
        val steps = listOf(50f, 20f, 10f, 5f, 2f, 1f, 0.5f, 0.2f)
        val step = steps.firstOrNull { (right - left) / it <= 8f } ?: 0.2f
        var t = floor(left / step) * step
        while (t <= right + 1e-3f) {
            if (t >= left - 1e-3f) {
                val x = xOf(t)
                val zero = abs(t) < step * 0.01f
                drawLine(
                    if (zero) TextMain.copy(alpha = 0.55f) else PanelHigh,
                    Offset(x, top), Offset(x, h - bottom),
                    strokeWidth = if (zero) 1.5.dp.toPx() else 1.dp.toPx(),
                    pathEffect = if (zero) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null
                )
                val ctText = if (step >= 1f) "${t.roundToInt().let { if (it > 0) "+$it" else "$it" }}"
                else fmt(t.toDouble(), 1, true)
                val l1 = measurer.measure(ctText, dim)
                drawText(l1, topLeft = Offset((x - l1.size.width / 2f).coerceIn(0f, w - l1.size.width), h - bottom + 1.dp.toPx()))
                val hz = slice.centerHz * 2.0.pow(t.toDouble() / 1200.0)
                val l2 = measurer.measure(fmt(hz, if (step < 2f) 2 else 1), hzStyle)
                drawText(l2, topLeft = Offset((x - l2.size.width / 2f).coerceIn(0f, w - l2.size.width), 15.dp.toPx()))
            }
            t += step
        }

        // krzywa widma (próbkowana co ~2 px, interpolacja liniowa)
        val line = Path()
        val area = Path()
        val px = 2.dp.toPx()
        var x = 0f
        var first = true
        var lastX = 0f
        while (x <= w) {
            val c = left + x / w * (right - left)
            val pos = ((c + half) / (2f * half) * (n - 1)).coerceIn(0f, (n - 1).toFloat())
            val i0 = pos.toInt().coerceIn(0, n - 2)
            val fr = pos - i0
            val v = slice.values[i0] * (1f - fr) + slice.values[i0 + 1] * fr
            val y = top + plotH * (1f - v)
            if (first) { line.moveTo(x, y); area.moveTo(x, h - bottom); area.lineTo(x, y); first = false }
            else { line.lineTo(x, y); area.lineTo(x, y) }
            lastX = x
            x += px
        }
        area.lineTo(lastX, h - bottom)
        area.close()
        drawPath(area, Accent.copy(alpha = 0.22f), style = Fill)
        drawPath(line, Accent, style = Stroke(width = 2.dp.toPx()))

        // położenie zmierzonego alikwotu względem celu
        val peak = slice.peakCents.toFloat()
        if (peak in left..right) {
            val pxp = xOf(peak)
            drawLine(
                centsColor(slice.peakCents), Offset(pxp, top), Offset(pxp, h - bottom),
                strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round
            )
        }
        val title = measurer.measure(
            "alikwot ${slice.partial} • cel ${"%.2f".format(java.util.Locale("pl", "PL"), slice.centerHz)} Hz" +
                if (zoom > 1.01f) "  • ×${"%.1f".format(java.util.Locale("pl", "PL"), zoom)}" else "",
            dim
        )
        drawText(title, topLeft = Offset(6.dp.toPx(), 2.dp.toPx()))
    }
}

/* ------------------------------------------------------------------------------------------
 * Wykres wyrównany z klawiaturą (oś pozioma = klawisze, tak jak na klawiaturze pod spodem)
 * ---------------------------------------------------------------------------------------- */

data class ChartSeries(
    val points: List<Pair<Int, Double>>,      // (klawisz MIDI, wartość)
    val color: Color,
    val width: Float = 2f,                    // w dp
    val dots: Boolean = false,                // true: tylko punkty
    val dashed: Boolean = false
)

data class ChartBand(val from: Int, val to: Int, val color: Color, val label: String? = null)

@Composable
fun KeyChart(
    series: List<ChartSeries>,
    yMin: Double,
    yMax: Double,
    yTicks: List<Double>,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier,
    markerMidi: Int? = null,
    bands: List<ChartBand> = emptyList()
) {
    val measurer = rememberTextMeasurer()
    val tickStyle = TextStyle(color = TextDim, fontSize = 10.sp)
    val bandStyle = TextStyle(color = TextDim.copy(alpha = 0.9f), fontSize = 10.sp)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val range = (yMax - yMin).takeIf { it > 0.0 } ?: 1.0
        fun xOf(midi: Int): Float = (PianoGeometry.centerFraction(midi) * w).toFloat()
        fun yOf(v: Double): Float = (h - (v - yMin) / range * h).toFloat()

        drawRoundRect(Panel, size = size, cornerRadius = CornerRadius(10.dp.toPx()))

        for (b in bands) {
            val x0 = xOf(b.from)
            val x1 = xOf(b.to)
            drawRect(b.color, Offset(x0, 0f), Size(x1 - x0, h))
            if (b.label != null) {
                val l = measurer.measure(b.label, bandStyle)
                drawText(l, topLeft = Offset(x0 + 4.dp.toPx(), h - l.size.height - 2.dp.toPx()))
            }
        }
        for (t in yTicks) {
            val y = yOf(t)
            if (y < 0f || y > h) continue
            drawLine(
                if (t == 0.0) TextDim.copy(alpha = 0.7f) else PanelHigh, Offset(0f, y), Offset(w, y),
                strokeWidth = if (t == 0.0) 1.5.dp.toPx() else 1.dp.toPx()
            )
            val l = measurer.measure(yLabel(t), tickStyle)
            drawText(l, topLeft = Offset(4.dp.toPx(), y - l.size.height - 1.dp.toPx()))
        }
        clipRect(0f, 0f, w, h) {
            for (s in series) {
                if (s.points.isEmpty()) continue
                if (s.dots) {
                    for ((m, v) in s.points) drawCircle(s.color, 3.5.dp.toPx(), Offset(xOf(m), yOf(v)))
                } else {
                    val path = Path()
                    for ((i, p) in s.points.withIndex()) {
                        val x = xOf(p.first)
                        val y = yOf(p.second)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path, s.color,
                        style = Stroke(
                            width = s.width.dp.toPx(), cap = StrokeCap.Round,
                            pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(14f, 10f)) else null
                        )
                    )
                }
            }
        }
        if (markerMidi != null && markerMidi in PianoGeometry.FIRST..PianoGeometry.LAST) {
            val x = xOf(markerMidi)
            drawLine(Accent, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5.dp.toPx())
        }
    }
}

/* ------------------------------------------------------------------------------------------
 * Ikony menu (rysowane, bez dodatkowych bibliotek)
 * ---------------------------------------------------------------------------------------- */

enum class IconType { TUNER, HARMONIC, CURVE, OCTAVE, RAISE, TONE, TEMPER, CHECK, MORE, ROTATE }

@Composable
fun NavIcon(type: IconType, tint: Color, modifier: Modifier = Modifier.size(26.dp)) {
    Canvas(modifier) {
        val u = size.width / 24f          // jednostka: siatka 24 x 24
        val sw = 2.2f * u
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, p(x1, y1), p(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)

        when (type) {
            IconType.TUNER -> {
                drawArc(tint, 200f, 140f, false, Offset(3 * u, 6 * u), Size(18 * u, 18 * u), style = Stroke(sw, cap = StrokeCap.Round))
                line(12f, 17f, 15.5f, 8f)
                drawCircle(tint, 1.8f * u, p(12f, 17f))
            }
            IconType.HARMONIC -> {
                val heights = listOf(15f, 20f, 9f, 13f, 6f)
                for ((i, hgt) in heights.withIndex()) {
                    val x = 3f + i * 4.5f
                    drawRoundRect(tint, p(x, 21f - hgt), Size(2.6f * u, hgt * u), CornerRadius(1.2f * u))
                }
            }
            IconType.CURVE -> {
                val path = Path().apply { moveTo(3 * u, 19 * u); cubicTo(9 * u, 20 * u, 14 * u, 15 * u, 21 * u, 4 * u) }
                drawPath(path, tint, style = Stroke(sw, cap = StrokeCap.Round))
                drawCircle(tint, 1.8f * u, p(21f, 4f))
            }
            IconType.OCTAVE -> {
                line(4f, 5f, 20f, 5f)
                line(4f, 19f, 20f, 19f)
                line(12f, 8f, 12f, 16f)
                line(12f, 8f, 9f, 11f); line(12f, 8f, 15f, 11f)
                line(12f, 16f, 9f, 13f); line(12f, 16f, 15f, 13f)
            }
            IconType.RAISE -> {
                line(12f, 20f, 12f, 5f)
                line(12f, 5f, 6f, 11f); line(12f, 5f, 18f, 11f)
                line(5f, 22f, 19f, 22f)
            }
            IconType.TONE -> {
                val body = Path().apply {
                    moveTo(3 * u, 9 * u); lineTo(8 * u, 9 * u); lineTo(13 * u, 5 * u)
                    lineTo(13 * u, 19 * u); lineTo(8 * u, 15 * u); lineTo(3 * u, 15 * u); close()
                }
                drawPath(body, tint, style = Fill)
                drawArc(tint, -50f, 100f, false, Offset(9 * u, 7 * u), Size(10 * u, 10 * u), style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(tint, -50f, 100f, false, Offset(7 * u, 4 * u), Size(16 * u, 16 * u), style = Stroke(sw, cap = StrokeCap.Round))
            }
            IconType.TEMPER -> {
                val fork = Path().apply {
                    moveTo(7.5f * u, 3 * u); lineTo(7.5f * u, 11 * u)
                    quadraticBezierTo(7.5f * u, 15.5f * u, 12 * u, 15.5f * u)
                    quadraticBezierTo(16.5f * u, 15.5f * u, 16.5f * u, 11 * u); lineTo(16.5f * u, 3 * u)
                }
                drawPath(fork, tint, style = Stroke(sw, cap = StrokeCap.Round))
                line(12f, 15.5f, 12f, 22f)
            }
            IconType.CHECK -> {
                line(4f, 13f, 10f, 19f); line(10f, 19f, 20f, 6f)
            }
            IconType.ROTATE -> {
                drawArc(tint, 40f, 280f, false, Offset(4 * u, 4 * u), Size(16 * u, 16 * u), style = Stroke(sw, cap = StrokeCap.Round))
                line(18.5f, 3.5f, 18.5f, 8.5f)
                line(18.5f, 8.5f, 13.5f, 8.5f)
            }
            IconType.MORE -> {
                for (y in listOf(5f, 12f, 19f)) drawCircle(tint, 2.1f * u, p(12f, y))
            }
        }
    }
}

/** Przycisk zakładki: ikona z podpisem. Szerokość nadaje wywołujący (np. weight). */
@Composable
fun NavTab(
    type: IconType,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (selected) Accent else TextMain
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = if (compact) 2.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        NavIcon(type, tint, Modifier.size(if (compact) 22.dp else 24.dp))
        Text(
            label, color = if (selected) Accent else TextDim, fontSize = 9.sp,
            maxLines = 1, softWrap = false
        )
    }
}

/** Przełącza ekran między układem poziomym i pionowym (także przy wyłączonym automatycznym obrocie). */
fun rotateScreen(context: android.content.Context) {
    var c = context
    while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
    val activity = c as? android.app.Activity ?: return
    val landscape = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    activity.requestedOrientation = if (landscape) {
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
    } else {
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
    }
}
