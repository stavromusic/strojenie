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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Stała szerokość białego klawisza w układzie pionowym (dp). */
private const val FIXED_KEY_DP = 28f

/** Układ poziomy: domyślnie widać tyle białych klawiszy (ok. pięć i pół oktawy), reszta po przesunięciu lub oddaleniu. */
internal const val LANDSCAPE_VISIBLE_KEYS = 36f

/** Wysokość klawiatury w układzie pionowym (klawisz 28 dp x 128 dp, proporcje jak we wzorcu) i poziomym. */
val KEYBOARD_HEIGHT_PORTRAIT = 128.dp
val KEYBOARD_HEIGHT_LANDSCAPE = 96.dp

/** Położenie klawiatury na ekranie (dla widoku harmonicznych): pierwszy widoczny biały klawisz i jego szerokość w px. */
class KeyGeom {
    var left by mutableFloatStateOf(0f)
    var whiteW by mutableFloatStateOf(1f)
}

/** Układ klawiatury 88 klawiszy (A0 = MIDI 21 … C8 = MIDI 108). */
object KeyLayout {
    /** Środek klawisza w jednostkach szerokości białego klawisza. */
    fun center(midi: Int): Float =
        if (!isBlack(midi)) whiteIndex(midi) + 0.5f else whiteIndex(midi) + 1f + blackShift(midi)

    /**
     * Środek widocznej górnej części klawisza (między czarnymi klawiszami) w jednostkach białego klawisza.
     * Dla czarnego klawisza: jego środek. Czarny klawisz ma szerokość 0,6 białego.
     */
    fun topCenter(midi: Int): Float {
        if (isBlack(midi)) return center(midi)
        val n = whiteIndex(midi).toFloat()
        var l = n
        var r = n + 1f
        if (midi - 1 >= FIRST && isBlack(midi - 1)) l = center(midi - 1) + 0.3f
        if (midi + 1 <= LAST && isBlack(midi + 1)) r = center(midi + 1) - 0.3f
        return (l + r) / 2f
    }

