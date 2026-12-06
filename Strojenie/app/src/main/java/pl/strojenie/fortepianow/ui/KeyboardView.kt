package pl.strojenie.fortepianow.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.layout.onSizeChanged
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
 * @param fitAll true: na starcie cała klawiatura mieści się w szerokości (tryb poziomy).
 */
@Composable
fun KeyboardView(
    activeMidi: Int,
    locked: Boolean,
    dimmed: Boolean,
    fitAll: Boolean,
    onTapKey: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val dens = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    var viewW by remember { mutableIntStateOf(0) }
    var whiteW by remember(fitAll) { mutableFloatStateOf(0f) }
    var scroll by remember(fitAll) { mutableFloatStateOf(0f) }
    val tap by rememberUpdatedState(onTapKey)
    var inited by remember(fitAll) { mutableIntStateOf(0) }

    val minW = if (viewW > 0) viewW / KeyLayout.WHITE_COUNT.toFloat() else 1f
    val maxW = if (viewW > 0) viewW / 6f else 1f

    fun clampScroll(sc: Float, w: Float): Float {
        val content = w * KeyLayout.WHITE_COUNT
        return sc.coerceIn(0f, max(0f, content - viewW))
    }

    // Początkowa skala: cała klawiatura (poziomo) albo ok. 10 białych klawiszy (pionowo).
    LaunchedEffect(viewW, fitAll) {
        if (viewW > 0 && inited == 0) {
            whiteW = if (fitAll) minW else (viewW / 10f).coerceIn(minW, maxW)
            scroll = clampScroll(whiteW * KeyLayout.whiteIndex(60) - viewW / 2f, whiteW)
            inited = 1
        }
    }

    // Klawisz rozpoznany poza widocznym fragmentem: płynne przesunięcie, by był na środku.
    LaunchedEffect(activeMidi, inited) {
        if (activeMidi in KeyLayout.FIRST..KeyLayout.LAST && viewW > 0 && inited == 1 && whiteW > 0f) {
            val x = whiteW * KeyLayout.whiteIndex(activeMidi)
            val margin = whiteW * 1.5f
            if (x < scroll + margin || x + whiteW > scroll + viewW - margin) {
                val to = clampScroll(x + whiteW / 2f - viewW / 2f, whiteW)
                animate(scroll, to, animationSpec = androidx.compose.animation.core.tween(280)) { v, _ -> scroll = v }
            }
        }
    }

    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { viewW = it.width }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    if (whiteW > 0f && viewW > 0) {
                        val nw = (whiteW * zoom).coerceIn(minW, maxW)
                        val k = nw / whiteW
                        val ns = (scroll + centroid.x) * k - centroid.x - pan.x
                        whiteW = nw
                        scroll = clampScroll(ns, nw)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { p ->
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
        val w = whiteW
        if (w <= 0f) return@Canvas
        val H = size.height
        val onePx = 1f
        val gap = max(1f, (dens * 0.75f).roundToInt().toFloat())
        drawRect(pal.keyGap)

        val whiteTop = if (pal.dark) Color(0xFFEDEDEF) else Color(0xFFFFFFFF)
        val whiteBot = if (pal.dark) Color(0xFFC9CACE) else Color(0xFFDADBDF)
        val accTop = pal.accent
        val accBot = pal.accent.copy(alpha = 1f).let { Color(it.red * 0.72f, it.green * 0.72f, it.blue * 0.72f, 1f) }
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
            val top = if (active) accTop.copy(alpha = activeAlpha) else whiteTop
            val bot = if (active) accBot.copy(alpha = activeAlpha) else whiteBot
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
            val top = if (active) accBot.copy(alpha = activeAlpha) else Color(0xFF2A2B2E)
            val bot = if (active) accTop.copy(alpha = activeAlpha) else Color(0xFF0C0C0D)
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
