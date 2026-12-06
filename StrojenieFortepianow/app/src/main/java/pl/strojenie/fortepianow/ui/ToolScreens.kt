package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.strojenie.fortepianow.engine.OctaveAnalysis
import pl.strojenie.fortepianow.engine.OctaveRule
import pl.strojenie.fortepianow.engine.OctaveRuleSettings
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.PitchRaisePlan
import pl.strojenie.fortepianow.engine.PitchRaiseSettings
import pl.strojenie.fortepianow.engine.Quality
import pl.strojenie.fortepianow.engine.StretchCurve
import pl.strojenie.fortepianow.engine.Temperament
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/* ------------------------------------------------------------------------------------------
 * Wspólne elementy
 * ---------------------------------------------------------------------------------------- */

private class Axis(val min: Double, val max: Double, val ticks: List<Double>)

/** Oś o "ładnych" granicach i podziałkach (nie więcej niż ok. 12 kresek). */
private fun axisFor(values: List<Double>, step: Double, includeZero: Boolean = false, padSteps: Int = 0): Axis {
    var lo = values.minOrNull() ?: 0.0
    var hi = values.maxOrNull() ?: 1.0
    if (includeZero) { lo = min(lo, 0.0); hi = max(hi, 0.0) }
    val a = floor(lo / step) * step - padSteps * step
    var b = ceil(hi / step) * step + padSteps * step
    if (b - a < step) b = a + step
    if ((b - a) / step > 12.0) return axisFor(values, step * 2.0, includeZero, padSteps)
    val ticks = ArrayList<Double>()
    var t = a
    while (t <= b + 1e-9) { ticks += t; t += step }
    return Axis(a, b, ticks)
}

private fun signed(v: Double, digits: Int = 0): String =
    if (digits == 0) (if (v > 0) "+" else "") + v.toInt() else fmt(v, digits, true)

/** Mały przycisk z jedną linią tekstu (mieści się obok innych bez zawijania). */
@Composable
private fun SmallButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = modifier.height(38.dp)
    ) { Text(label, fontSize = 12.sp, maxLines = 1) }
}

/**
 * Podział zakładki: w pionie wykres nad sterowaniem, w poziomie wykres obok sterowania.
 * Wykres dostaje całą wolną przestrzeń (weight), dlatego strony nie trzeba przewijać.
 */
@Composable
private fun ColumnScope.Split(
    chart: @Composable ColumnScope.() -> Unit,
    controls: @Composable ColumnScope.() -> Unit
) {
    if (LocalLandscape.current) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1.25f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) { chart() }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) { controls() }
        }
    } else {
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            chart()
            controls()
        }
    }
}

/** Ekran zakładki o stałym układzie: tytuł z przyciskiem "?" (opis), treść, klawiatura na dole. */
@Composable
private fun ToolFrame(
    st: TuningUiState,
    vm: TuningViewModel,
    title: String,
    hint: String,
    measured: Set<Int> = emptySet(),
    flagged: Set<Int> = emptySet(),
    active: Int? = null,
    target: Int? = null,
    showKeyboard: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val land = LocalLandscape.current
    var showHint by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = if (land) 4.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (land) 4.dp else 8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, color = TextMain, fontSize = if (land) 17.sp else 20.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f)
                )
                val context = androidx.compose.ui.platform.LocalContext.current
                Box(
                    Modifier.size(30.dp).background(Panel, CircleShape).clickable { rotateScreen(context) },
                    contentAlignment = Alignment.Center
                ) { NavIcon(IconType.ROTATE, Accent, Modifier.size(18.dp)) }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(30.dp).background(if (showHint) PanelHigh else Panel, CircleShape)
                        .clickable { showHint = !showHint },
                    contentAlignment = Alignment.Center
                ) { Text("?", color = Accent, fontWeight = FontWeight.Bold) }
            }
            if (showHint) Text(hint, color = TextDim, fontSize = 12.sp)
            content()
        }
        if (showKeyboard) {
            PianoKeyboard(
                modifier = Modifier.fillMaxWidth().height(if (land) 52.dp else 84.dp),
                selected = st.lockedMidi, active = active,
                measured = measured, flagged = flagged, target = target,
                onKey = { vm.selectKey(it) }
            )
        }
    }
}

