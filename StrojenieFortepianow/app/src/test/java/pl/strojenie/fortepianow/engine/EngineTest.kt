package pl.strojenie.fortepianow.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Testy na sygnałach syntetycznych (src/test). Tolerancje wzięte z wyników walidacji
 * algorytmów na kopii w Pythonie: czysty ton - błąd < 0,06 ct, struna z B - błąd f0 < 0,11 ct.
 */
class EngineTest {

    private val sr = 44100.0
    private val n = 1 shl 16

    private fun sine(f: Double) = DoubleArray(n) { sin(2 * PI * f * it / sr) }

    private fun string(f0: Double, b: Double, partials: Int = 16, noise: Double = 0.002, seed: Long = 1): DoubleArray {
        val rnd = Random(seed)
        val x = DoubleArray(n)
        for (k in 1..partials) {
            val f = k * f0 * sqrt(1 + b * k * k)
            val phase = rnd.nextDouble() * 2 * PI
            for (i in 0 until n) x[i] += sin(2 * PI * f * i / sr + phase) / k
        }
        for (i in 0 until n) x[i] += noise * rnd.nextGaussian()
        return x
    }

    @Test fun cents_basic() {
        assertEquals(0.0, Pitch.cents(440.0, 440.0), 1e-9)
        assertEquals(1200.0, Pitch.cents(880.0, 440.0), 1e-9)
        assertEquals(440.0, Pitch.midiToHz(69), 1e-9)
        assertEquals("A4", Pitch.noteName(69))
    }

    @Test fun pure_tone_pitch_accuracy() {
        for (f in listOf(110.0, 440.0, 1000.3, 3000.0)) {
            val p = Spectrum.from(sine(f), sr).peak(f * 0.9, f * 1.1)
            assertNotNull(p)
            assertEquals("f=$f", 0.0, Pitch.cents(p!!.freq, f), 0.2)
        }
    }

    @Test fun inharmonic_string_f0_and_B() {
        val cases = listOf(55.0 to 4e-4, 110.0 to 3e-4, 220.0 to 2e-4, 440.0 to 1.2e-4, 880.0 to 2e-4)
        for ((f0, b) in cases) {
            val spec = Spectrum.from(string(f0, b), sr)
            val a = InharmonicityAnalyzer.analyze(spec, f0 * 1.01)
            assertNotNull("f0=$f0", a)
            assertEquals("f0=$f0", 0.0, Pitch.cents(a!!.f0, f0), 0.3)
            assertEquals("B f0=$f0", b, a.inharmonicityB, b * 0.10)
            assertTrue(a.partials.size >= 8)
        }
    }

    @Test fun noise_only_gives_no_pitch() {
        val rnd = Random(7)
        val x = DoubleArray(n) { 0.05 * rnd.nextGaussian() }
        assertTrue(InharmonicityAnalyzer.analyze(Spectrum.from(x, sr), 440.0) == null)
    }

    @Test fun smoother_rejects_outlier() {
        val s = ReadingSmoother(5)
        listOf(0.2, 0.3, 0.2, 0.3).forEach { s.add(it) }
        assertEquals(0.3, s.add(25.0), 0.11)   // pojedynczy skok nie przesuwa mediany
    }

    @Test fun octave_has_no_beats_without_inharmonicity() {
        assertEquals(0.0, Beats.partialBeat(220.0, 0.0, 2, 440.0, 0.0, 1), 1e-9)
    }

    @Test fun curve_anchored_at_a4_and_stretches_outward() {
        val c = StretchCurve.build(a4 = 440.0)
        assertEquals(440.0, c.targetHz(69), 1e-9)
        assertTrue("bas poniżej równomiernej", c.stretchCents(21) < -10.0)
        assertTrue("skrajna góra powyżej równomiernej", c.stretchCents(108) > 0.0)
        assertTrue(c.stretchCents(21) < c.stretchCents(36))
        assertEquals(0.0, c.stretchCents(60), 1e-9)
    }

    @Test fun curve_follows_a4_reference() {
        assertEquals(442.0, StretchCurve.build(a4 = 442.0).targetHz(69), 1e-9)
    }

    @Test fun werckmeister_keeps_a4_exact() {
        val c = StretchCurve.build(a4 = 440.0, temperament = Temperament.WERCKMEISTER_III)
        assertEquals(440.0, c.targetHz(69), 1e-9)
    }

