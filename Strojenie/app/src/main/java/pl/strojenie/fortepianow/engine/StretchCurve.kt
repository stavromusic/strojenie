package pl.strojenie.fortepianow.engine

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/* ---------- Temperacje ---------- */

/** Temperacja: pozycje 12 dźwięków oktawy w centach nad C (C=0). Równomierna = 0,100,200... */
data class Temperament(val name: String, val centsFromC: DoubleArray) {
    /** Odchylenie dźwięku (0=C..11=B) od równomiernej, z kotwicą w A (A = 0). */
    fun offsetFromEqualAnchoredAtA(pitchClass: Int): Double {
        val a = centsFromC[9] - 900.0
        return (centsFromC[pitchClass] - 100.0 * pitchClass) - a
    }

    companion object {
        val EQUAL = Temperament("Równomierna", DoubleArray(12) { 100.0 * it })

        /** Werckmeister III (wartości w centach nad C wg opisu historycznego). */
        val WERCKMEISTER_III = Temperament(
            "Werckmeister III",
            doubleArrayOf(0.0, 90.225, 192.18, 294.135, 390.225, 498.045,
                588.27, 696.09, 792.18, 888.27, 996.09, 1092.18)
        )

        /** Wbudowane temperacje (jedno źródło prawdy dla ekranu strojenia i eksportu). */
        private const val PURE_FIFTH = 701.9550008653874
        private const val PYTHAGOREAN_COMMA = 23.460010384649
        private const val SYNTONIC_COMMA = 21.506289596
        /** Klasy wysokości w kolejności koła kwint: C G D A E B F# C# G# D# A# F. */
        private val FIFTH_CHAIN = intArrayOf(0, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10, 5)

        /**
         * Temperacja zadana wielkościami 12 kwint wzdłuż koła kwint (C-G, G-D, ..., F-C), w centach.
         * Suma wielkości powinna dawać 7 oktaw (8400 ct).
         */
        fun fromFifths(name: String, fifths: DoubleArray): Temperament {
            require(fifths.size == 12) { "Potrzeba 12 kwint" }
            val cents = DoubleArray(12)
            var pos = 0.0
            for (k in 0 until 12) {
                cents[FIFTH_CHAIN[k]] = ((pos % 1200.0) + 1200.0) % 1200.0
                pos += fifths[k]
            }
            return Temperament(name, cents)
        }

        private fun fifthsNarrowed(narrowed: List<Int>, by: Double): DoubleArray {
            val f = DoubleArray(12) { PURE_FIFTH }
            for (k in narrowed) f[k] -= by
            return f
        }

        /** Vallotti: sześć kwint F-C-G-D-A-E-B zwężonych o 1/6 komatu pitagorejskiego. */
        val VALLOTTI = fromFifths("Vallotti", fifthsNarrowed(listOf(11, 0, 1, 2, 3, 4), PYTHAGOREAN_COMMA / 6.0))

        /** Średniotonowa 1/4 komatu: 11 kwint zwężonych o 1/4 komatu syntonicznego, kwinta wilcza G#-D#. */
        val MEANTONE_QUARTER: Temperament = run {
            val narrowed = (0..11).filter { it != 8 }
            val f = fifthsNarrowed(narrowed, SYNTONIC_COMMA / 4.0)
            var others = 0.0
            for (k in narrowed) others += f[k]
            f[8] = 8400.0 - others
            fromFifths("Średniotonowa 1/4", f)
        }

        val ALL: List<Temperament> get() = listOf(EQUAL, WERCKMEISTER_III, VALLOTTI, MEANTONE_QUARTER)

        /** Własna temperacja: 12 wartości w centach nad C. */
        fun custom(name: String, centsFromC: DoubleArray): Temperament {
            require(centsFromC.size == 12) { "Potrzeba 12 wartości" }
            return Temperament(name, centsFromC)
        }
    }
}

/* ---------- Profil nieharmoniczności ---------- */

/**
 * Współczynnik B dla każdego klawisza (MIDI 21..108), interpolowany z pomiarów
 * liniowo w skali ln(B) względem numeru klawisza.
 */