@Composable
private fun ProgressBar(fraction: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).background(PanelHigh, RoundedCornerShape(4.dp))) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight()
                .background(color, RoundedCornerShape(4.dp))
        )
    }
}

private val keyRange = StretchCurve.FIRST..StretchCurve.LAST

/* ------------------------------------------------------------------------------------------
 * 1. Pomiar nieharmoniczności
 * ---------------------------------------------------------------------------------------- */

@Composable
fun HarmonicsScreen(st: TuningUiState, vm: TuningViewModel, savedTo: String, onDone: () -> Unit) {
    // Na tej karcie klawisz jest rozpoznawany automatycznie, a odczyty są zapisywane jako B.
    DisposableEffect(Unit) {
        vm.unlockKey()
        vm.setMeasureMode(true)
        onDispose { vm.setMeasureMode(false) }
    }
    var confirmClear by remember { mutableStateOf(false) }
    val measured = remember(st.curveVersion) { vm.measuredSnapshot() }
    val profile = remember(st.curveVersion) { vm.currentProfile() }
    val curve = remember(st.curveVersion) { vm.currentCurve() }
    val good = st.reading?.quality == Quality.GOOD

    // Następny klawisz do zmierzenia (najniższy jeszcze niezmierzony) świeci na klawiaturze na czerwono.
    val target = (21..108).firstOrNull { it !in st.measuredMidis }
    val shownKey = if (good) st.midi else target
    val justSaved = good && st.midi in st.measuredMidis && st.midi == st.lastMeasuredMidi
    val status = when {
        justSaved -> "Zapisano ✓"
        good -> "Mierzenie…"
        else -> "Graj i naciskaj"
    }
    ToolFrame(
        st, vm,
        title = "Pomiar nieharmoniczności",
        hint = "Graj pojedynczą strunę (pozostałe wyciszone) i przytrzymaj klawisz. Czerwony klawisz to następny do " +
            "zmierzenia, ale kolejność jest dowolna – klawisz jest rozpoznawany automatycznie. Gdy odczyt się ustabilizuje, " +
            "klawisz robi się zielony, a B jest zapisane. Linia przerywana na wykresie B to model awaryjny – zmierz klawisze, " +
            "aby go zastąpić. Bursztynowe klawisze: B odbiega od sąsiednich – zagraj je ponownie. Przycisk ✓ zapisuje i kończy.",
        measured = st.measuredMidis, flagged = st.scanFlagged.toSet(),
        active = if (good) st.midi else null,
        target = target
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    shownKey?.let { Pitch.noteName(it) } ?: "Gotowe",
                    color = if (good) Accent else Bad, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1
                )
                Text(
                    if (shownKey == null) "Zmierzono wszystkie klawisze" else status,
                    color = if (justSaved) Good else TextMain, fontSize = 14.sp, maxLines = 1
                )
            }
            Box(
                Modifier.size(52.dp)
                    .background(if (st.measuredMidis.isNotEmpty()) Good else PanelHigh, CircleShape)
                    .clickable(enabled = st.measuredMidis.isNotEmpty(), onClick = onDone),
                contentAlignment = Alignment.Center
            ) { NavIcon(IconType.CHECK, if (st.measuredMidis.isNotEmpty()) Color.Black else TextDim, Modifier.size(28.dp)) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Zmierzone: ${st.measuredMidis.size}/88", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Box(Modifier.weight(1f)) { ProgressBar(st.measuredMidis.size / 88f, Good) }
        }
        Text(
            if (st.measuredMidis.isEmpty()) "Nic jeszcze nie zapisano. $savedTo"
            else "Zapis automatyczny po każdym klawiszu • $savedTo",
            color = TextDim, fontSize = 11.sp, maxLines = 2
        )
        Split(
            chart = {
                Text("Współczynnik nieharmoniczności B (skala log.)", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val logLine = keyRange.map { it to log10(profile.b(it)) }
                val logDots = measured.map { (m, b) -> m to log10(b) }
                val bAxis = axisFor(logLine.map { it.second } + logDots.map { it.second }, 1.0, padSteps = 0)
                KeyChart(
                    series = listOf(
                        ChartSeries(logLine, if (measured.isEmpty()) TextDim else Accent.copy(alpha = 0.6f), width = 1.6f, dashed = measured.isEmpty()),
                        ChartSeries(logDots, Good, dots = true)
                    ),
                    yMin = bAxis.min, yMax = bAxis.max, yTicks = bAxis.ticks,
                    yLabel = { "1e${it.toInt()}" },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    markerMidi = st.lockedMidi
                )
                Text("Krzywa strojenia instrumentu (rozciągnięcie, ct)", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val stretch = keyRange.map { it to curve.stretchCents(it) }
                val sAxis = axisFor(stretch.map { it.second }, 10.0, includeZero = true)
                KeyChart(
                    series = listOf(ChartSeries(stretch, Warm, width = 2.4f)),
                    yMin = sAxis.min, yMax = sAxis.max, yTicks = sAxis.ticks,
                    yLabel = { signed(it) },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    markerMidi = st.lockedMidi
                )
            },
            controls = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("Sprawdź pomiary", Modifier.weight(1f)) { vm.checkMeasurements() }
                    SmallButton(
                        "Usuń zaznaczony", Modifier.weight(1f),
                        enabled = st.lockedMidi != null && st.lockedMidi in st.measuredMidis
                    ) { st.lockedMidi?.let { vm.clearMeasurement(it) } }
                }
                if (st.scanFlagged.isNotEmpty()) {
                    Text(
                        "Do sprawdzenia: " + st.scanFlagged.joinToString(", ") { Pitch.noteName(it) },
                        color = Warm, fontSize = 12.sp, maxLines = 2
                    )
                }
                SmallButton("Usuń wszystkie pomiary", Modifier.fillMaxWidth(), enabled = st.measuredMidis.isNotEmpty()) {
                    confirmClear = true
                }
            }
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            text = "Usunąć wszystkie zapisane pomiary nieharmoniczności tego instrumentu?",
            onConfirm = { vm.clearAllMeasurements(); confirmClear = false },
            onDismiss = { confirmClear = false }
        )
    }
}