    @Test fun manual_override_shifts_target() {
        val base = StretchCurve.build()
        val moved = base.withOverride(60, 2.0)
        assertEquals(2.0, Pitch.cents(moved.targetHz(60), base.targetHz(60)), 1e-9)
        assertEquals(base.targetHz(61), moved.targetHz(61), 1e-9)
    }

    @Test fun b_profile_interpolates_in_log_scale() {
        val p = BProfile(mapOf(40 to 1e-4, 60 to 1e-3))
        assertEquals(1e-4, p.b(30), 1e-12)               // poza zakresem: wartość skrajna
        assertEquals(sqrt(1e-4 * 1e-3), p.b(50), 1e-9)   // środek = średnia geometryczna
    }

    @Test fun map_codec_roundtrip_and_corruption() {
        val m = mapOf(60 to 1.2e-4, 72 to 3.4e-4)
        assertEquals(m, MapCodec.decode(MapCodec.encode(m)))
        assertEquals(mapOf(60 to 1.0), MapCodec.decode("60:1.0;śmieci;x:y;61:NaN"))
        assertTrue(MapCodec.decode("").isEmpty())
    }

    /* ---------- Unison / dudnienia ---------- */

    /** Nuta z chóru strun (przesunięcia w Hz), z ciszą przed atakiem, uderzeniem młoteczka i zanikiem. */
    private fun chorusNote(
        offsets: List<Double>, seed: Long, decay: Double = 2.5,
        pre: Double = 0.6, seconds: Double = 4.0, f: Double = 440.0
    ): DoubleArray {
        val rnd = Random(seed)
        val len = (seconds * sr).toInt()
        val phases = offsets.map { rnd.nextDouble() * 2 * PI }
        val x = DoubleArray(len)
        for (i in 0 until len) {
            val t = i / sr
            val env = if (t >= pre) exp(-(t - pre) / decay) else 0.0
            var sum = 0.0
            for ((j, o) in offsets.withIndex()) sum += sin(2 * PI * (f + o) * t + phases[j])
            x[i] = env * sum + 0.003 * rnd.nextGaussian()
            if (t >= pre && t < pre + 0.04) x[i] += 0.4 * rnd.nextGaussian()
        }
        return x
    }

    @Test fun unison_single_string_is_not_beating() {
        for (seed in 1L..3L) {
            val o = UnisonAnalyzer.analyze(chorusNote(listOf(0.0), seed), sr, 440.0)
            assertEquals(UnisonStatus.OK, o.status)
            assertTrue("głębokość ${o.result!!.modulationDepth}", !o.result!!.beating)
            assertTrue(o.result!!.modulationDepth < 0.15)
        }
    }

    @Test fun unison_two_strings_beat_rate_and_signed_lines() {
        for (seed in 1L..3L) {
            val o = UnisonAnalyzer.analyze(chorusNote(listOf(0.0, 0.8), seed), sr, 440.0)
            assertEquals(UnisonStatus.OK, o.status)
            val r = o.result!!
            assertTrue(r.beating)
            assertTrue(r.beatReliable)
            assertEquals(0.8, r.beatHz, 0.06)
            assertEquals(2, r.lines.size)
            assertEquals(0.0, r.lines[0].offsetHz, 0.06)
            assertEquals(0.8, r.lines[1].offsetHz, 0.06)
        }
    }

    @Test fun unison_offsets_follow_center_frequency_sign() {
        // Ten sam sygnał analizowany względem celu 441 Hz: obie struny leżą PONIŻEJ celu.
        val o = UnisonAnalyzer.analyze(chorusNote(listOf(0.0, 0.8), 2), sr, 441.0)
        val lines = o.result!!.lines
        assertEquals(2, lines.size)
        assertEquals(-1.0, lines[0].offsetHz, 0.06)
        assertEquals(-0.2, lines[1].offsetHz, 0.06)
        assertTrue(o.result!!.lineCents(lines[0]) < 0)
    }

    @Test fun unison_three_strings_resolved() {
        val o = UnisonAnalyzer.analyze(chorusNote(listOf(0.0, 0.8, -0.8), 1), sr, 440.0)
        val lines = o.result!!.lines
        assertEquals(3, lines.size)
        assertEquals(-0.8, lines[0].offsetHz, 0.1)
        assertEquals(0.0, lines[1].offsetHz, 0.1)
        assertEquals(0.8, lines[2].offsetHz, 0.1)
    }

