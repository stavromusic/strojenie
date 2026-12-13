package pl.strojenie.fortepianow.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Stała szerokość białego klawisza w układzie pionowym (dp). */
private const val FIXED_KEY_DP = 30f

/** Układ poziomy: domyślnie widać tyle białych klawiszy (ok. pięć i pół oktawy), reszta po przesunięciu lub oddaleniu. */
private const val LANDSCAPE_VISIBLE_KEYS = 36f

/** Układ klawiatury 88 klawiszy (A0 = MIDI 21 … C8 = MIDI 108). */
object KeyLayout {
    const val FIRST = 21
    const val LAST = 108
    const val WHITE_COUNT = 52
    private val BLACK = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)

    fun isBlack(midi: Int) = BLACK[midi % 12]

    /** Numer białego klawisza (0..51) dla białego midi; dla czarnego - białego po lewej stronie. */
    fun whiteIndex(midi: Int): Int {
        var n = -1
        for (m in FIRST..midi) if (!isBlack(m)) n++
        return n
    }

    /** Przesunięcie środka czarnego klawisza względem granicy białych (w szerokościach białego). */
    fun blackShift(midi: Int): Float = when (midi % 12) {
        1 -> -0.07f      // C#
        3 -> 0.07f       // D#
        6 -> -0.09f      // F#
        8 -> 0f          // G#
        10 -> 0.09f      // A#
        else -> 0f
    }
}

/**
 * Klawiatura rysowana w pikselach: granice klawiszy zaokrąglone do pełnych pikseli, więc krawędzie są
 * ostre przy każdej skali. Przeciągnięcie przesuwa, szczypanie skaluje; dotknięcie klawisza go blokuje.
 *
 * @param fitAll true (układ poziomy): na starcie widać ok. 36 białych klawiszy, szczypanie skaluje, przeciągnięcie przesuwa.
 *        false (układ pionowy): klawisze mają stałą szerokość [FIXED_KEY_DP], klawiaturę można tylko
 *        przesuwać palcem w lewo i w prawo (z rozpędem) i sama podąża za granym dźwiękiem.
 */
