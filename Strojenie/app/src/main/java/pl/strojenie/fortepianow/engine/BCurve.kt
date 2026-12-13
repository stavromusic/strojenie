package pl.strojenie.fortepianow.engine

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Gładka krzywa nieharmoniczności B(klawisz) dopasowana do pomiarów.
 *
 * Model: B(m) = p * exp(a (m - 60)) + q * exp(-b (m - 60)). Pierwszy składnik opisuje szybki wzrost B
 * w dyszkancie (krótkie, sztywne struny), drugi - wzrost w basie (struny owijane, krótkie wzgl. średnicy).
 * Dopasowanie metodą najmniejszych kwadratów na błędach względnych (B zmienia się o kilka rzędów
 * wielkości, więc błąd bezwzględny faworyzowałby dyszkant). Dla każdej pary (a, b) z siatki p i q
 * wynikają z rozwiązania układu 2x2 (z ograniczeniem p, q >= 0).
 *
 * Z mniej niż [MIN_POINTS] pomiarami krzywa jest modelem awaryjnym [BProfile.defaultB] przeskalowanym
 * o medianę stosunku pomiarów do modelu.
 */
class BCurve private constructor(
    private val p: Double,
    private val q: Double,
    private val a: Double,
    private val b: Double,
    private val scale: Double,
    val fitted: Boolean,
    /** Średnie względne odchylenie dopasowania (w skali ln) - miara jakości; 0 przy modelu awaryjnym. */
    val rmsLn: Double,
    /** Klawisz, od którego zaczynają się struny gładkie (przejście z owijanych): B skacze tu w górę. */
    val breakMidi: Int? = null,
    private val lower: BCurve? = null,
) {
    fun b(midi: Int): Double {
        val low = lower
        if (low != null && breakMidi != null && midi < breakMidi) return low.b(midi)
        return if (fitted) p * exp(a * (midi - 60)) + q * exp(-b * (midi - 60))
        else BProfile.defaultB(midi) * scale
    }

    private fun withBreak(low: BCurve, at: Int) = BCurve(p, q, a, b, scale, fitted, rmsLn, at, low)

    companion object {
        const val MIN_POINTS = 5

        /** Najmniejszy skok B (w ln) między sąsiednimi półtonami uznawany za przejście owijane/gładkie (~x1,5). */
        private const val STEP_LN = 0.4
        private const val BREAK_FROM = 36
        private const val BREAK_TO = 66

        private fun medianLn(v: List<Double>): Double {
            val s = v.map { ln(it) }.sorted()
            return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
        }

        /**
         * Przejście ze strun owijanych na gładkie (np. H2 w małym fortepianie): B skacze w górę między
         * dwoma sąsiednimi półtonami i pozostaje na nowym poziomie. Gładka krzywa nie potrafi
         * odwzorować skoku, więc dopasowujemy osobno część niższą i wyższą. Skok musi być potwierdzony
         * przynajmniej dwoma pomiarami po obu stronach i największy w zakresie C2..F#4.
         * @return pierwszy klawisz części gładkiej albo null
         */
        fun detectBreak(measured: Map<Int, Double>): Int? {
            var best: Int? = null
            var bestStep = STEP_LN
            for (k in BREAK_FROM until BREAK_TO) {
                val bl = measured[k] ?: continue
                val bh = measured[k + 1] ?: continue
                if (bl <= 0.0 || bh <= 0.0) continue
                val below = (k - 2..k).mapNotNull { measured[it] }.filter { it > 0 }
                val above = (k + 1..k + 3).mapNotNull { measured[it] }.filter { it > 0 }
                if (below.size < 2 || above.size < 2) continue
                val step = medianLn(above) - medianLn(below)
                if (step > bestStep && ln(bh / bl) > STEP_LN) { bestStep = step; best = k + 1 }
            }
            return best
        }

        fun fit(measured: Map<Int, Double>): BCurve {
            val brk = detectBreak(measured)
            if (brk == null) return fitCore(measured)
            val low = fitCore(measured.filterKeys { it < brk })
            return fitCore(measured.filterKeys { it >= brk }).withBreak(low, brk)
        }

        private fun fitCore(measured: Map<Int, Double>): BCurve {
            val pts = measured.filter { it.value > 0 && it.key in 21..108 }.toList()
            if (pts.size < MIN_POINTS) {
                val ratios = pts.map { it.second / BProfile.defaultB(it.first) }.sorted()
                val s = if (ratios.isEmpty()) 1.0 else ratios[ratios.size / 2]
                return BCurve(0.0, 0.0, 0.0, 0.0, s, false, 0.0)
            }
            var best: BCurve? = null
            var bestErr = Double.MAX_VALUE
            var ai = 0.03
            while (ai <= 0.14 + 1e-9) {
                var bi = 0.02
                while (bi <= 0.20 + 1e-9) {
                    // Minimalizujemy suma ((p*u + q*v) / B - 1)^2, u = exp(a x), v = exp(-b x).
                    var suu = 0.0; var suv = 0.0; var svv = 0.0; var su = 0.0; var sv = 0.0
                    for ((m, B) in pts) {
                        val x = (m - 60).toDouble()
                        val u = exp(ai * x) / B
                        val v = exp(-bi * x) / B
                        suu += u * u; suv += u * v; svv += v * v; su += u; sv += v
                    }
                    var pp: Double
                    var qq: Double
                    val det = suu * svv - suv * suv
                    if (det > 1e-30) {
                        pp = (su * svv - sv * suv) / det
                        qq = (sv * suu - su * suv) / det
                    } else { pp = 0.0; qq = 0.0 }
                    if (pp < 0.0) { pp = 0.0; qq = if (svv > 0) sv / svv else 0.0 }
                    if (qq < 0.0) { qq = 0.0; pp = if (suu > 0) su / suu else 0.0 }
                    var err = 0.0
                    for ((m, B) in pts) {
                        val x = (m - 60).toDouble()
                        val model = pp * exp(ai * x) + qq * exp(-bi * x)
                        if (model <= 0.0) { err = Double.MAX_VALUE; break }
                        val d = ln(model / B)
                        err += d * d
                    }
                    if (err < bestErr) {
                        bestErr = err
                        best = BCurve(pp, qq, ai, bi, 1.0, true, sqrt(err / pts.size))
                    }
                    bi += 0.01
                }
                ai += 0.01
            }
            return best ?: BCurve(0.0, 0.0, 0.0, 0.0, 1.0, false, 0.0)
        }
    }
}