    @Test fun unison_silence_and_late_onset_are_rejected() {
        val rnd = Random(5)
        val silence = DoubleArray((4 * sr).toInt()) { 0.003 * rnd.nextGaussian() }
        assertEquals(UnisonStatus.NO_SIGNAL, UnisonAnalyzer.analyze(silence, sr, 440.0).status)
        val late = chorusNote(listOf(0.0, 0.8), 1, pre = 3.7)
        assertEquals(UnisonStatus.TOO_SHORT, UnisonAnalyzer.analyze(late, sr, 440.0).status)
    }

    /* ---------- Dźwięk wzorcowy ---------- */

    @Test fun tone_synth_is_accurate_and_click_free() {
        val s = ToneSynth(sr); s.targetGain = 0.4
        val head = DoubleArray(3000); s.render(head)
        val ceiling = 0.4 * 2 * PI * 440.0 / sr          // największy skok czystej sinusoidy
        var maxStep = 0.0
        for (i in 1 until head.size) maxStep = maxOf(maxStep, kotlin.math.abs(head[i] - head[i - 1]))
        assertTrue("skok $maxStep > $ceiling", maxStep <= ceiling * 1.05)

        s.render(DoubleArray(8000))
        val x = DoubleArray(n); s.render(x)
        val p = Spectrum.from(x, sr).peak(400.0, 480.0)
        assertNotNull(p)
        assertEquals(0.0, Pitch.cents(p!!.freq, 440.0), 0.2)
    }

    @Test fun tone_synth_frequency_switch_is_phase_continuous() {
        val s = ToneSynth(sr); s.targetGain = 0.4; s.render(DoubleArray(8000))
        val a = DoubleArray(500); s.render(a)
        s.frequency = Pitch.midiToHz(70)
        val b = DoubleArray(500); s.render(b)
        val ceiling = 0.4 * 2 * PI * 470.0 / sr
        assertTrue(kotlin.math.abs(b[0] - a.last()) <= ceiling * 1.05)
    }

    @Test fun tone_synth_fades_to_silence() {
        val s = ToneSynth(sr); s.targetGain = 0.4; s.render(DoubleArray(5000))
        assertTrue(!s.isSilent)
        s.targetGain = 0.0; s.render(DoubleArray((0.2 * sr).toInt()))
        assertTrue(s.isSilent)
    }

    /* ---------- Podniesienie stroju ---------- */

    @Test fun raise_wide_search_recovers_detuned_string() {
        val trueF0 = 440.0 * Math.pow(2.0, 40.0 / 1200.0)       // struna 40 ct powyżej celu
        val spec = Spectrum.from(string(trueF0, 1.2e-4), sr)
        // Wąskie okno (±20 ct) nie obejmuje alikwotów - to powód, dla którego okno trzeba poszerzyć.
        assertTrue(InharmonicityAnalyzer.analyze(spec, 440.0, searchCents = 20.0) == null)
        val wide = InharmonicityAnalyzer.analyze(spec, 440.0, searchCents = 60.0)
        assertNotNull(wide)
        assertEquals(0.0, Pitch.cents(wide!!.f0, trueF0), 0.3)
    }

    @Test fun raise_deviation_interpolation() {
        val plan = PitchRaisePlan(mapOf(40 to -30.0, 80 to -10.0))
        assertEquals(-30.0, plan.deviation(30), 1e-9)    // poniżej zakresu: wartość skrajna
        assertEquals(-20.0, plan.deviation(60), 1e-9)    // środek
        assertEquals(-10.0, plan.deviation(100), 1e-9)   // powyżej zakresu
        assertEquals(0.0, PitchRaisePlan(emptyMap()).deviation(60), 1e-9)
    }

    @Test fun raise_needs_raise_rules() {
        assertTrue(PitchRaisePlan(mapOf(40 to -25.0, 60 to -25.0, 80 to -25.0)).needsRaise)
        assertTrue(!PitchRaisePlan(mapOf(40 to -3.0, 60 to -3.0, 80 to -3.0)).needsRaise)
        assertTrue(!PitchRaisePlan(mapOf(40 to -25.0, 80 to -25.0)).needsRaise)   // za mało pomiarów
        assertTrue(PitchRaisePlan(mapOf(40 to 20.0, 60 to 20.0, 80 to 20.0)).needsRaise)  // za wysoko też
    }