@Composable
fun KeyboardView(
    activeMidi: Int,
    locked: Boolean,
    dimmed: Boolean,
    fitAll: Boolean,
    measureMidi: Int = 0,           // klawisz mierzony do krzywej B: miga na czerwono
    measureDone: Boolean = false,   // true: pomiar zapisany, klawisz świeci na zielono
    visibleKeys: Float = LANDSCAPE_VISIBLE_KEYS,   // ile białych klawiszy widać na starcie (tryb szczypania)
    onTapKey: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val dens = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    // Stan niezależny od rozmiaru widoku: ile białych klawiszy widać i które jest pierwsze od lewej
    // (w jednostkach białych klawiszy). Szerokość klawisza i przesunięcie liczone są przy rysowaniu.
    var vis by remember(fitAll) { mutableFloatStateOf(if (fitAll) visibleKeys else 10f) }
    var left by remember(fitAll) {
        mutableFloatStateOf(
            if (fitAll) (KeyLayout.whiteIndex(60) - visibleKeys / 2f).coerceIn(0f, KeyLayout.WHITE_COUNT - visibleKeys) else (KeyLayout.whiteIndex(60) - 5f).coerceIn(0f, KeyLayout.WHITE_COUNT - 10f)
        )
    }
    val tap by rememberUpdatedState(onTapKey)
    val fixed = !fitAll
    val fixedW = FIXED_KEY_DP * dens
    var widthPx by remember { mutableIntStateOf(0) }
    var placed by remember(fitAll) { mutableStateOf(false) }
    /** Ile białych klawiszy mieści się w widoku (przy stałej szerokości klawisza wynika z szerokości widoku). */
    fun visNow(): Float = if (fixed) (widthPx / fixedW).coerceAtLeast(1f) else vis
    val scrollState = rememberScrollableState { d ->
        val newLeft = (left - d / fixedW).coerceIn(0f, max(0f, KeyLayout.WHITE_COUNT - visNow()))
        val used = (left - newLeft) * fixedW
        left = newLeft
        used
    }
    val blink by rememberInfiniteTransition(label = "pomiar").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "miganie"
    )

    // Klawisz rozpoznany poza widocznym fragmentem: płynne przesunięcie, by był na środku.
    LaunchedEffect(activeMidi, widthPx, fixed) {
        if (widthPx <= 0) return@LaunchedEffect
        val v = visNow()
        val key = if (activeMidi in KeyLayout.FIRST..KeyLayout.LAST) activeMidi else if (!placed) 60 else return@LaunchedEffect
        val k = KeyLayout.whiteIndex(key).toFloat()
        val to = (k + 0.5f - v / 2f).coerceIn(0f, max(0f, KeyLayout.WHITE_COUNT - v))
        if (!placed) {
            // Pierwsze ustawienie: od razu na grany klawisz (albo na środkowe C), bez animacji.
            left = to; placed = true
        } else if (k < left + 1.5f || k + 1f > left + v - 1.5f) {
            animate(left, to, animationSpec = androidx.compose.animation.core.tween(280)) { x, _ -> left = x }
        }
    }

    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { widthPx = it.width }
            .then(if (fixed) Modifier.scrollable(scrollState, Orientation.Horizontal) else Modifier)
            .pointerInput(fixed) {
                if (fixed) return@pointerInput
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val wd = size.width.toFloat()
                    if (wd > 0f) {
                        val oldW = wd / vis
                        val nv = (vis / zoom).coerceIn(6f, KeyLayout.WHITE_COUNT.toFloat())
                        val newW = wd / nv
                        val keyAtFinger = left + centroid.x / oldW
                        vis = nv
                        left = (keyAtFinger - centroid.x / newW - pan.x / newW)
                            .coerceIn(0f, max(0f, KeyLayout.WHITE_COUNT - nv))
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val whiteW = if (fixed) fixedW else size.width / vis
                    val scroll = left * whiteW
                    if (whiteW <= 0f) return@detectTapGestures
                    val h = size.height.toFloat()
                    val x = p.x + scroll
                    val bh = h * 0.62f
                    var hit = -1
                    if (p.y <= bh) {
                        val bw = whiteW * 0.6f
                        for (m in KeyLayout.FIRST..KeyLayout.LAST) {
                            if (!KeyLayout.isBlack(m)) continue
                            val c = whiteW * (KeyLayout.whiteIndex(m) + 1) + KeyLayout.blackShift(m) * whiteW
                            if (x >= c - bw / 2f && x <= c + bw / 2f) { hit = m; break }
                        }
                    }
                    if (hit < 0) {
                        val idx = floor(x / whiteW).toInt()
                        var n = -1
                        for (m in KeyLayout.FIRST..KeyLayout.LAST) {
                            if (!KeyLayout.isBlack(m)) { n++; if (n == idx) { hit = m; break } }
                        }
                    }
                    if (hit >= 0) tap(hit)
                }
            }
    ) {
        if (size.width <= 0f) return@Canvas
        val w = if (fixed) fixedW else size.width / vis
        val scroll = left * w
        val H = size.height
        val onePx = 1f
        val gap = max(1f, (dens * 0.75f).roundToInt().toFloat())
        drawRect(pal.keyGap)

        val whiteTop = if (pal.dark) Color(0xFFD9DAD8) else Color(0xFFFFFFFF)
        val whiteBot = if (pal.dark) Color(0xFFB4B6B5) else Color(0xFFDADBDF)
        val accTop = pal.accent
        val accBot = pal.accent.copy(alpha = 1f).let { Color(it.red * 0.72f, it.green * 0.72f, it.blue * 0.72f, 1f) }
        // Pomiar do krzywej B: czerwony (miga) w trakcie, zielony po zapisie.
        val redTop = pal.red; val redBot = Color(pal.red.red * 0.72f, pal.red.green * 0.72f, pal.red.blue * 0.72f, 1f)
        val doneTop = if (pal.dark) Color(0xFF4FA36B) else Color(0xFF3FAE5E)
        val doneBot = Color(doneTop.red * 0.72f, doneTop.green * 0.72f, doneTop.blue * 0.72f, 1f)
        val r = max(2f, w * 0.08f).coerceAtMost(6f * dens)
        val activeAlpha = if (dimmed) 0.55f else 1f
        val labelSize = if (w >= 22f * dens) 15.sp else if (w >= 13f * dens) 12.sp else 0.sp

        // Białe klawisze.
        val first = max(0, floor(scroll / w).toInt())
        val last = min(KeyLayout.WHITE_COUNT - 1, floor((scroll + size.width) / w).toInt())
        var n = -1
        for (m in KeyLayout.FIRST..KeyLayout.LAST) {
            if (KeyLayout.isBlack(m)) continue
            n++
            if (n < first) continue
            if (n > last) break
            val x0 = (n * w - scroll).roundToInt().toFloat()
            val x1 = ((n + 1) * w - scroll).roundToInt().toFloat()
            val active = m == activeMidi
            var top = if (active) accTop.copy(alpha = activeAlpha) else whiteTop
            var bot = if (active) accBot.copy(alpha = activeAlpha) else whiteBot
            if (m == measureMidi && measureMidi != 0) {
                if (measureDone) { top = doneTop; bot = doneBot }
                else { top = lerp(top, redTop, blink); bot = lerp(bot, redBot, blink) }
            }
            drawRoundRect(
                Brush.verticalGradient(listOf(top, bot), startY = 0f, endY = H),
                topLeft = Offset(x0 + gap / 2f, -r), size = Size(x1 - x0 - gap, H + r - onePx),
                cornerRadius = CornerRadius(r, r)
            )
            if (m % 12 == 0 && labelSize.value > 0f) {
                val txt = (m / 12 - 1).toString()
                val st = TextStyle(
                    fontSize = labelSize, fontWeight = FontWeight.Medium,
                    color = if (active) Color.White else Color(0xFF7C8084)
                )
                val tl = measurer.measure(txt, st, maxLines = 1, softWrap = false)
                drawText(tl, topLeft = Offset(
                    ((x0 + x1) / 2f - tl.size.width / 2f).roundToInt().toFloat(),
                    H - tl.size.height - 6f * dens
                ))
            }
        }

        // Czarne klawisze.
        val bh = H * 0.62f
        val bw = w * 0.6f
        n = -1
        for (m in KeyLayout.FIRST..KeyLayout.LAST) {
            if (!KeyLayout.isBlack(m)) { n++; continue }
            val c = (n + 1) * w + KeyLayout.blackShift(m) * w - scroll
            if (c + bw < 0f || c - bw > size.width) continue
            val x0 = (c - bw / 2f).roundToInt().toFloat()
            val x1 = (c + bw / 2f).roundToInt().toFloat()
            val active = m == activeMidi
            var top = if (active) accBot.copy(alpha = activeAlpha) else Color(0xFF2A2B2E)
            var bot = if (active) accTop.copy(alpha = activeAlpha) else Color(0xFF0C0C0D)
            if (m == measureMidi && measureMidi != 0) {
                if (measureDone) { top = doneBot; bot = doneTop }
                else { top = lerp(top, redBot, blink); bot = lerp(bot, redTop, blink) }
            }
            val br = max(1.5f, bw * 0.12f)
            drawRoundRect(
                Brush.verticalGradient(listOf(top, bot), startY = 0f, endY = bh),
                topLeft = Offset(x0, -br), size = Size(x1 - x0, bh + br),
                cornerRadius = CornerRadius(br, br)
            )
            // Jasna krawędź dolna (połysk), 1-2 px.
            drawRoundRect(
                if (active) Color.White.copy(alpha = 0.35f) else Color(0xFF55565B),
                topLeft = Offset(x0 + bw * 0.14f, bh - max(2f, bh * 0.06f)),
                size = Size(x1 - x0 - bw * 0.28f, max(2f, bh * 0.045f)),
                cornerRadius = CornerRadius(1f, 1f)
            )
        }

        // Ramka zablokowanego klawisza.
        if (locked && activeMidi in KeyLayout.FIRST..KeyLayout.LAST) {
            val k = KeyLayout.whiteIndex(activeMidi)
            val black = KeyLayout.isBlack(activeMidi)
            val lw = max(2f, 2f * dens / 1.5f)
            if (black) {
                val c = (k + 1) * w + KeyLayout.blackShift(activeMidi) * w - scroll
                val x0 = (c - bw / 2f).roundToInt().toFloat()
                val x1 = (c + bw / 2f).roundToInt().toFloat()
                drawRoundRect(pal.needle, Offset(x0, -lw), Size(x1 - x0, bh + lw),
                    CornerRadius(3f), style = androidx.compose.ui.graphics.drawscope.Stroke(lw))
            } else {
                val x0 = (k * w - scroll).roundToInt().toFloat()
                val x1 = ((k + 1) * w - scroll).roundToInt().toFloat()
                drawRoundRect(pal.needle, Offset(x0 + lw / 2f, -lw), Size(x1 - x0 - lw, H + lw - lw / 2f),
                    CornerRadius(r), style = androidx.compose.ui.graphics.drawscope.Stroke(lw))
            }
        }

        // Pasek przewijania (tylko gdy klawiatura jest szersza niż ekran).
        val content = w * KeyLayout.WHITE_COUNT
        if (content > size.width + 1f) {
            val th = 4f * dens
            val trackW = size.width
            val barW = max(24f * dens, trackW * trackW / content)
            val barX = (scroll / (content - size.width)) * (trackW - barW)
            drawRoundRect(
                Color(0xAA6C7276), Offset(barX.roundToInt().toFloat(), H - th - 3f * dens),
                Size(barW.roundToInt().toFloat(), th), CornerRadius(th / 2f)
            )
        }
    }
}
