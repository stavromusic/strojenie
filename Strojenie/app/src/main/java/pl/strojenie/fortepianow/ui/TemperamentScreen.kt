package pl.strojenie.fortepianow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import pl.strojenie.fortepianow.engine.BCurve
import pl.strojenie.fortepianow.engine.Quality
import pl.strojenie.fortepianow.engine.TemperamentPlan
import pl.strojenie.fortepianow.engine.TemperamentPlan.Kind
import pl.strojenie.fortepianow.engine.TuningCurve

private val PL = Locale("pl", "PL")

/** Krok przewodnika: dźwięk do nastawienia, dźwięk odniesienia, rodzaj interwału i zadane dudnienia. */
private class GuideStep(val tune: Int, val ref: Int, val kind: Kind?, val beats: Double, val octaveQ: Int = 0)

private fun kindLabel(s: GuideStep): String = when (s.kind) {
    Kind.FOURTH_WIDE -> "kwarta większa"
    Kind.FIFTH_NARROW -> "kwinta mniejsza"
    Kind.THIRD_WIDE -> "tercja większa"
    null -> "oktawa ${2 * s.octaveQ}:${s.octaveQ}"
}

private fun hz(v: Double) = String.format(PL, "%.2f Hz", v)
private fun bt(v: Double) = String.format(PL, "%.2f", v)

/**
 * Przewodnik po temperacji F3-E4: kolejne kroki z wykresu ("Tuning graph" i "Big 3rd's"),
 * dźwięk do nastawienia, interwał, zadane dudnienia i dudnienia zmierzone na żywo.
 */
