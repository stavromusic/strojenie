package pl.strojenie.fortepianow.engine

import kotlin.math.sqrt

/**
 * Analiza zgrania oktaw dla wykresu "Zgrywanie oktaw".
 *
 * Dla oktawy zaczynającej się od [lowerMidi] i typu q (1 = 2:1, 2 = 4:2, 3 = 6:3, 4 = 8:4, ... do 6 = 12:6) liczy,
 * o ile centów rozmijają się 2q-ty alikwot dolnej nuty i q-ty alikwot górnej przy bieżącej
 * krzywej. Zero oznacza oktawę "czystą" w sensie tego typu. Typ użyty w danym rejestrze ma zero
 * z konstrukcji krzywej; pozostałe typy pokazują, jak daleko od czystości byłyby w tym miejscu.
 */
object OctaveAnalysis {
    const val FIRST_LOWER = StretchCurve.FIRST
    const val LAST_LOWER = StretchCurve.LAST - 12

    fun mismatchCents(curve: StretchCurve, profile: BProfile, lowerMidi: Int, q: Int): Double {
        require(lowerMidi in FIRST_LOWER..LAST_LOWER) { "dolna nuta poza zakresem" }
        require(q in 1..6)
        val p = 2 * q
        val upperMidi = lowerMidi + 12
        val lower = p * curve.targetHz(lowerMidi) * sqrt(1.0 + profile.b(lowerMidi) * p * p)
        val upper = q * curve.targetHz(upperMidi) * sqrt(1.0 + profile.b(upperMidi) * q * q)
        return Pitch.cents(lower, upper)
    }

    /**
     * Częstotliwość dudnień (Hz) między 2q-tym alikwotem dolnej nuty a q-tym górnej, przy bieżącej
     * krzywej. Tyle dudnień na sekundę usłyszy stroiciel, słuchając tej pary alikwotów.
     */
    fun beatHz(curve: StretchCurve, profile: BProfile, lowerMidi: Int, q: Int): Double {
        require(lowerMidi in FIRST_LOWER..LAST_LOWER) { "dolna nuta poza zakresem" }
        require(q in 1..6)
        val p = 2 * q
        val upperMidi = lowerMidi + 12
        val lower = p * curve.targetHz(lowerMidi) * sqrt(1.0 + profile.b(lowerMidi) * p * p)
        val upper = q * curve.targetHz(upperMidi) * sqrt(1.0 + profile.b(upperMidi) * q * q)
        return kotlin.math.abs(lower - upper)
    }

    /** Rejestr (0..3) dla dolnej nuty oktawy - zgodny z [OctaveRuleSettings.toRule]. */
    fun regionOf(lowerMidi: Int): Int = when {
        lowerMidi < 36 -> 0
        lowerMidi < 48 -> 1
        lowerMidi < 72 -> 2
        else -> 3
    }
}