    @Test fun raise_overpull_sign_factor_and_limit() {
        val flat = PitchRaisePlan(mapOf(60 to -20.0))            // 20 ct za nisko
        assertEquals(6.0, flat.overpullCents(60), 1e-9)          // 30% z 20 ct, celuj wyżej
        val veryFlat = PitchRaisePlan(mapOf(60 to -100.0))
        assertEquals(15.0, veryFlat.overpullCents(60), 1e-9)     // ograniczenie
        val sharp = PitchRaisePlan(mapOf(60 to 20.0))            // za wysoko: nadmiar w dół
        assertEquals(-6.0, sharp.overpullCents(60), 1e-9)
        val custom = PitchRaisePlan(mapOf(60 to -20.0), PitchRaiseSettings(overpullFactor = 0.5))
        assertEquals(10.0, custom.overpullCents(60), 1e-9)
        val hz = flat.coarseTargetHz(60, 261.6256)
        assertEquals(6.0, Pitch.cents(hz, 261.6256), 1e-6)
    }

    /* ---------- Dokładność krzywej i kontrola jakości B ---------- */

    private fun stringPerturbed(f0: Double, b: Double, perturbCents: Map<Int, Double>, seed: Long = 1): DoubleArray {
        val rnd = Random(seed)
        val x = DoubleArray(n)
        for (k in 1..16) {
            val f = k * f0 * sqrt(1 + b * k * k) * Math.pow(2.0, (perturbCents[k] ?: 0.0) / 1200.0)
            val phase = rnd.nextDouble() * 2 * PI
            for (i in 0 until n) x[i] += sin(2 * PI * f * i / sr + phase) / k
        }
        for (i in 0 until n) x[i] += 0.002 * rnd.nextGaussian()
        return x
    }

    @Test fun clean_strings_are_not_trimmed() {
        for (f0 in listOf(55.0, 220.0, 880.0)) {
            val a = InharmonicityAnalyzer.analyze(Spectrum.from(string(f0, 2e-4), sr), f0 * 1.005)
            assertNotNull(a)
            assertEquals("f0=$f0", 0, a!!.droppedPartials)
            assertTrue(a.residualCents < 0.5)
        }
    }

    @Test fun disturbed_partial_is_dropped_and_pitch_stays_accurate() {
        // Alikwot nr 5 przesunięty o +6 ct (jak przy dudnieniach strun chóru).
        val a = InharmonicityAnalyzer.analyze(
            Spectrum.from(stringPerturbed(440.0, 1.2e-4, mapOf(5 to 6.0)), sr), 440.0 * 1.005
        )
        assertNotNull(a)
        assertTrue("odrzucone: ${a!!.droppedPartials}", a.droppedPartials >= 1)
        assertEquals(0.0, Pitch.cents(a.f0, 440.0), 0.15)
    }

    @Test fun stable_b_collector_requires_consistent_readings() {
        val c = StableBCollector()
        assertTrue(c.add(440.0, 1.0e-4, 0.3) == null)
        assertTrue(c.add(440.0, 1.02e-4, 0.3) == null)
        assertTrue(c.add(440.0, 0.99e-4, 0.3) == null)
        val b = c.add(440.0, 1.01e-4, 0.3)
        assertNotNull(b)
        assertEquals(1.005e-4, b!!, 0.02e-4)
        // Po zapisie bufor jest pusty: potrzebne świeże odczyty.
        assertTrue(c.add(440.0, 1.0e-4, 0.3) == null)
    }

    @Test fun stable_b_collector_rejects_unstable_or_poor_fits() {
        val jumpy = StableBCollector()
        listOf(1.0e-4, 1.6e-4, 1.0e-4, 1.6e-4).forEach { assertTrue(jumpy.add(440.0, it, 0.3) == null) }
        val detuned = StableBCollector()
        listOf(440.0, 441.0, 440.0, 441.0).forEach { assertTrue(detuned.add(it, 1.0e-4, 0.3) == null) }  // ~4 ct rozrzutu
        val poor = StableBCollector()
        repeat(6) { assertTrue(poor.add(440.0, 1.0e-4, 3.0) == null) }                                  // reszta > 2,5 ct
    }

    private fun typicalB(midi: Int): Double = when {
        midi < 48 -> 2.5e-4 * kotlin.math.exp(-(midi - 21) * 0.03)
        midi < 60 -> 1.2e-4
        else -> 1.2e-4 * kotlin.math.exp((midi - 60) * kotlin.math.ln(1e-2 / 1.2e-4) / 48)
    }