/* ------------------------------------------------------------------------------------------
 * 2. Krzywa strojenia
 * ---------------------------------------------------------------------------------------- */

@Composable
fun CurveScreen(st: TuningUiState, vm: TuningViewModel) {
    LaunchedEffect(Unit) { if (st.lockedMidi == null) vm.selectKey(st.midi) }
    val curve = remember(st.curveVersion) { vm.currentCurve() }
    val corrections = remember(st.curveVersion) { vm.correctionsSnapshot() }
    val key = st.midi

    ToolFrame(
        st, vm,
        title = "Krzywa strojenia",
        hint = "Temperacja: ${st.temperament.name}, A4 = ${fmt(st.a4, 1)} Hz. Dotknij klawisza, aby zobaczyć jego cel " +
            "i skorygować go ręcznie. Turkusowe punkty to korekty ręczne.",
        measured = st.measuredMidis
    ) {
        Split(
            chart = {
                val stretch = keyRange.map { it to curve.stretchCents(it) }
                val axis = axisFor(stretch.map { it.second }, 10.0, includeZero = true)
                KeyChart(
                    series = listOf(
                        ChartSeries(stretch, Warm, width = 2.6f),
                        ChartSeries(corrections.keys.sorted().map { it to curve.stretchCents(it) }, Accent, dots = true)
                    ),
                    yMin = axis.min, yMax = axis.max, yTicks = axis.ticks,
                    yLabel = { signed(it) },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    markerMidi = key
                )
            },
            controls = {
                Text(
                    "${Pitch.noteName(key)} • ${fmt(curve.targetHz(key), 3)} Hz • rozciągnięcie ${fmt(curve.stretchCents(key), 1, true)} ct",
                    color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2
                )
                Text("Korekta ręczna: ${fmt(st.manualCorrectionCents, 1, true)} ct", color = TextDim, fontSize = 13.sp, maxLines = 1)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallButton("−1", Modifier.weight(1f)) { vm.shiftKey(-1) }
                    SmallButton("−0,5", Modifier.weight(1f)) { vm.nudgeCorrection(-0.5) }
                    SmallButton("Zeruj", Modifier.weight(1f)) { vm.clearCorrection() }
                    SmallButton("+0,5", Modifier.weight(1f)) { vm.nudgeCorrection(0.5) }
                    SmallButton("+1", Modifier.weight(1f)) { vm.shiftKey(1) }
                }
                Text(
                    when {
                        st.measuredMidis.isEmpty() -> "Model awaryjny (przybliżony) – zmierz nieharmoniczność."
                        st.measuredMidis.size < 88 -> "B zmierzone: ${st.measuredMidis.size}/88, reszta interpolowana."
                        else -> "B zmierzone dla wszystkich 88 klawiszy."
                    },
                    color = TextDim, fontSize = 12.sp, maxLines = 2
                )
                if (st.stretchJump > OctaveRuleSettings.JUMP_WARNING_CENTS) {
                    Text(
                        "Uwaga: skok rozciągnięcia do ${fmt(st.stretchJump, 1)} ct między sąsiednimi klawiszami – sprawdź oktawy.",
                        color = Warm, fontSize = 12.sp, maxLines = 2
                    )
                }
            }
        )
    }
}

