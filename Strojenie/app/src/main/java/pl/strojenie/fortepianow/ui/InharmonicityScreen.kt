package pl.strojenie.fortepianow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import pl.strojenie.fortepianow.engine.BCurve
import pl.strojenie.fortepianow.engine.BOutlierDetector
import pl.strojenie.fortepianow.engine.OctaveRuleSettings
import pl.strojenie.fortepianow.engine.PartialOffsets
import pl.strojenie.fortepianow.engine.TuningCurve

private val PL = Locale("pl", "PL")
private const val FIRST_KEY = 21
private const val LAST_KEY = 108

/** Zapis B jako mantysa·10^wykładnik z indeksem górnym, np. 2,31·10⁻⁴. */
fun formatB(b: Double): String {
    if (b <= 0.0) return "–"
    val e = floor(log10(b)).toInt()
    val mant = b / 10.0.pow(e)
    val sup = e.toString().map {
        when (it) {
            '-' -> '⁻'; '0' -> '⁰'; '1' -> '¹'; '2' -> '²'; '3' -> '³'; '4' -> '⁴'
            '5' -> '⁵'; '6' -> '⁶'; '7' -> '⁷'; '8' -> '⁸'; '9' -> '⁹'; else -> it
        }
    }.joinToString("")
    return String.format(PL, "%.2f·10%s", mant, sup)
}

/**
 * Zakładka nieharmoniczności: wykres B(klawisz) ze zmierzonymi punktami i dopasowaną krzywą,
 * odchylenia alikwotów wybranej nuty oraz rozciągnięcie oktaw wynikające z B. Pomiary zapisują się
 * same, gdy na głównym ekranie zagrasz nutę (stabilny odczyt z co najmniej 4 alikwotów).
 */