class BProfile(measured: Map<Int, Double>) {
    private val pts: List<Pair<Int, Double>> =
        measured.filter { it.value > 0 }.toList().sortedBy { it.first }

    val isEmpty: Boolean get() = pts.isEmpty()

    fun b(midi: Int): Double {
        if (pts.isEmpty()) return defaultB(midi)
        if (midi <= pts.first().first) return pts.first().second
        if (midi >= pts.last().first) return pts.last().second
        val hiIdx = pts.indexOfFirst { it.first >= midi }
        val (m1, b1) = pts[hiIdx - 1]
        val (m2, b2) = pts[hiIdx]
        if (m2 == m1) return b2
        val t = (midi - m1).toDouble() / (m2 - m1)
        return exp(ln(b1) + t * (ln(b2) - ln(b1)))
    }

    companion object {
        /**
         * PRZYBLIŻONY model awaryjny dla instrumentu bez pomiarów (rząd wielkości typowego
         * fortepianu). Nie zastępuje pomiaru - służy tylko jako punkt startowy.
         */
        fun defaultB(midi: Int): Double = when {
            midi < 36 -> 4e-4
            midi < 60 -> 2e-4 - (midi - 36) * 2e-6          // ok. 2e-4 -> 1,5e-4 (minimum w środku skali)
            midi < 72 -> 1.5e-4 + (midi - 60) * 3e-5         // do ok. 5e-4
            midi < 84 -> 5e-4 + (midi - 72) * 8e-5           // do ok. 1,5e-3
            midi < 96 -> 1.5e-3 + (midi - 84) * 2e-4         // do ok. 4e-3
            else -> 4e-3 + (midi - 96) * 4e-4                // do ok. 8e-3 na C8
        }
    }
}

/* ---------- Krzywa strojenia ---------- */

/** Zasada zgrania oktawy: q:2q, tzn. q-ty alikwot górnej nuty = 2q-ty alikwot dolnej. */
fun interface OctaveRule {
    /** @return q (1 => 2:1, 2 => 4:2, 3 => 6:3) dla oktawy zaczynającej się od [lowerMidi]. */
    fun q(lowerMidi: Int): Int
}

/**
 * Reguły zgrywania oktaw dla czterech rejestrów. Wartość q oznacza zgranie q-tego alikwotu
 * górnej nuty z 2q-tym alikwotem dolnej: 1 = 2:1, 2 = 4:2, 3 = 6:3, 4 = 8:4, 5 = 10:5, 6 = 12:6.
 * Większe q daje większe rozciągnięcie. Rejestr wyznacza dolna nuta oktawy:
 * bas (A0-B1), niski środek (C2-B2), środek (C3-E5), sopran (od F5).
 */
data class OctaveRuleSettings(
    val bass: Int = 3,
    val lowMid: Int = 2,
    val mid: Int = 2,
    val treble: Int = 1
) {
    init {
        require(listOf(bass, lowMid, mid, treble).all { it in 0..6 }) { "q musi być w zakresie 0..6" }
    }

    fun q(region: Int): Int = when (region) {
        0 -> bass; 1 -> lowMid; 2 -> mid; else -> treble
    }

    fun withRegion(region: Int, q: Int): OctaveRuleSettings = when (region) {
        0 -> copy(bass = q); 1 -> copy(lowMid = q); 2 -> copy(mid = q); else -> copy(treble = q)
    }

    fun toRule(): OctaveRule = OctaveRule { lower ->
        when {
            lower < 36 -> bass
            lower < 48 -> lowMid
            lower < TREBLE_FROM -> mid
            else -> treble
        }
    }

    fun encode(): String = "$bass,$lowMid,$mid,$treble"

    /** Opis do wyświetlenia, np. "6:3 / 4:2 / 2:1 / 2:1". */
    fun describe(): String = (0..3).joinToString(" / ") { label(q(it)) }

    companion object {
        val DEFAULT = OctaveRuleSettings()

        /** Od tej dolnej nuty oktawy (F5) zaczyna się sopran (domyślnie 2:1). */
        const val TREBLE_FROM = 77

        /** Etykieta reguły: q = 0 oznacza podwójną oktawę 4:1, reszta to q:2q zapisane jako 2q:q. */
        fun label(q: Int): String = if (q == 0) "4:1" else "${2 * q}:$q"
        val REGION_NAMES = listOf("Bas (A0–B1)", "Niski środek (C2–B2)", "Środek (C3–E5)", "Sopran (od F5)")

        /** Skok rozciągnięcia między sąsiednimi klawiszami (ct), powyżej którego warto ostrzec. */
        const val JUMP_WARNING_CENTS = 6.0

        /** Uszkodzony lub pusty zapis daje ustawienia domyślne (nigdy wyjątek). */
        fun parse(text: String): OctaveRuleSettings {
            val v = text.split(',').map { it.trim().toIntOrNull() }
            if (v.size != 4 || v.any { it == null || it !in 0..6 }) return DEFAULT
            return OctaveRuleSettings(v[0]!!, v[1]!!, v[2]!!, v[3]!!)
        }
    }
}

