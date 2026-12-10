package pl.strojenie.fortepianow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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

        // ----- Wykres -----
        val measurer = rememberTextMeasurer()
        Canvas(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        val padL = 44.dp.toPx(); val padR = 10.dp.toPx()
                        val plotW = size.width - padL - padR
                        val m = FIRST_KEY + ((p.x - padL) / plotW * (LAST_KEY - FIRST_KEY)).roundToInt()
                        sel = m.coerceIn(FIRST_KEY, LAST_KEY)
                    }
                }
        ) {
            drawRect(pal.panel)
            val padL = 44.dp.toPx(); val padR = 10.dp.toPx(); val padT = 10.dp.toPx(); val padB = 24.dp.toPx()
            val plotW = size.width - padL - padR
            val plotH = size.height - padT - padB
            val yMinLog = -4.5; val yMaxLog = -1.5
            fun xOf(m: Int) = padL + (m - FIRST_KEY).toFloat() / (LAST_KEY - FIRST_KEY) * plotW
            fun yOf(b: Double) = padT + ((yMaxLog - log10(b.coerceIn(1e-9, 1.0))) / (yMaxLog - yMinLog)).toFloat()
                .coerceIn(-0.05f, 1.05f) * plotH
            val small = TextStyle(fontSize = 12.sp, color = pal.dim)

            // Siatka pozioma: dekady B. Pionowa: kolejne C.
            for (e in -4..-2) {
                val y = yOf(10.0.pow(e))
                drawLine(pal.line, Offset(padL, y), Offset(padL + plotW, y), 1f)
                val r = measurer.measure("10" + "⁻" + "⁴³²"[e + 4], small)
                drawText(r, topLeft = Offset(padL - r.size.width - 6.dp.toPx(), y - r.size.height / 2f))
            }
            for (m in 24..108 step 12) {
                val x = floor(xOf(m)) + 0.5f
                drawLine(pal.line, Offset(x, padT), Offset(x, padT + plotH), 1f)
                val r = measurer.measure("C" + (m / 12 - 1), small)
                drawText(r, topLeft = Offset(x - r.size.width / 2f, padT + plotH + 4.dp.toPx()))
            }

            // Krzywa: dopasowana (turkus) albo model awaryjny (przygaszona).
            val path = Path()
            for (m in FIRST_KEY..LAST_KEY) {
                val x = xOf(m); val y = yOf(curve.b(m))
                if (m == FIRST_KEY) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, if (curve.fitted) pal.accent.copy(alpha = 0.85f) else pal.dim.copy(alpha = 0.6f),
                style = Stroke(width = 2.dp.toPx()))

            // Zaznaczony klawisz.
            val sx = floor(xOf(sel)) + 0.5f
            drawLine(Color(0xFFFF0000), Offset(sx, padT), Offset(sx, padT + plotH), 1.5f)

            // Zmierzone punkty; odstające mają bursztynową obwódkę.
            for ((m, b) in measured) {
                if (m !in FIRST_KEY..LAST_KEY) continue
                val c = Offset(xOf(m), yOf(b))
                drawCircle(pal.text, 4.dp.toPx(), c)
                drawCircle(pal.accent, 2.6.dp.toPx(), c)
                if (m in outliers) drawCircle(pal.needle, 7.dp.toPx(), c, style = Stroke(width = 2f))
            }
        }

        // ----- Krzywa strojenia: odchylenie celu od stroju równomiernego (¢) dla każdego klawisza -----
        Canvas(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        val padL = 44.dp.toPx(); val padR = 10.dp.toPx()
                        val plotW = size.width - padL - padR
                        val m = FIRST_KEY + ((p.x - padL) / plotW * (LAST_KEY - FIRST_KEY)).roundToInt()
                        sel = m.coerceIn(FIRST_KEY, LAST_KEY)
                    }
                }
        ) {
            drawRect(pal.panel)
            val padL = 44.dp.toPx(); val padR = 10.dp.toPx(); val padT = 8.dp.toPx(); val padB = 8.dp.toPx()
            val plotW = size.width - padL - padR
            val plotH = size.height - padT - padB
            val yMin = -40.0; val yMax = 80.0
            fun xOf(m: Int) = padL + (m - FIRST_KEY).toFloat() / (LAST_KEY - FIRST_KEY) * plotW
            fun yOf(c: Double) = padT + ((yMax - c) / (yMax - yMin)).toFloat() * plotH
            val small = TextStyle(fontSize = 12.sp, color = pal.dim)
            for (c in intArrayOf(-40, 0, 40, 80)) {
                val y = yOf(c.toDouble())
                drawLine(if (c == 0) pal.dim else pal.line, Offset(padL, y), Offset(padL + plotW, y), 1f)
                val r = measurer.measure(if (c > 0) "+$c" else if (c < 0) "−${-c}" else "0", small)
                drawText(r, topLeft = Offset(padL - r.size.width - 6.dp.toPx(), y - r.size.height / 2f))
            }
            for (m in 24..108 step 12) {
                val x = floor(xOf(m)) + 0.5f
                drawLine(pal.line, Offset(x, padT), Offset(x, padT + plotH), 1f)
            }
            val path = Path()
            for (m in FIRST_KEY..LAST_KEY) {
                val x = xOf(m); val y = yOf(tuning.stretchCents(m).coerceIn(yMin - 10, yMax + 10))
                if (m == FIRST_KEY) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, pal.needle, style = Stroke(width = 2.dp.toPx()))
            val sx = floor(xOf(sel)) + 0.5f
            drawLine(Color(0xFFFF0000), Offset(sx, padT), Offset(sx, padT + plotH), 1.5f)
            drawCircle(pal.text, 4.dp.toPx(), Offset(xOf(sel), yOf(tuning.stretchCents(sel).coerceIn(yMin - 10, yMax + 10))))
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
                            else vm.setOctaveQ(region, if (q >= 6) 1 else q + 1)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("${2 * q}:$q", color = if (st.octaveAuto) pal.dim else pal.text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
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

        // ----- Klawiatura -----
        Box(Modifier.fillMaxWidth().background(pal.keyGap)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
            KeyboardView(
                activeMidi = sel, locked = false, dimmed = false, fitAll = true,
                onTapKey = { sel = it },
                modifier = Modifier.fillMaxWidth().height(72.dp)
            )
        }
    }
}