@Composable
fun TemperamentScreen(st: TunerState, vm: TunerViewModel, onBack: () -> Unit) {
    val pal = LocalPalette.current
    BackHandler(onBack = onBack)
    // Wychodząc z przewodnika, wyłączamy trenera dudnień.
    DisposableEffect(Unit) { onDispose { vm.stopTrainer() } }

    val measured = st.measuredB
    val bFit = remember(measured) { BCurve.fit(measured) }
    fun bOf(m: Int) = measured[m] ?: bFit.b(m)
    val plan = remember(measured, st.a4) { TemperamentPlan.compute(st.a4) { bOf(it) } }
    val tuning = remember(measured, st.a4, st.octaveRule, st.octaveAuto) {
        TuningCurve.build(st.a4, measured, st.octaveRule, st.octaveAuto)
    }
    val e3q = remember(measured, st.octaveRule, st.octaveAuto) {
        (if (st.octaveAuto) TuningCurve.autoQ(measured)[52 - 21] else st.octaveRule.toRule().q(52)).coerceAtLeast(1)
    }
    val steps = remember(e3q) {
        TemperamentPlan.STEPS.filter { it.tune != null }.map {
            GuideStep(it.tune!!, if (it.tune == it.upper) it.lower else it.upper, it.kind, it.beats)
        } + GuideStep(52, 64, null, 0.0, e3q)
    }
    var idx by remember { mutableIntStateOf(0) }
    // Trener dudnień: suwak dudnień (/s), domyślnie wartość zadana kroku.
    var trainBeat by remember(idx) { mutableFloatStateOf(0f) }
    val onChecks = idx == steps.size          // ostatnia strona: kontrola ciągu tercji wielkich
    val step = steps[idx.coerceAtMost(steps.size - 1)]
    /** Cel dźwięku wg temperacji (Hz); dla E3 z krzywej strojenia (oktawa wg reguły). */
    fun planHz(m: Int): Double = if (m in TemperamentPlan.FIRST..TemperamentPlan.LAST) plan[m - TemperamentPlan.FIRST] else tuning.targetHz(m)

    // Ton trenera: alikwot dźwięku odniesienia, który w tym interwale dudni z alikwotem nastawianego dźwięku
    // (kwarta 4:3: 4. alikwot dolnego; kwinta 3:2: 2. alikwot górnego; oktawa q:2q: q-ty alikwot odniesienia),
    // z nieharmonicznością B tej struny. Drugi ton jest o wybrane dudnienia wyżej.
    val refN = when (step.kind) { Kind.FOURTH_WIDE -> 4; Kind.FIFTH_NARROW -> 2; else -> step.octaveQ.coerceAtLeast(1) }
    val trainBase = (st.f0Seen[step.ref] ?: planHz(step.ref)) * refN * sqrt(1.0 + bOf(step.ref) * refN * refN)
    LaunchedEffect(idx) {
        trainBeat = (if (step.beats > 0.0) step.beats else 6.5).toFloat()
        if (st.trainer) vm.setTrainer(trainBase, trainBeat.toDouble())
    }
    // Zagranie dźwięku odniesienia poprawia jego częstotliwość: ton trenera podąża za nią (suwak zostaje).
    LaunchedEffect(Math.round(trainBase)) { if (st.trainer) vm.setTrainer(trainBase, trainBeat.toDouble()) }


    // Pomiar na żywo dźwięku nastawianego w tym kroku.
    val r = st.reading
    val live: Double? = if (r != null && r.quality == Quality.GOOD && r.midi == step.tune)
        vm.targetFor(step.tune) * 2.0.pow(r.cents / 1200.0) else null
    // Dźwięk odniesienia: ostatnio zmierzony, a gdy go nie grano, wartość z planu.
    fun freqOf(m: Int): Double = if (m == step.tune && live != null) live else st.f0Seen[m] ?: planHz(m)

    fun beatOf(s: GuideStep, fTune: Double): Double {
        val fRef = st.f0Seen[s.ref] ?: planHz(s.ref)
        return if (s.kind == null) {
            val q = s.octaveQ; val p = 2 * q
            abs(q * fRef * sqrt(1 + bOf(s.ref) * q * q) - p * fTune * sqrt(1 + bOf(s.tune) * p * p))
        } else {
            val lowerIsTune = s.tune < s.ref
            val fl = if (lowerIsTune) fTune else fRef
            val fu = if (lowerIsTune) fRef else fTune
            val lo = minOf(s.tune, s.ref); val up = maxOf(s.tune, s.ref)
            TemperamentPlan.beat(s.kind, fl, bOf(lo), fu, bOf(up))
        }
    }

    val target = planHz(step.tune)
    val beatNow = live?.let { beatOf(step, it) }
    val diff = beatNow?.let { it - step.beats }
    val ok = diff != null && abs(diff) <= 0.05
    val green = Color(0xFF4FA36B)
    val cents = live?.let { 1200.0 * ln(it / target) / ln(2.0) }

    // Dźwięki już nastawione w krokach 0..idx oraz A3; tercje kontrolne nowo dostępne w tym kroku.
    val tunedNow = remember(idx) { (steps.take(idx + 1).map { it.tune } + 57).toSet() }
    val tunedBefore = remember(idx) { (steps.take(idx).map { it.tune } + 57).toSet() }
    val thirds = TemperamentPlan.THIRDS.filter {
        it.lower in tunedNow && it.upper in tunedNow && !(it.lower in tunedBefore && it.upper in tunedBefore)
    }

    // Strona kontrolna: wszystkie tercje wielkie F3-A3 ... C#4-F4 i przyrosty dudnień między kolejnymi.
    class CheckRow(val name: String, val target: Double, val got: Double, val seen: Boolean)
    val rows = TemperamentPlan.THIRDS.map { t ->
        val seen = st.f0Seen[t.lower] != null && st.f0Seen[t.upper] != null
        val fl = st.f0Seen[t.lower] ?: planHz(t.lower)
        val fu = st.f0Seen[t.upper] ?: planHz(t.upper)
        CheckRow("${noteLabel(t.lower)} – ${noteLabel(t.upper)}", t.beats,
            TemperamentPlan.beat(t.kind, fl, bOf(t.lower), fu, bOf(t.upper)), seen)
    }
    val deltas = rows.zipWithNext { a, b -> b.got - a.got }
    val meanDelta = if (deltas.isEmpty()) 0.0 else deltas.average()

    Column(Modifier.fillMaxSize().background(pal.bg)) {
        Box(
            Modifier.fillMaxWidth().background(pal.bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(IconType.BACK, active = false, onClick = onBack)
                Text("${idx + 1}/${steps.size + 1}", color = pal.dim, fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp).weight(1f))
                Nav("‹", idx > 0) { idx-- }
                Spacer(Modifier.size(8.dp))
                Nav("›", idx < steps.size) { idx++ }
            }
        }

        if (onChecks) Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            rows.forEachIndexed { i, row ->
                val d = if (i > 0) deltas[i - 1] else null
                val bothSeen = i > 0 && row.seen && rows[i - 1].seen
                val uneven = d != null && bothSeen && abs(d - meanDelta) > 0.35
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.name, color = pal.text, fontSize = 18.sp, modifier = Modifier.weight(1.3f))
                    Text(bt(row.target), color = pal.dim, fontSize = 18.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.7f))
                    Text(
                        bt(row.got),
                        color = if (!row.seen) pal.dim.copy(alpha = 0.6f) else if (abs(row.got - row.target) <= 0.3) green else pal.needle,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(0.8f)
                    )
                    Text(
                        if (d != null) String.format(PL, "%+.2f", d) else "",
                        color = if (uneven) pal.needle else pal.dim, fontSize = 16.sp, textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.8f)
                    )
                }
            }
        } else Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(noteLabel(step.tune), color = pal.accent, fontSize = 56.sp, fontWeight = FontWeight.Bold)
            Text(hz(target), color = pal.text, fontSize = 24.sp)
            Text(
                "${noteLabel(minOf(step.tune, step.ref))} – ${noteLabel(maxOf(step.tune, step.ref))}  ${kindLabel(step)}",
                color = pal.dim, fontSize = 18.sp, textAlign = TextAlign.Center
            )
            Text(
                if (step.kind == null) "0 /s" else "${bt(step.beats)} /s",
                color = pal.text, fontSize = 36.sp, fontWeight = FontWeight.Bold
            )

            // Dudnienia zmierzone i wskaźnik różnicy względem zadanych (±1 /s).
            Text(
                if (beatNow != null) String.format(PL, "%.2f /s", beatNow) else "– /s",
                color = if (beatNow == null) pal.dim else if (ok) green else pal.needle,
                fontSize = 30.sp, fontWeight = FontWeight.Bold
            )
            Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                val w = size.width; val h = size.height
                drawLine(pal.line, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
                for (k in -4..4) {
                    val x = floor(w / 2f + k * (w / 2f) / 4f) + 0.5f
                    drawLine(pal.line, Offset(x, h * 0.3f), Offset(x, h * 0.7f), 1f)
                }
                val cx = floor(w / 2f) + 1f
                drawLine(pal.red, Offset(cx, 0f), Offset(cx, h), 2f)
                if (diff != null) {
                    val x = floor(w / 2f + (diff.coerceIn(-1.0, 1.0) * (w / 2f)).toFloat()) + 0.5f
                    drawLine(if (ok) green else pal.needle, Offset(x, 2f), Offset(x, h - 2f), 4f)
                }
            }
            Text(
                if (cents != null) String.format(PL, "%+.1f ¢", cents) else "– ¢",
                color = if (cents == null) pal.dim else pal.text, fontSize = 22.sp
            )

            // Trener dudnień: dwa czyste tony o różnicy równej wybranym dudnieniom.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Nav(if (st.trainer) "■" else "▶", true) {
                    if (st.trainer) vm.stopTrainer() else vm.startTrainer(trainBase, trainBeat.toDouble())
                }
                Slider(
                    value = trainBeat,
                    onValueChange = {
                        trainBeat = (Math.round(it * 20.0) / 20.0).toFloat()
                        vm.setTrainer(trainBase, trainBeat.toDouble())
                    },
                    valueRange = 0.5f..12f,
                    colors = SliderDefaults.colors(
                        thumbColor = pal.accent, activeTrackColor = pal.accent, inactiveTrackColor = pal.pill
                    ),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                Text(String.format(PL, "%.2f", trainBeat), color = pal.text, fontSize = 20.sp)
            }

            // Tercje kontrolne dostępne dopiero w tym kroku.
            for (t in thirds) {
                val fl = st.f0Seen[t.lower] ?: planHz(t.lower)
                val fu = st.f0Seen[t.upper] ?: planHz(t.upper)
                val got = TemperamentPlan.beat(t.kind, fl, bOf(t.lower), fu, bOf(t.upper))
                Text(
                    "${noteLabel(t.lower)} – ${noteLabel(t.upper)}   ${bt(t.beats)} /s   (${bt(got)})",
                    color = if (abs(got - t.beats) <= 0.3) green else pal.dim, fontSize = 18.sp
                )
            }
        }
    }
}

@Composable
private fun Nav(label: String, enabled: Boolean, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Box(
        Modifier.size(44.dp).background(pal.pill, RoundedCornerShape(22.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (enabled) pal.accent else pal.dim.copy(alpha = 0.4f), fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
}