class StretchCurve private constructor(
    val a4: Double,
    val temperament: Temperament,
    private val base: DoubleArray,                 // indeks = midi - 21
    private val overridesCents: Map<Int, Double>   // ręczne korekty w centach
) {
    companion object {
        const val FIRST = 21   // A0
        const val LAST = 108   // C8

        /** Pół szerokości płynnego przejścia reguły oktaw na granicach rejestrów (nut). */
        const val SMOOTH_HALF_WIDTH = 6

        /** Reguła domyślna: bas 6:3, niski środek i środek 4:2, sopran (od F5) 2:1. Do dostrojenia na ucho/instrumencie. */
        val DEFAULT_RULE = OctaveRule { lower ->
            when {
                lower < 36 -> 3
                lower < 48 -> 2
                lower < OctaveRuleSettings.TREBLE_FROM -> 2
                else -> 1
            }
        }

        /**
         * Buduje krzywą:
         *  1. Oktawa odniesienia C4..B4 (MIDI 60..71) wg temperacji, z A4 = [a4].
         *  2. W górę i w dół oktawy zgrywane są wg [rule] z uwzględnieniem B każdej struny.
         */
        fun build(
            a4: Double = 440.0,
            temperament: Temperament = Temperament.EQUAL,
            profile: BProfile = BProfile(emptyMap()),
            rule: OctaveRule = DEFAULT_RULE,
            overrides: Map<Int, Double> = emptyMap(),
            anchors: DoubleArray? = null,  // gotowa temperacja F3..E4 (MIDI 53..64), np. z TemperamentPlan
            smooth: Int = SMOOTH_HALF_WIDTH
        ): StretchCurve {
            val f = DoubleArray(LAST - FIRST + 1)
            fun idx(m: Int) = m - FIRST

            /**
             * Rozciągnięcie oktawy od dolnej nuty [lower] (w ct nad 2:1). Gdy w pobliżu zmienia się
             * reguła (granica rejestrów), szerokość oktawy przechodzi płynnie: jest średnią szerokości
             * oktaw nut od lower-smooth do lower+smooth, każdej wg jej własnej reguły i jej B
             * (liniowe przejście, bez skoku). Z dala od granic i przy q = 0 (4:1) wynik jest dokładny.
             */
            fun octaveStretchAt(lower: Int): Double {
                val q0 = rule.q(lower)
                val exact = PartialOffsets.octaveStretch(profile.b(lower), profile.b(lower + 12), q0.coerceAtLeast(1))
                if (smooth <= 0 || q0 == 0) return exact
                var changes = false
                for (j in -smooth..smooth) {
                    val q = rule.q((lower + j).coerceIn(FIRST, LAST - 12))
                    if (q == 0) return exact
                    if (q != q0) changes = true
                }
                if (!changes) return exact
                var sum = 0.0; var n = 0
                for (j in -smooth..smooth) {
                    val l = (lower + j).coerceIn(FIRST, LAST - 12)
                    sum += PartialOffsets.octaveStretch(profile.b(l), profile.b(l + 12), rule.q(l)); n++
                }
                return sum / n
            }

            // Oktawa odniesienia: albo gotowa temperacja F3..E4, albo C4..B4 wg [temperament].
            val baseLo: Int; val baseHi: Int
            if (anchors != null) {
                baseLo = TemperamentPlan.FIRST; baseHi = TemperamentPlan.LAST
                for (m in baseLo..baseHi) f[idx(m)] = anchors[m - baseLo]
            } else {
                baseLo = 60; baseHi = 71
                for (m in 60..71) {
                    val equal = Pitch.midiToHz(m, a4)
                    val off = temperament.offsetFromEqualAnchoredAtA(m % 12)
                    f[idx(m)] = equal * 2.0.pow(off / 1200.0)
                }
            }
            // W dół: dźwięk dolny wynika z górnego o oktawę wyżej (4:1 nie dotyczy basu: wtedy 2:1).
            for (m in baseLo - 1 downTo FIRST) {
                f[idx(m)] = f[idx(m + 12)] / 2.0 * 2.0.pow(-octaveStretchAt(m) / 1200.0)
            }
            // W górę: dźwięk górny wynika z dolnego o oktawę niżej. q = 0 oznacza podwójną oktawę 4:1:
            // 4. alikwot dźwięku o dwie oktawy niższego zgrany z podstawową górnego.
            for (m in baseHi + 1..LAST) {
                val lower = m - 12
                val q = rule.q(lower)
                val bu = profile.b(m)
                if (q == 0) {
                    val l2 = m - 24
                    f[idx(m)] = 4.0 * f[idx(l2)] * sqrt(1 + profile.b(l2) * 16.0)
                } else {
                    f[idx(m)] = 2.0 * f[idx(lower)] * 2.0.pow(octaveStretchAt(lower) / 1200.0)
                }
            }
            return StretchCurve(a4, temperament, f, overrides)
        }
    }

    /** Częstotliwość docelowa podstawowej struny dla danego MIDI, z ręczną korektą. */
    fun targetHz(midi: Int): Double {
        require(midi in FIRST..LAST)
        val corr = overridesCents[midi] ?: 0.0
        return base[midi - FIRST] * 2.0.pow(corr / 1200.0)
    }

    /** Odchylenie celu od strojenia równomiernego (A4 = a4), w centach - "wielkość rozciągnięcia". */
    fun stretchCents(midi: Int): Double = Pitch.cents(targetHz(midi), Pitch.midiToHz(midi, a4))

    /**
     * Największy skok rozciągnięcia między sąsiednimi klawiszami (bez ręcznych korekt) oraz
     * klawisz dolny tej pary. Duży skok sygnalizuje nieciągłość spowodowaną zmianą reguły.
     */
    fun maxStretchJump(): Pair<Double, Int> {
        var best = 0.0
        var at = FIRST
        for (m in FIRST until LAST) {
            val a = Pitch.cents(base[m - FIRST], Pitch.midiToHz(m, a4))
            val b = Pitch.cents(base[m + 1 - FIRST], Pitch.midiToHz(m + 1, a4))
            val d = kotlin.math.abs(b - a)
            if (d > best) { best = d; at = m }
        }
        return best to at
    }

    /** Nowa krzywa z ręczną korektą jednego dźwięku (w centach, względem obliczonej). */
    fun withOverride(midi: Int, cents: Double): StretchCurve {
        val m = overridesCents.toMutableMap()
        if (cents == 0.0) m.remove(midi) else m[midi] = cents
        return StretchCurve(a4, temperament, base, m)
    }

    /** Zapis do CSV: midi;nazwa;cel_Hz;stretch_cent;korekta_cent. */
    fun toCsv(): String = buildString {
        appendLine("midi;nazwa;cel_Hz;stretch_cent;korekta_cent")
        for (m in FIRST..LAST) {
            appendLine(
                "%d;%s;%.4f;%.2f;%.2f".format(
                    java.util.Locale.US, m, Pitch.noteName(m), targetHz(m),
                    stretchCents(m), overridesCents[m] ?: 0.0
                )
            )
        }
    }
}