/* ------------------------------------------------------------------------------------------
 * 3. Zgrywanie oktaw
 * ---------------------------------------------------------------------------------------- */

private val octaveColors = listOf(
    Accent, Warm, Color(0xFFB69CFF), Color(0xFFFF8FA3), Color(0xFF7FB8FF), Color(0xFFE6E36A)
)   // 2:1, 4:2, 6:3, 8:4, 10:5, 12:6

private const val MAX_Q = 6

private val regionRanges = listOf(21..35, 36..47, 48..71, 72..96)    // zakresy dolnej nuty oktawy

@Composable
fun OctavesScreen(st: TuningUiState, vm: TuningViewModel) {
    LaunchedEffect(Unit) { if (st.lockedMidi == null) vm.selectKey(st.midi) }
    val curve = remember(st.curveVersion) { vm.currentCurve() }
    val profile = remember(st.curveVersion) { vm.currentProfile() }
    val lowerRange = OctaveAnalysis.FIRST_LOWER..OctaveAnalysis.LAST_LOWER
    val key = st.midi.coerceIn(lowerRange.first, lowerRange.last)

    ToolFrame(
        st, vm,
        title = "Zgrywanie oktaw",
        hint = "Cienkie linie: rozciągnięcie (ct względem stroju równomiernego), jakie dałby dany typ oktawy użyty w całej skali " +
            "– liczone ze zmierzonego B tego instrumentu, więc zmienia się po każdym pomiarze. Gruba linia to Twoja krzywa: " +
            "w każdym rejestrze ma kolor wybranego typu. Poniżej: o ile ct i ile Hz rozmijają się alikwoty oktawy " +
            "wybranego klawisza dla każdego typu (2q-ty alikwot dolnej nuty i q-ty górnej)."
    ) {
        val measuredCount = st.measuredMidis.size
        val uniform = remember(st.curveVersion) {
            (1..MAX_Q).map { q ->
                q to StretchCurve.build(st.a4, st.temperament, profile, OctaveRule { q })
            }
        }
        val thin = uniform.map { (q, c) ->
            ChartSeries(keyRange.map { it to c.stretchCents(it) }, octaveColors[q - 1].copy(alpha = 0.55f), width = 1.4f)
        }
        val spans = listOf(21..36, 36..48, 48..72, 72..108)
        val thick = spans.mapIndexed { region, range ->
            ChartSeries(
                range.map { it to curve.stretchCents(it) },
                octaveColors[st.octaveRules.q(region) - 1], width = 4f
            )
        }
        val axis = axisFor(
            thin.flatMap { s -> s.points.map { it.second } } + thick.flatMap { s -> s.points.map { it.second } },
            10.0, includeZero = true
        )
        val tints = listOf(Color(0x16FFFFFF), Color(0x00000000), Color(0x16FFFFFF), Color(0x00000000))
        val bands = regionRanges.mapIndexed { i, r ->
            ChartBand(r.first, min(r.last + 1, 108), tints[i], OctaveRuleSettings.REGION_NAMES[i].substringBefore(" ("))
        }
        Text(
            if (measuredCount == 0) "Liczone z modelu awaryjnego – zmierz nieharmoniczność, a wykres dopasuje się do instrumentu"
            else "Liczone ze zmierzonego B: $measuredCount/88 klawiszy",
            color = if (measuredCount == 0) Warm else TextDim, fontSize = 11.sp, maxLines = 2
        )
        Split(
            chart = {
                KeyChart(
                    series = thin + thick,
                    yMin = axis.min, yMax = axis.max, yTicks = axis.ticks,
                    yLabel = { signed(it) },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    markerMidi = key, bands = bands
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (q in 1..MAX_Q) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(9.dp).background(octaveColors[q - 1], RoundedCornerShape(5.dp)))
                            Text("${2 * q}:$q", color = TextMain, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            },
            controls = {
                Text("Oktawa od ${Pitch.noteName(key)} (ct • Hz dudnień):", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                for (rowStart in 1..MAX_Q step 3) {
                    Row(Modifier.fillMaxWidth()) {
                        for (q in rowStart until rowStart + 3) {
                            val chosen = q == st.octaveRules.q(OctaveAnalysis.regionOf(key))
                            Text(
                                "${2 * q}:$q ${fmt(OctaveAnalysis.mismatchCents(curve, profile, key, q), 1, true)} • ${fmt(OctaveAnalysis.beatHz(curve, profile, key, q), 1)}",
                                color = if (chosen) octaveColors[q - 1] else TextDim,
                                fontSize = 11.sp, maxLines = 1, softWrap = false,
                                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                OctaveRuleSettings.REGION_NAMES.forEachIndexed { region, name ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(name.substringBefore(" ("), color = TextDim, fontSize = 11.sp, maxLines = 2, modifier = Modifier.width(54.dp))
                        for (q in 1..MAX_Q) {
                            FilterChip(
                                selected = st.octaveRules.q(region) == q,
                                onClick = { vm.setOctaveRule(region, q) },
                                label = { Text("${2 * q}:$q", fontSize = 10.sp, maxLines = 1, softWrap = false) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                if (st.stretchPreview.size == STRETCH_PREVIEW_KEYS.size) {
                    Text(
                        "Rozciągnięcie: " + STRETCH_PREVIEW_KEYS.zip(st.stretchPreview)
                            .joinToString(" • ") { (k, v) -> "${Pitch.noteName(k)} ${fmt(v, 1, true)}" } + " ct",
                        color = Accent, fontSize = 12.sp, maxLines = 2
                    )
                }
                if (st.stretchJump > OctaveRuleSettings.JUMP_WARNING_CENTS) {
                    Text(
                        "Uwaga: skok rozciągnięcia do ${fmt(st.stretchJump, 1)} ct między sąsiednimi klawiszami.",
                        color = Warm, fontSize = 12.sp, maxLines = 2
                    )
                }
                SmallButton("Przywróć domyślne", Modifier.fillMaxWidth()) { vm.resetOctaveRules() }
            }
        )
    }
}

/* ------------------------------------------------------------------------------------------
 * 4. Podniesienie stroju
 * ---------------------------------------------------------------------------------------- */

@Composable
fun RaiseScreen(st: TuningUiState, vm: TuningViewModel) {
    val measured = vm.raiseMeasuredSnapshot()
    val plan = PitchRaisePlan(measured, PitchRaiseSettings(overpullFactor = st.raiseFactorPct / 100.0))
    val good = st.reading?.quality == Quality.GOOD

    ToolFrame(
        st, vm,
        title = "Podniesienie stroju",
        hint = "Gdy instrument jest wyraźnie za nisko lub za wysoko, strojenie dokładne w jednym przejściu nie utrzyma się. " +
            "Najpierw przejdź zgrubnie z nadmiarem, potem stroj dokładnie.",
        measured = measured.keys,
        active = if (good) st.midi else null
    ) {
        Split(
            chart = {
                if (measured.isNotEmpty()) {
                    Text("Odchyłki i nadmiar (ct) – bursztynowe: odchyłka od celu, turkusowa przerywana: nadmiar celu zgrubnego",
                        color = TextDim, fontSize = 11.sp, maxLines = 2)
                    val dev = keyRange.map { it to plan.deviation(it) }
                    val over = keyRange.map { it to plan.overpullCents(it) }
                    val axis = axisFor(dev.map { it.second } + over.map { it.second } + measured.values, 10.0, includeZero = true)
                    KeyChart(
                        series = listOf(
                            ChartSeries(dev, Warm.copy(alpha = 0.7f), width = 1.8f),
                            ChartSeries(over, Accent, width = 2.2f, dashed = true),
                            ChartSeries(measured.toList().sortedBy { it.first }.map { it.first to it.second }, Warm, dots = true)
                        ),
                        yMin = axis.min, yMax = axis.max, yTicks = axis.ticks,
                        yLabel = { signed(it) },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        markerMidi = st.lockedMidi
                    )
                } else {
                    Box(Modifier.fillMaxWidth().weight(1f).background(Panel, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Text("Wykres pojawi się po zmierzeniu pierwszych klawiszy", color = TextDim, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
            },
            controls = {
                when (st.raisePhase) {
                    RaisePhase.OFF -> {
                        Button(onClick = { vm.startRaise() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Rozpocznij podniesienie stroju", maxLines = 1)
                        }
                    }
                    RaisePhase.MEASURE -> {
                        Text(
                            "1. Pomiar odchyłek – zagraj kilka klawiszy z różnych rejestrów i zapisuj odchyłkę.",
                            color = TextDim, fontSize = 12.sp, maxLines = 2
                        )
                        Text(
                            "Zmierzone: ${st.raiseMeasuredCount}" +
                                if (st.raiseMeasuredCount > 0) " • średnio ${fmt(st.raiseMeanDeviation, 1, true)} ct" else "",
                            color = TextMain, fontSize = 13.sp, maxLines = 1
                        )
                        Text(
                            "Teraz: ${st.noteName}  " + (st.reading?.takeIf { it.quality == Quality.GOOD }?.let { "${fmt(it.cents, 1, true)} ct" } ?: "— ct"),
                            color = centsColor(st.reading?.takeIf { it.quality == Quality.GOOD }?.cents),
                            fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                        )
                        Button(onClick = { vm.recordDeviation() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Zapisz odchyłkę klawisza", maxLines = 1)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("−5%") { vm.setRaiseFactor(st.raiseFactorPct - 5) }
                            Text("Nadmiar ${st.raiseFactorPct}%", color = TextMain, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                            SmallButton("+5%") { vm.setRaiseFactor(st.raiseFactorPct + 5) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.beginCoarse() },
                                enabled = st.raiseMeasuredCount >= PitchRaiseSettings().minMeasuredKeys,
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Przejście zgrubne", maxLines = 1, fontSize = 13.sp) }
                            SmallButton("Anuluj") { vm.cancelRaise() }
                        }
                    }
                    RaisePhase.COARSE -> {
                        Text(
                            "2. Przejście zgrubne – cel zawiera nadmiar; wskaźnik na ekranie Strojenie pokazuje odchylenie od celu zgrubnego.",
                            color = TextDim, fontSize = 12.sp, maxLines = 3
                        )
                        Text("Nadmiar dla ${st.noteName}: ${fmt(st.raiseOffsetCents, 1, true)} ct", color = Warm, fontSize = 16.sp, maxLines = 1)
                        Button(onClick = { vm.beginFine() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Przejdź do strojenia dokładnego", maxLines = 1)
                        }
                        SmallButton("Anuluj", Modifier.fillMaxWidth()) { vm.cancelRaise() }
                    }
                    RaisePhase.FINE -> {
                        Text("3. Strojenie dokładne – cele według krzywej.", color = TextDim, fontSize = 12.sp, maxLines = 2)
                        Button(onClick = { vm.cancelRaise() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Zakończ podniesienie stroju", maxLines = 1)
                        }
                    }
                }
            }
        )
    }
}

/* ------------------------------------------------------------------------------------------
 * 5. Dźwięk wzorcowy
 * ---------------------------------------------------------------------------------------- */

@Composable
fun ToneScreen(st: TuningUiState, vm: TuningViewModel) {
    LaunchedEffect(Unit) { if (st.lockedMidi == null) vm.selectKey(st.midi) }
    val unison = st.mode == TuningMode.UNISON
    val hz = if (unison) st.unisonPartialHz else st.targetHz

    ToolFrame(
        st, vm,
        title = "Dźwięk wzorcowy",
        hint = "Dotknij klawisza, aby wybrać dźwięk. Ton to czysta sinusoida o częstotliwości docelowej z krzywej " +
            "(z uwzględnieniem A4, temperacji, rozciągnięcia i korekty). Podczas odtwarzania pomiar z mikrofonu jest wstrzymany."
    ) {
        Split(
            chart = {
                Column(
                    Modifier.fillMaxWidth().weight(1f).background(Panel, RoundedCornerShape(10.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(st.noteName, color = TextMain, fontSize = 64.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(
                        (if (unison) "alikwot ${st.partial}:  " else "") + "${fmt(hz, 3)} Hz",
                        color = Accent, fontSize = 22.sp, maxLines = 1
                    )
                }
            },
            controls = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("−12", Modifier.weight(1f)) { vm.shiftKey(-12) }
                    SmallButton("−1", Modifier.weight(1f)) { vm.shiftKey(-1) }
                    SmallButton("+1", Modifier.weight(1f)) { vm.shiftKey(1) }
                    SmallButton("+12", Modifier.weight(1f)) { vm.shiftKey(12) }
                }
                Button(onClick = { vm.toggleTone() }, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                    Text(if (st.tonePlaying) "Zatrzymaj dźwięk" else "Odtwórz dźwięk wzorcowy", fontSize = 17.sp, maxLines = 1)
                }
                Text("Głośność", color = TextDim, fontSize = 12.sp)
                Slider(value = st.toneVolume, onValueChange = { vm.setToneVolume(it) }, valueRange = 0f..1f)
                if (unison) {
                    Text("W trybie unisonu gra wybrany alikwot.", color = TextDim, fontSize = 12.sp, maxLines = 2)
                }
            }
        )
    }
}

/* ------------------------------------------------------------------------------------------
 * 6. Temperacja i A4
 * ---------------------------------------------------------------------------------------- */

private fun temperamentDescription(name: String): String = when (name) {
    "Równomierna" -> "Wszystkie półtony jednakowe. Standard dla fortepianów."
    "Werckmeister III" -> "Historyczna: cztery kwinty zwężone o 1/4 komatu pitagorejskiego, reszta czysta."
    "Vallotti" -> "Historyczna: sześć kwint (F–C–G–D–A–E–B) zwężonych o 1/6 komatu pitagorejskiego."
    "Średniotonowa 1/4" -> "Czyste tercje wielkie, kwinta wilcza G#–D#. Tylko do muzyki w bliskich tonacjach."
    else -> ""
}

private val pitchClassNames = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

@Composable
fun TemperScreen(st: TuningUiState, vm: TuningViewModel) {
    ToolFrame(
        st, vm,
        title = "Temperacja i wysokość A4",
        hint = "Temperacja ustala dźwięki oktawy C4–B4, a od niej budowana jest cała krzywa. " +
            "Wartość A4 jest zawsze dokładnie taka, jak ustawisz.",
        showKeyboard = false
    ) {
        Split(
            chart = {
                SectionCard("Wysokość odniesienia A4: ${fmt(st.a4, 1)} Hz") {
                    Slider(
                        value = st.a4.toFloat(),
                        onValueChange = { vm.setA4(Math.round(it * 10) / 10.0) },
                        valueRange = 415f..466f
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("−0,1", Modifier.weight(1f)) { vm.setA4(max(415.0, Math.round((st.a4 - 0.1) * 10) / 10.0)) }
                        for (preset in listOf(440.0, 442.0, 443.0)) {
                            FilterChip(
                                selected = abs(st.a4 - preset) < 0.05,
                                onClick = { vm.setA4(preset) },
                                label = { Text(fmt(preset, 0), fontSize = 13.sp) }
                            )
                        }
                        SmallButton("+0,1", Modifier.weight(1f)) { vm.setA4(min(466.0, Math.round((st.a4 + 0.1) * 10) / 10.0)) }
                    }
                }
                Text("Odchylenie od równomiernej (ct, względem A)", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                TemperamentBars(st.temperament, Modifier.fillMaxWidth().weight(1f))
            },
            controls = {
                for (t in vm.availableTemperaments) {
                    val selected = st.temperament.name == t.name
                    Column(
                        Modifier.fillMaxWidth()
                            .background(if (selected) PanelHigh else Panel, RoundedCornerShape(10.dp))
                            .clickable { vm.setTemperament(t) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            t.name, color = if (selected) Accent else TextMain,
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                        )
                        Text(temperamentDescription(t.name), color = TextDim, fontSize = 11.sp, maxLines = 2)
                    }
                }
            }
        )
    }
}

@Composable
private fun TemperamentBars(temperament: Temperament, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val small = TextStyle(color = TextDim, fontSize = 10.sp)
    val offsets = (0 until 12).map { temperament.offsetFromEqualAnchoredAtA(it) }
    val limit = max(10.0, ceil(offsets.maxOf { abs(it) } / 5.0) * 5.0)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(Panel, size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        val top = 14.dp.toPx()
        val bottom = 18.dp.toPx()
        val zeroY = top + (h - top - bottom) / 2f
        val half = (h - top - bottom) / 2f
        drawLine(TextDim.copy(alpha = 0.7f), Offset(0f, zeroY), Offset(w, zeroY), strokeWidth = 1.dp.toPx())
        val slot = w / 12f
        for ((i, v) in offsets.withIndex()) {
            val bh = (v / limit * half).toFloat()
            val x = i * slot + slot * 0.2f
            drawRoundRect(
                if (v >= 0) Accent else Warm,
                Offset(x, if (bh >= 0) zeroY - bh else zeroY), Size(slot * 0.6f, abs(bh)),
                CornerRadius(3.dp.toPx())
            )
            val name = measurer.measure(pitchClassNames[i], small)
            drawText(name, topLeft = Offset(i * slot + (slot - name.size.width) / 2f, h - bottom + 2.dp.toPx()))
            val num = measurer.measure(fmt(v, 0, true), small)
            val ny = if (bh >= 0) zeroY - bh - num.size.height - 1.dp.toPx() else zeroY + abs(bh) + 1.dp.toPx()
            drawText(num, topLeft = Offset(i * slot + (slot - num.size.width) / 2f, ny.coerceIn(0f, h - bottom - num.size.height)))
        }
    }
}