    /** Położenie ciągłej wysokości dźwięku [midiF] (np. 72,3) w jednostkach białego klawisza; null poza klawiaturą. */
    fun xOf(midiF: Double): Float? {
        if (midiF < FIRST - 0.5 || midiF > LAST + 0.5) return null
        val m0 = floor(midiF).toInt().coerceIn(FIRST, LAST - 1)
        val fr = (midiF - m0).toFloat()
        return center(m0) + (center(m0 + 1) - center(m0)) * fr
    }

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
    geom: KeyGeom? = null,
    scrollToLeft: Float? = null,    // widok harmonicznych (pion): pierwszy widoczny biały klawisz; null = klawiatura podąża za dźwiękiem
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val dens = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    // Stan niezależny od rozmiaru widoku: ile białych klawiszy widać i które jest pierwsze od lewej
    // (w jednostkach białych klawiszy). Szerokość klawisza i przesunięcie liczone są przy rysowaniu.
    var vis by remember(fitAll, visibleKeys) { mutableFloatStateOf(if (fitAll) visibleKeys else 10f) }
    var left by remember(fitAll, visibleKeys) {
        mutableFloatStateOf(
            if (fitAll) (KeyLayout.whiteIndex(60) - visibleKeys / 2f).coerceIn(0f, KeyLayout.WHITE_COUNT - visibleKeys) else (KeyLayout.whiteIndex(60) - 5f).coerceIn(0f, KeyLayout.WHITE_COUNT - 10f)
        )
    }
    val tap by rememberUpdatedState(onTapKey)
    val fixed = !fitAll
    val fixedW = FIXED_KEY_DP * dens
    var widthPx by remember { mutableIntStateOf(0) }
    var placed by remember(fitAll, visibleKeys) { mutableStateOf(false) }
    /** Ile białych klawiszy mieści się w widoku (przy stałej szerokości klawisza wynika z szerokości widoku). */
    fun visNow(): Float = if (fixed) (widthPx / fixedW).coerceAtLeast(1f) else vis
    val scrollState = rememberScrollableState { d ->
        val newLeft = (left - d / fixedW).coerceIn(0f, max(0f, KeyLayout.WHITE_COUNT - visNow()))
        val used = (left - newLeft) * fixedW
        left = newLeft
        used
    }
    if (geom != null) {
        // Położenie klawiatury dla widoku harmonicznych: aktualizowane przy każdym przesunięciu i skalowaniu.
        LaunchedEffect(geom, fixed) {
            snapshotFlow { Pair(left, if (fixed) fixedW else if (widthPx > 0) widthPx / vis else 1f) }
                .collect { (l, ww) -> geom.left = l; geom.whiteW = ww }
        }
    }
    val blink by rememberInfiniteTransition(label = "pomiar").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "miganie"
    )

    // Klawisz rozpoznany poza widocznym fragmentem: płynne przesunięcie, by był na środku.
    LaunchedEffect(scrollToLeft, widthPx) {
        if (scrollToLeft == null || widthPx <= 0 || !fixed) return@LaunchedEffect
        val to = scrollToLeft.coerceIn(0f, max(0f, KeyLayout.WHITE_COUNT - visNow()))
        placed = true
        animate(left, to, animationSpec = androidx.compose.animation.core.tween(280)) { x, _ -> left = x }
    }

    LaunchedEffect(activeMidi, widthPx, fixed, scrollToLeft) {
        if (widthPx <= 0 || (scrollToLeft != null && fixed)) return@LaunchedEffect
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
        drawRect(Color(0xFF151516))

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
        val labelSize = if (w >= 22f * dens) 16.sp else if (w >= 13f * dens) 12.sp else 0.sp

        // ----- Wygląd jak we wzorcu: płaskie białe klawisze rozdzielone ciemnymi liniami, czarne z obrysem i "stopką". -----
        val sep = max(1.5f, w * 0.022f)                       // ciemna linia między białymi klawiszami
        val wr = min(w * 0.07f, 5f * dens)                    // zaokrąglone dolne rogi białych klawiszy
        val first = max(0, floor(scroll / w).toInt())
        val last = min(KeyLayout.WHITE_COUNT - 1, floor((scroll + size.width) / w).toInt())
        val bottom = H - max(1f, dens)
        val numPx = (w * 0.5f).coerceIn(10f * dens, 26f * dens)
        val numSize = if (w >= 11f * dens) (numPx / density).sp else 0.sp
        var n = -1
        for (m in KeyLayout.FIRST..KeyLayout.LAST) {
            if (KeyLayout.isBlack(m)) continue
            n++
            if (n < first) continue
            if (n > last) break
            val x0 = (n * w - scroll).roundToInt().toFloat()
            val x1 = ((n + 1) * w - scroll).roundToInt().toFloat()
            val active = m == activeMidi
            var face = if (active) accTop.copy(alpha = activeAlpha) else whiteTop
            if (m == measureMidi && measureMidi != 0) {
                face = if (measureDone) doneTop else lerp(face, redTop, blink)
            }
            val kx = x0 + sep / 2f
            val kw = x1 - x0 - sep
            drawRoundRect(face, Offset(kx, -wr), Size(kw, bottom + wr), CornerRadius(wr, wr))
            if (m % 12 == 0 && numSize.value > 0f) {
                val st = TextStyle(
                    fontSize = numSize, fontWeight = FontWeight.Medium,
                    color = if (active || (m == measureMidi && measureMidi != 0)) Color.White else Color(0xFFA9ABAD)
                )
                val tl = measurer.measure((m / 12 - 1).toString(), st, maxLines = 1, softWrap = false)
                drawText(tl, topLeft = Offset(
                    ((x0 + x1) / 2f - tl.size.width / 2f).roundToInt().toFloat(),
                    (H * 0.80f - tl.size.height / 2f).roundToInt().toFloat()
                ))
            }
        }

        // Czarne klawisze: ciemny obrys, ciemnoszara powierzchnia i węższa "stopka" u dołu.
        val bh = (H * 0.60f).roundToInt().toFloat()
        val bw = w * 0.6f
        n = -1
        for (m in KeyLayout.FIRST..KeyLayout.LAST) {
            if (!KeyLayout.isBlack(m)) { n++; continue }
            val c = (n + 1) * w + KeyLayout.blackShift(m) * w - scroll
            if (c + bw < 0f || c - bw > size.width) continue
            val x0 = (c - bw / 2f).roundToInt().toFloat()
            val x1 = (c + bw / 2f).roundToInt().toFloat()
            val kw = x1 - x0
            val active = m == activeMidi
            var fTop = if (active) accTop.copy(alpha = activeAlpha) else Color(0xFF3F3F42)
            var fBot = if (active) accBot.copy(alpha = activeAlpha) else Color(0xFF2E2E31)
            if (m == measureMidi && measureMidi != 0) {
                if (measureDone) { fTop = doneTop; fBot = doneBot }
                else { fTop = lerp(fTop, redTop, blink); fBot = lerp(fBot, redBot, blink) }
            }
            val colored = active || (m == measureMidi && measureMidi != 0)
            val br = max(2f, kw * 0.14f)                         // zaokrąglenie dolnych rogów
            val ins = max(1.5f, kw * 0.11f)                      // grubość obrysu
            // Obrys.
            drawRoundRect(Color(0xFF121213), Offset(x0, -br), Size(kw, bh + br), CornerRadius(br, br))
            // Górna powierzchnia.
            val faceBottom = bh * 0.80f
            drawRect(
                Brush.verticalGradient(listOf(fTop, fBot), startY = 0f, endY = faceBottom),
                Offset(x0 + ins, 0f), Size(kw - 2f * ins, faceBottom)
            )
            // Stopka: trapez, ciemniejszy, z jasną cienką obwódką.
            val fi = ins * 1.35f
            val footTop = faceBottom + max(1f, dens * 0.6f)
            val footBot = bh - ins
            val foot = Path().apply {
                moveTo(x0 + fi, footTop); lineTo(x1 - fi, footTop)
                lineTo(x1 - ins, footBot); lineTo(x0 + ins, footBot); close()
            }
            val footCol = if (colored) Color(fBot.red * 0.7f, fBot.green * 0.7f, fBot.blue * 0.7f, fBot.alpha) else Color(0xFF232326)
            drawPath(foot, footCol)
            drawPath(foot, if (colored) Color.White.copy(alpha = 0.3f) else Color(0xFF55565A), style = androidx.compose.ui.graphics.drawscope.Stroke(max(1f, dens * 0.6f)))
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
    }
}