    @Test fun outlier_detector_flags_gross_errors_only() {
        val clean = (21..108).associateWith { typicalB(it) }
        assertTrue(BOutlierDetector.find(clean).isEmpty())
        val corrupted = clean.toMutableMap(); corrupted[65] = corrupted.getValue(65) * 2.0
        assertEquals(listOf(65), BOutlierDetector.find(corrupted).map { it.midi })
        // Naturalny skok B (x1,8) na przejściu strun owijanych nie jest oznaczany.
        val stepped = (21..108).associateWith { if (it < 30) 1.8e-4 else 1.0e-4 }
        assertTrue(BOutlierDetector.find(stepped).isEmpty())
    }

    @Test fun curve_from_all_measured_keys_is_consistent_and_increasing() {
        val profile = BProfile((21..108).associateWith { typicalB(it) })
        val c = StretchCurve.build(profile = profile)
        for (m in 21..107) assertTrue("rosnąca przy $m", c.targetHz(m + 1) > c.targetHz(m))
        // Dopasowane alikwoty sąsiednich oktaw muszą się pokrywać (konstrukcja krzywej).
        for (m in 21..96) {
            val q = StretchCurve.DEFAULT_RULE.q(m); val p = 2 * q
            val lower = p * c.targetHz(m) * sqrt(1 + profile.b(m) * p * p)
            val upper = q * c.targetHz(m + 12) * sqrt(1 + profile.b(m + 12) * q * q)
            assertEquals("oktawa od $m", 0.0, Pitch.cents(lower, upper), 1e-6)
        }
    }

    @Test fun curve_tolerates_five_percent_noise_in_b() {
        val rnd = Random(1)
        val truth = StretchCurve.build(profile = BProfile((21..108).associateWith { typicalB(it) }))
        val noisy = StretchCurve.build(
            profile = BProfile((21..108).associateWith { typicalB(it) * kotlin.math.exp(0.05 * rnd.nextGaussian()) })
        )
        var worst = 0.0
        for (m in 21..108) worst = maxOf(worst, kotlin.math.abs(Pitch.cents(noisy.targetHz(m), truth.targetHz(m))))
        assertTrue("największy błąd $worst ct", worst < 3.0)   // symulacja: 95. percentyl ok. 1,3 ct
    }

    /* ---------- Reguły zgrywania oktaw ---------- */

    private val typicalProfile get() = BProfile((21..108).associateWith { typicalB(it) })

    @Test fun octave_rule_settings_encode_parse_and_defaults() {
        val r = OctaveRuleSettings(4, 3, 2, 1)
        assertEquals(r, OctaveRuleSettings.parse(r.encode()))
        assertEquals("8:4 / 6:3 / 4:2 / 2:1", r.describe())
        // Uszkodzone zapisy nie rzucają wyjątku, tylko dają ustawienia domyślne.
        for (bad in listOf("", "1,2,3", "1,2,3,9", "a,b,c,d", "0,1,1,1", "1,1,1,1,1")) {
            assertEquals("zapis '$bad'", OctaveRuleSettings.DEFAULT, OctaveRuleSettings.parse(bad))
        }
        // Domyślne ustawienia dają dokładnie tę samą regułę co wcześniejsza reguła domyślna.
        for (lower in 21..107) {
            assertEquals(StretchCurve.DEFAULT_RULE.q(lower), OctaveRuleSettings.DEFAULT.toRule().q(lower))
        }
    }

    @Test fun treble_rule_controls_top_stretch_monotonically() {
        // Wartości z symulacji (profil "typowe B"): góra 2:1 +4,1; 4:2 +15,7; 6:3 +33,8; 8:4 +56,7 ct przy C8.
        val expected = listOf(4.1, 15.7, 33.8, 56.7)
        var previous = -1e9
        for (q in 1..4) {
            val c = StretchCurve.build(profile = typicalProfile, rule = OctaveRuleSettings(3, 2, 1, q).toRule())
            val top = c.stretchCents(108)
            assertEquals("q=$q", expected[q - 1], top, 0.1)
            assertTrue(top > previous)
            previous = top
        }
    }