@Composable
fun InharmonicityScreen(st: TunerState, vm: TunerViewModel, onBack: () -> Unit) {
    val pal = LocalPalette.current
    BackHandler(onBack = onBack)

    var sel by remember { mutableStateOf(if (st.midi != 0) st.midi else 69) }
    LaunchedEffect(st.midi) { if (st.midi != 0) sel = st.midi }

    val measured = st.measuredB
    val curve = remember(measured) { BCurve.fit(measured) }
    val outliers = remember(measured) { BOutlierDetector.find(measured).map { it.midi }.toSet() }
    // Krzywa strojenia buduje się na bieżąco z każdego zapisanego pomiaru B.
    val tuning = remember(measured, st.a4, st.octaveRule, st.octaveAuto) { TuningCurve.build(st.a4, measured, st.octaveRule, st.octaveAuto) }
    val isMeasured = measured.containsKey(sel)
    val bSel = measured[sel] ?: curve.b(sel)
    val bUp = if (sel + 12 <= LAST_KEY) (measured[sel + 12] ?: curve.b(sel + 12)) else null
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var details by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(pal.bg)) {
        // ----- Pasek górny: powrót, nuta, B, usunięcie pomiaru -----
        Box(
            Modifier.fillMaxWidth().background(pal.bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(IconType.BACK, active = false, onClick = onBack)
                Text(noteLabel(sel), color = if (isMeasured) pal.accent else pal.dim, fontSize = 30.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                Text(
                    (if (isMeasured) "B = " else "B ≈ ") + formatB(bSel),
                    color = if (isMeasured) pal.text else pal.dim, fontSize = 20.sp,
                    modifier = Modifier.padding(start = 14.dp).weight(1f)
                )
                // "Pomiar": dopóki nie zostanie włączony, krzywa nie jest mierzona.
                Box(
                    Modifier.height(36.dp)
                        .background(if (st.measuring) pal.red else pal.pill, RoundedCornerShape(18.dp))
                        .clickable { vm.toggleMeasuring() }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Pomiar", color = if (st.measuring) Color.White else pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
                Box(Modifier.width(8.dp))
                // "Zastosuj": dopiero teraz silnik korzysta ze zmierzonych B i dopasowanej krzywej.
                val dirty = st.measuredB != st.appliedB || st.octaveAuto != st.appliedAuto ||
                    (!st.octaveAuto && st.octaveRule != st.appliedRule)
                Box(
                    Modifier.height(36.dp)
                        .background(if (dirty) pal.accent else pal.pill, RoundedCornerShape(18.dp))
                        .clickable(enabled = dirty) { vm.applyB() }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Zastosuj", color = if (dirty) pal.bar else pal.dim, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
                IconButton(IconType.TRASH, active = false) { if (isMeasured) vm.removeB(sel) }
            }
        }

        // ----- Wykresy: wspólne okno poziome (klawisze), osobne okna pionowe; powiększanie i przesuwanie palcami -----
        val measurer = rememberTextMeasurer()
        val fullLo = FIRST_KEY - 1f; val fullHi = LAST_KEY + 1f
        var xLo by remember { mutableStateOf(fullLo) }
        var xHi by remember { mutableStateOf(fullHi) }

        // Okna pionowe dopasowują się same do danych, dopóki użytkownik ich nie zmieni.
        val autoB = remember(measured, curve) {
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (m in FIRST_KEY..LAST_KEY) { val v = log10(curve.b(m).coerceAtLeast(1e-9)); lo = minOf(lo, v); hi = maxOf(hi, v) }
            for ((m, b) in measured) if (m in FIRST_KEY..LAST_KEY && b > 0) { val v = log10(b); lo = minOf(lo, v); hi = maxOf(hi, v) }
            val pad = maxOf(0.12, (hi - lo) * 0.08)
            (lo - pad) to (hi + pad)
        }
        val autoS = remember(tuning) {
            var lo = 0.0; var hi = 0.0
            for (m in FIRST_KEY..LAST_KEY) { val v = tuning.stretchCents(m); lo = minOf(lo, v); hi = maxOf(hi, v) }
            val pad = maxOf(3.0, (hi - lo) * 0.08)
            (lo - pad) to (hi + pad)
        }
        var winB by remember { mutableStateOf<Pair<Double, Double>?>(null) }
        var winS by remember { mutableStateOf<Pair<Double, Double>?>(null) }
        val bLo = (winB ?: autoB).first; val bHi = (winB ?: autoB).second
        val sLo = (winS ?: autoS).first; val sHi = (winS ?: autoS).second

        // Wspólna obsługa gestów: dotknięcie wybiera klawisz, podwójne dotknięcie przywraca widok,
        // dwa palce powiększają i przesuwają (poziomo wspólnie dla obu wykresów, pionowo osobno).
        fun Modifier.chartGestures(isB: Boolean): Modifier = this
            .pointerInput(isB, autoB, autoS) {
                detectTapGestures(
                    onDoubleTap = { xLo = fullLo; xHi = fullHi; winB = null; winS = null },
                    onTap = { p ->
                        val padL = 48.dp.toPx(); val padR = 16.dp.toPx()
                        val plotW = size.width - padL - padR
                        val m = (xLo + (p.x - padL) / plotW * (xHi - xLo)).roundToInt()
                        sel = m.coerceIn(FIRST_KEY, LAST_KEY)
                    }
                )
            }
            .pointerInput(isB, autoB, autoS) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val padL = 48.dp.toPx(); val padR = 16.dp.toPx(); val padT = 10.dp.toPx(); val padB = 24.dp.toPx()
                    val plotW = size.width - padL - padR
                    val plotH = size.height - padT - padB
                    // poziomo
                    val w = xHi - xLo
                    val fx = ((centroid.x - padL) / plotW).coerceIn(0f, 1f)
                    val vx = xLo + fx * w
                    val nw = (w / zoom).coerceIn(6f, fullHi - fullLo)
                    var nLo = vx - fx * nw - pan.x / plotW * nw
                    nLo = nLo.coerceIn(fullLo, fullHi - nw)
                    xLo = nLo; xHi = nLo + nw
                    // pionowo
                    val cur = if (isB) (winB ?: autoB) else (winS ?: autoS)
                    val auto = if (isB) autoB else autoS
                    val r = cur.second - cur.first
                    val fy = ((centroid.y - padT) / plotH).coerceIn(0f, 1f).toDouble()
                    val vy = cur.second - fy * r
                    val minR = if (isB) 0.15 else 3.0
                    val maxR = (auto.second - auto.first) * 3.0
                    val nr = (r / zoom).coerceIn(minR, maxR)
                    val nHi = vy + fy * nr + pan.y / plotH * nr
                    val nWin = (nHi - nr) to nHi
                    if (isB) winB = nWin else winS = nWin
                }
            }

        val dpB = 48f
        // W układzie poziomym szczegóły (krzywa strojenia, zgrywanie oktaw, odchylenia) są schowane pod przyciskiem.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(Modifier.fillMaxSize().chartGestures(true)) {
                drawRect(pal.panel)
                val padL = dpB.dp.toPx(); val padR = 16.dp.toPx(); val padT = 10.dp.toPx(); val padB = 24.dp.toPx()
                val plotW = size.width - padL - padR
                val plotH = size.height - padT - padB
                val xSpan = xHi - xLo
                fun xOf(m: Int) = padL + (m - xLo) / xSpan * plotW
                fun yOf(b: Double) = padT + ((bHi - log10(b.coerceIn(1e-9, 1.0))) / (bHi - bLo)).toFloat()
                    .coerceIn(-3f, 4f) * plotH
                val small = TextStyle(fontSize = 12.sp, color = pal.dim)

                // Siatka pozioma: 1, 2, 5 razy 10^e (przy małym zakresie gęściej).
                val wide = (bHi - bLo) > 2.2
                for (e in floor(bLo).toInt() - 1..floor(bHi).toInt() + 1) {
                    for (mant in intArrayOf(1, 2, 5)) {
                        if (wide && mant != 1) continue
                        val v = mant * 10.0.pow(e)
                        val lv = log10(v)
                        if (lv < bLo || lv > bHi) continue
                        val y = yOf(v)
                        drawLine(pal.line, Offset(padL, y), Offset(padL + plotW, y), 1f)
                        val sup = e.toString().map {
                            when (it) { '-' -> '⁻'; '0' -> '⁰'; '1' -> '¹'; '2' -> '²'; '3' -> '³'; '4' -> '⁴'; else -> it }
                        }.joinToString("")
                        val r = measurer.measure((if (mant == 1) "" else "$mant·") + "10" + sup, small)
                        drawText(r, topLeft = Offset(padL - r.size.width - 4.dp.toPx(), y - r.size.height / 2f))
                    }
                }
                // Siatka pionowa i opisy: gęstość zależy od powiększenia.
                val step = when { xSpan > 40f -> 12; xSpan > 20f -> 6; xSpan > 10f -> 3; else -> 1 }
                for (m in FIRST_KEY..LAST_KEY) {
                    if (m < xLo - 1 || m > xHi + 1) continue
                    val isC = m % 12 == 0
                    if (!isC && (m - 24) % step != 0) continue
                    val x = floor(xOf(m)) + 0.5f
                    if (x < padL || x > padL + plotW) continue
                    drawLine(pal.line, Offset(x, padT), Offset(x, padT + plotH), 1f)
                    val r = measurer.measure(noteLabel(m), small)
                    val tx = (x - r.size.width / 2f).coerceIn(0f, size.width - r.size.width)
                    drawText(r, topLeft = Offset(tx, padT + plotH + 4.dp.toPx()))
                }

                clipRect(padL, padT, padL + plotW, padT + plotH) {
                    // Krzywa: dopasowana (turkus) albo model awaryjny (przygaszona).
                    val path = Path()
                    for (m in FIRST_KEY..LAST_KEY) {
                        val x = xOf(m); val y = yOf(curve.b(m))
                        if (m == FIRST_KEY || m == curve.breakMidi) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, if (curve.fitted) pal.accent.copy(alpha = 0.85f) else pal.dim.copy(alpha = 0.6f),
                        style = Stroke(width = 2.dp.toPx()))

                    // Zaznaczony klawisz.
                    val sx = floor(xOf(sel)) + 0.5f
                    drawLine(pal.red, Offset(sx, padT), Offset(sx, padT + plotH), 1.5f)

                    // Zmierzone punkty; odstające mają bursztynową obwódkę.
                    for ((m, b) in measured) {
                        if (m !in FIRST_KEY..LAST_KEY) continue
                        val c = Offset(xOf(m), yOf(b))
                        drawCircle(pal.text, 4.dp.toPx(), c)
                        drawCircle(pal.accent, 2.6.dp.toPx(), c)
                        if (m in outliers) drawCircle(pal.needle, 7.dp.toPx(), c, style = Stroke(width = 2f))
                    }
                }
            }
            if (landscape) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)) {
                    IconButton(IconType.MORE, active = details) { details = !details }
                }
            }
        }

        if (!landscape || details) {
            // ----- Krzywa strojenia: odchylenie celu od stroju równomiernego (¢) dla każdego klawisza -----
            Canvas(Modifier.weight(1f).fillMaxWidth().chartGestures(false)) {
                drawRect(pal.panel)
                val padL = dpB.dp.toPx(); val padR = 16.dp.toPx(); val padT = 10.dp.toPx(); val padB = 24.dp.toPx()
                val plotW = size.width - padL - padR
                val plotH = size.height - padT - padB
                val xSpan = xHi - xLo
                fun xOf(m: Int) = padL + (m - xLo) / xSpan * plotW
                fun yOf(c: Double) = padT + ((sHi - c) / (sHi - sLo)).toFloat().coerceIn(-3f, 4f) * plotH
                val small = TextStyle(fontSize = 12.sp, color = pal.dim)
                // Siatka pozioma: krok dobierany do zakresu.
                val range = sHi - sLo
                val tick = doubleArrayOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0).firstOrNull { range / it <= 7.0 } ?: 500.0
                var c = Math.ceil(sLo / tick) * tick
                while (c <= sHi + 1e-9) {
                    val y = yOf(c)
                    val zero = Math.abs(c) < 1e-9
                    drawLine(if (zero) pal.dim else pal.line, Offset(padL, y), Offset(padL + plotW, y), 1f)
                    val txt = if (c > 0.0) "+${c.roundToInt()}" else if (c < 0.0) "−${(-c).roundToInt()}" else "0"
                    val r = measurer.measure(txt, small)
                    drawText(r, topLeft = Offset(padL - r.size.width - 4.dp.toPx(), y - r.size.height / 2f))
                    c += tick
                }
                val step = when { xSpan > 40f -> 12; xSpan > 20f -> 6; xSpan > 10f -> 3; else -> 1 }
                for (m in FIRST_KEY..LAST_KEY) {
                    if (m < xLo - 1 || m > xHi + 1) continue
                    if (m % 12 != 0 && (m - 24) % step != 0) continue
                    val x = floor(xOf(m)) + 0.5f
                    if (x < padL || x > padL + plotW) continue
                    drawLine(pal.line, Offset(x, padT), Offset(x, padT + plotH), 1f)
                    val r = measurer.measure(noteLabel(m), small)
                    val tx = (x - r.size.width / 2f).coerceIn(0f, size.width - r.size.width)
                    drawText(r, topLeft = Offset(tx, padT + plotH + 4.dp.toPx()))
                }
                clipRect(padL, padT, padL + plotW, padT + plotH) {
                    val path = Path()
                    for (m in FIRST_KEY..LAST_KEY) {
                        val x = xOf(m); val y = yOf(tuning.stretchCents(m))
                        if (m == FIRST_KEY || m == curve.breakMidi) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, pal.needle, style = Stroke(width = 2.dp.toPx()))
                    val sx = floor(xOf(sel)) + 0.5f
                    drawLine(pal.red, Offset(sx, padT), Offset(sx, padT + plotH), 1.5f)
                    drawCircle(pal.text, 4.dp.toPx(), Offset(xOf(sel), yOf(tuning.stretchCents(sel))))
                }
            }

            // ----- Zgrywanie oktaw w czterech rejestrach (bas, niski środek, środek, góra): dotknięcie zmienia q -----
            Row(Modifier.fillMaxWidth().background(pal.strip).padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                // "A": automatyczny dobór q z B (wyższe q w basie niskich pianin, gdzie struny są krótkie).
                Box(
                    Modifier.weight(1f).height(36.dp).padding(horizontal = 6.dp)
                        .background(if (st.octaveAuto) pal.accent else pal.pill, RoundedCornerShape(18.dp))
                        .clickable { vm.setOctaveAuto(!st.octaveAuto) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("A", color = if (st.octaveAuto) pal.bar else pal.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                val autoQ = remember(measured) { TuningCurve.autoQ(measured) }
                val autoAt = intArrayOf(28, 42, 54, 78)      // nuty dolne reprezentujące cztery rejestry
                for (region in 0..3) {
                    val q = if (st.octaveAuto) autoQ[autoAt[region] - 21] else st.octaveRule.q(region)
                    Box(
                        Modifier.weight(1f).height(36.dp).padding(horizontal = 6.dp)
                            .background(pal.pill, RoundedCornerShape(18.dp))
                            .clickable {
                                if (st.octaveAuto) vm.setOctaveAuto(false)
                                else vm.setOctaveQ(region, when (q) { 0 -> 1; 6 -> 0; else -> q + 1 })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(OctaveRuleSettings.label(q), color = if (st.octaveAuto) pal.dim else pal.text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            // ----- Odchylenia alikwotów wybranej nuty -----
            Row(Modifier.fillMaxWidth().background(pal.strip).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (n in intArrayOf(2, 3, 4, 6, 8)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("$n", color = pal.dim, fontSize = 13.sp)
                        Text(String.format(PL, "%+.1f ¢", PartialOffsets.cents(bSel, n)), color = pal.text, fontSize = 17.sp,
                            textAlign = TextAlign.Center)
                    }
                }
            }
            // ----- Rozciągnięcie oktawy w górę od wybranej nuty (4:2, 6:3) -----
            Row(Modifier.fillMaxWidth().background(pal.strip).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Text("Δ", color = pal.dim, fontSize = 13.sp)
                    Text(String.format(PL, "%+.1f ¢", tuning.stretchCents(sel)), color = pal.text, fontSize = 17.sp)
                }
                for (q in intArrayOf(1, 2, 3)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("${2 * q}:$q", color = pal.dim, fontSize = 13.sp)
                        Text(
                            if (bUp != null) String.format(PL, "%+.2f ¢", PartialOffsets.octaveStretch(bSel, bUp, q)) else "–",
                            color = pal.text, fontSize = 17.sp
                        )
                    }
                }
            }
        }

        // ----- Klawiatura -----
        Box(Modifier.fillMaxWidth().background(pal.keyGap)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
            KeyboardView(
                activeMidi = sel, locked = false, dimmed = false, fitAll = landscape,
                visibleKeys = 36f,
                measureMidi = st.measureMidi, measureDone = st.measureDone,
                onTapKey = { sel = it },
                modifier = Modifier.fillMaxWidth().height(if (landscape) 72.dp else KEYBOARD_HEIGHT_PORTRAIT)
            )
        }
    }
}