/** Odchylenia alikwotów od ciągu harmonicznego dla danego B (do pokazania w zakładce). */
object PartialOffsets {
    /** Odchylenie n-tego alikwotu od n*f0 w centach: 1200 log2( sqrt(1 + B n^2) ). */
    fun cents(b: Double, n: Int): Double = 600.0 * ln(1.0 + b * n * n) / ln(2.0)

    /**
     * Rozciągnięcie oktawy q:2q ponad czystą oktawę 2:1 (w ct): q-ty alikwot nuty górnej zgrany
     * z 2q-tym alikwotem dolnej. Wynik > 0 = górna nuta wyższa niż 2*f0 dolnej.
     */
    fun octaveStretch(bLow: Double, bHigh: Double, q: Int): Double =
        cents(bLow, 2 * q) - cents(bHigh, q)
}

/**
 * Krzywa strojenia budowana ze zmierzonych B: zmierzone wartości tam, gdzie są, reszta z dopasowanej
 * krzywej B. Oktawy zgrywane wg standardu branżowego: bas (do B1) 6:3, dalej 4:2 w całej skali.
 */
object TuningCurve {
    val DEFAULT_RULE = OctaveRuleSettings(bass = 3, lowMid = 2, mid = 2, treble = 1)

    private fun fullProfile(measured: Map<Int, Double>): Map<Int, Double> {
        val c = BCurve.fit(measured)
        return (StretchCurve.FIRST..StretchCurve.LAST).associateWith { measured[it] ?: c.b(it) }
    }

    /**
     * Automatyczny dobór zgrania oktaw q:2q (q = 2..6) dla każdej oktawy (dolna nuta 21..96).
     *
     * W basie podstawowa jest słaba (zwłaszcza w niskich pianinach), a stroiciel zgrywa alikwoty
     * wyższe: dobieramy q tak, by zgrywany alikwot dolnej nuty (2q-ty) leżał nie niżej niż
     * około 330 Hz. Próg rośnie razem z B, gdy jest ono wyraźnie większe od typowego dla tej nuty
     * (krótkie, sztywne struny niskiego pianina), do 1,7 raza. Od C4 w górę zostaje 4:2, a od F5 (sopran) 2:1, a q nigdy
     * nie maleje w miarę zbliżania się do basu, więc krzywa nie ma uskoków. Przy basie
     * fortepianu koncertowego wychodzą więc zwykle 6:3 i 8:4, w niskim pianinie także 10:5 i 12:6.
     */
    fun autoQ(measured: Map<Int, Double>): IntArray {
        val b = fullProfile(measured)
        val first = StretchCurve.FIRST
        var result = IntArray(97 - first) { if (it + first >= OctaveRuleSettings.TREBLE_FROM) 1 else 2 }
        // Najwyższe dopuszczalne q (od 5 = 10:5 w dół): bierzemy największe, przy którym
        // rozciągnięcie A0 nie schodzi poniżej -150 ct (nierealnie duże rozciągnięcie basu).
        for (cap in 5 downTo 2) {
            val q = IntArray(97 - first) { if (it + first >= OctaveRuleSettings.TREBLE_FROM) 1 else 2 }
            for (l in 59 downTo first) {
                val f0 = 440.0 * Math.pow(2.0, (l - 69) / 12.0)
                val k = kotlin.math.sqrt(b.getValue(l) / BProfile.defaultB(l)).coerceIn(1.0, 1.7)
                val need = kotlin.math.ceil(330.0 * k / (2.0 * f0)).toInt().coerceIn(2, cap)
                q[l - first] = maxOf(need, q[l + 1 - first])
            }
            result = q
            val curve = StretchCurve.build(440.0, Temperament.EQUAL, BProfile(b), OctaveRule { lw -> q[(lw - first).coerceIn(0, q.size - 1)] })
            if (curve.stretchCents(first) >= -150.0) break
        }
        return result
    }

    fun build(
        a4: Double,
        measured: Map<Int, Double>,
        rule: OctaveRuleSettings = DEFAULT_RULE,
        auto: Boolean = false
    ): StretchCurve {
        val all = fullProfile(measured)
        val octaveRule = if (auto) {
            val arr = autoQ(measured)
            OctaveRule { lower -> arr[(lower - StretchCurve.FIRST).coerceIn(0, arr.size - 1)] }
        } else rule.toRule()
        // Temperacja oktawy F3-E4 wg wykresu użytkownika (kwarty/kwinty/tercje z zadanymi dudnieniami).
        val plan = TemperamentPlan.compute(a4) { all.getValue(it) }
        return StretchCurve.build(a4, Temperament.EQUAL, BProfile(all), octaveRule, anchors = plan)
    }
}