    @Test fun every_rule_combination_gives_increasing_curve() {
        for (a in 1..4) for (b in 1..4) for (c in 1..4) for (d in 1..4) {
            val curve = StretchCurve.build(profile = typicalProfile, rule = OctaveRuleSettings(a, b, c, d).toRule())
            for (m in 21..107) assertTrue("[$a,$b,$c,$d] przy $m", curve.targetHz(m + 1) > curve.targetHz(m))
        }
    }

    @Test fun custom_rules_keep_octave_partials_matched() {
        val settings = OctaveRuleSettings(4, 3, 2, 3)
        val profile = typicalProfile
        val curve = StretchCurve.build(profile = profile, rule = settings.toRule())
        for (m in 21..96) {
            val q = settings.toRule().q(m); val p = 2 * q
            val lower = p * curve.targetHz(m) * sqrt(1 + profile.b(m) * p * p)
            val upper = q * curve.targetHz(m + 12) * sqrt(1 + profile.b(m + 12) * q * q)
            assertEquals("oktawa od $m", 0.0, Pitch.cents(lower, upper), 1e-6)
        }
    }

    @Test fun stretch_jump_measure_matches_simulation() {
        val (jump, key) = StretchCurve.build(profile = typicalProfile).maxStretchJump()
        assertEquals(3.59, jump, 0.1)                       // domyślne reguły: największy skok przy basie
        assertEquals(23, key)
        assertTrue(jump < OctaveRuleSettings.JUMP_WARNING_CENTS)
        val extreme = StretchCurve.build(profile = typicalProfile, rule = OctaveRuleSettings(4, 4, 1, 4).toRule())
        assertTrue(extreme.maxStretchJump().first > OctaveRuleSettings.JUMP_WARNING_CENTS)   // ok. 8,7 ct
    }

    /* ---------- Automatyczne rozpoznawanie klawisza ---------- */

    private fun pianoNote(midi: Int, detuneCents: Double, seed: Long): DoubleArray {
        val rnd = Random(seed)
        val f0 = Pitch.midiToHz(midi) * Math.pow(2.0, detuneCents / 1200.0)
        val b = typicalB(midi)
        val amps = DoubleArray(16) { val k = it + 1; (1.0 / k) * kotlin.math.exp(-0.08 * k) }
        if (f0 < 130) amps[0] *= 0.15           // słaba podstawowa w basie
        if (f0 < 70) amps[1] *= 0.5
        val x = DoubleArray(n)
        for (k in 1..16) {
            val f = k * f0 * sqrt(1 + b * k * k)
            if (f > sr / 2 * 0.95) break
            val phase = rnd.nextDouble() * 2 * PI
            for (i in 0 until n) x[i] += amps[k - 1] * sin(2 * PI * f * i / sr + phase)
        }
        for (i in 0 until n) x[i] += 0.003 * rnd.nextGaussian()
        return x
    }

    private fun detectorTargets(): Pair<DoubleArray, DoubleArray> {
        val curve = StretchCurve.build(profile = typicalProfile)
        val targets = DoubleArray(88) { curve.targetHz(21 + it) }
        val bs = DoubleArray(88) { typicalB(21 + it) }
        return targets to bs
    }

    @Test fun note_detector_recognizes_keys_across_keyboard_and_detuning() {
        val (targets, bs) = detectorTargets()
        for (detune in listOf(0.0, 12.0, -12.0)) {
            for (midi in 21..108 step 3) {
                val spec = Spectrum.from(pianoNote(midi, detune, seed = midi.toLong()), sr)
                assertEquals("klawisz $midi, odstrojenie $detune ct", midi, NoteDetector.detect(spec, targets, bs))
            }
        }
    }

    @Test fun note_detector_does_not_confuse_octaves() {
        val (targets, bs) = detectorTargets()
        for (midi in listOf(33, 45, 57, 69, 81, 93)) {      // sąsiednie oktawy: nie wolno mylić ani w górę, ani w dół
            val got = NoteDetector.detect(Spectrum.from(pianoNote(midi, 0.0, 7), sr), targets, bs)
            assertEquals(midi, got)
        }
    }

    @Test fun note_detector_ignores_silence_and_noise() {
        val (targets, bs) = detectorTargets()
        val rnd = Random(3)
        for (level in listOf(0.0005, 0.003, 0.02)) {
            val noise = DoubleArray(n) { level * rnd.nextGaussian() }
            assertTrue("szum $level", NoteDetector.detect(Spectrum.from(noise, sr), targets, bs) == null)
        }
    }

    /* ---------- Geometria klawiatury, analiza oktaw, temperacje ---------- */

    @Test fun piano_geometry_is_consistent() {
        assertEquals(52, PianoGeometry.whiteKeys.size)
        assertEquals(36, PianoGeometry.blackKeys.size)
        assertEquals(0.5 / 52, PianoGeometry.centerFraction(21), 1e-12)     // A0 - pierwszy biały
        assertEquals(51.5 / 52, PianoGeometry.centerFraction(108), 1e-12)   // C8 - ostatni biały
        var previous = -1.0
        for (m in 21..108) {
            val c = PianoGeometry.centerFraction(m)
            assertTrue("klawisz $m", c > previous && c > 0.0 && c < 1.0)
            previous = c
        }
        assertTrue(PianoGeometry.isBlack(61) && !PianoGeometry.isBlack(60))
        assertEquals(4, PianoGeometry.octaveOf(60))
    }

    @Test fun octave_analysis_matches_the_rule_and_simulation() {
        val profile = typicalProfile
        val curve = StretchCurve.build(profile = profile)           // reguły domyślne 6:3 / 4:2 / 2:1 / 2:1
        for (lower in 21..96) {
            val q = StretchCurve.DEFAULT_RULE.q(lower)
            assertEquals("oktawa od $lower", 0.0, OctaveAnalysis.mismatchCents(curve, profile, lower, q), 1e-6)
        }
        // Wartości z symulacji: środek (reguła 2:1) - alternatywne typy rozmijają się narastająco.
        assertEquals(0.3043, OctaveAnalysis.mismatchCents(curve, profile, 60, 2), 0.01)
        assertEquals(0.8098, OctaveAnalysis.mismatchCents(curve, profile, 60, 3), 0.01)
        assertEquals(1.5140, OctaveAnalysis.mismatchCents(curve, profile, 60, 4), 0.01)
        // Bas (reguła 6:3): 2:1 i 4:2 są poniżej, 8:4 powyżej.
        assertEquals(-4.3448, OctaveAnalysis.mismatchCents(curve, profile, 30, 1), 0.01)
        assertEquals(3.7764, OctaveAnalysis.mismatchCents(curve, profile, 30, 4), 0.01)
        assertEquals(0, OctaveAnalysis.regionOf(30)); assertEquals(3, OctaveAnalysis.regionOf(72))
    }

    @Test fun temperaments_are_closed_and_match_known_values() {
        val names = Temperament.ALL.map { it.name }
        assertEquals(names.size, names.toSet().size)                 // nazwy muszą być unikalne (zapis w bazie)
        for (t in Temperament.ALL) assertEquals(t.name, 0.0, t.offsetFromEqualAnchoredAtA(9), 1e-9)  // A jest kotwicą
        val vallotti = listOf(0.0, 94.135, 196.09, 298.045, 392.18, 501.955, 592.18, 698.045, 796.09, 894.135, 1000.0, 1090.225)
        for (i in 0 until 12) assertEquals("Vallotti $i", vallotti[i], Temperament.VALLOTTI.centsFromC[i], 0.002)
        assertEquals(386.314, Temperament.MEANTONE_QUARTER.centsFromC[4], 0.002)   // czysta tercja C-E
        // Werckmeister III zapisany ręcznie zgadza się z wyliczonym ze wzoru (kwinty zwężone o 1/4 komatu).
        val fifths = DoubleArray(12) { 701.9550008653874 }
        for (k in listOf(0, 1, 2, 5)) fifths[k] -= 23.460010384649 / 4.0
        val computed = Temperament.fromFifths("W3", fifths)
        for (i in 0 until 12) assertEquals("W3 $i", computed.centsFromC[i], Temperament.WERCKMEISTER_III.centsFromC[i], 0.002)
    }

    @Test fun piano_key_hit_testing() {
        for (m in 21..108) {
            val x = PianoGeometry.centerFraction(m)
            // Dotknięcie środka klawisza w jego "własnej" strefie wysokości trafia w ten klawisz.
            val y = if (PianoGeometry.isBlack(m)) 0.3 else 0.9
            assertEquals("klawisz $m", m, PianoGeometry.keyAt(x, y))
        }
        assertEquals(null, PianoGeometry.keyAt(1.0, 0.5))
        assertEquals(null, PianoGeometry.keyAt(0.5, 1.2))
        assertEquals(21, PianoGeometry.keyAt(0.0, 0.5))
    }
}
