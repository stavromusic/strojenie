package pl.strojenie.fortepianow.engine

import kotlin.math.abs
import kotlin.math.pow

/**
 * Parametry podniesienia stroju. Wartości domyślne to punkt wyjścia, który stroiciel dopasowuje
 * do instrumentu - nie ma jednej poprawnej wartości dla wszystkich fortepianów.
 */
data class PitchRaiseSettings(
    val overpullFactor: Double = 0.30,      // nadmiar jako ułamek niedoboru
    val maxOverpullCents: Double = 15.0,    // górna granica nadmiaru (w obu kierunkach)
    val thresholdCents: Double = 10.0,      // średnie odchylenie, od którego podniesienie ma sens
    val minMeasuredKeys: Int = 3            // minimalna liczba zmierzonych klawiszy
)

/**
 * Plan podniesienia stroju.
 *
 * @param measured odchyłki zmierzone na wybranych klawiszach: klawisz MIDI -> centy (bieżący
 *                 minus docelowy; ujemne = za nisko)
 */
class PitchRaisePlan(
    measured: Map<Int, Double>,
    val settings: PitchRaiseSettings = PitchRaiseSettings()
) {
    private val points: List<Pair<Int, Double>> = measured.toList().sortedBy { it.first }

    val measuredCount: Int get() = points.size

    /** Odchyłka klawisza: interpolacja liniowa między zmierzonymi, stała poza zakresem pomiarów. */
    fun deviation(midi: Int): Double {
        if (points.isEmpty()) return 0.0
        if (midi <= points.first().first) return points.first().second
        if (midi >= points.last().first) return points.last().second
        val hi = points.indexOfFirst { it.first >= midi }
        val (m1, d1) = points[hi - 1]
        val (m2, d2) = points[hi]
        if (m2 == m1) return d2
        return d1 + (d2 - d1) * (midi - m1).toDouble() / (m2 - m1)
    }

    /** Średnia odchyłka po całej klawiaturze (A0..C8). */
    val meanDeviation: Double
        get() {
            var s = 0.0
            for (m in StretchCurve.FIRST..StretchCurve.LAST) s += deviation(m)
            return s / (StretchCurve.LAST - StretchCurve.FIRST + 1)
        }

    /** Czy podniesienie stroju ma sens (wystarczająco dużo pomiarów i wyraźne odchylenie). */
    val needsRaise: Boolean
        get() = measuredCount >= settings.minMeasuredKeys && abs(meanDeviation) >= settings.thresholdCents

    /** Nadmiar celu zgrubnego względem celu końcowego, w centach (dodatni = celuj wyżej). */
    fun overpullCents(midi: Int): Double =
        (-deviation(midi) * settings.overpullFactor)
            .coerceIn(-settings.maxOverpullCents, settings.maxOverpullCents)

    /** Częstotliwość celu zgrubnego dla klawisza o końcowym celu [finalHz]. */
    fun coarseTargetHz(midi: Int, finalHz: Double): Double =
        finalHz * 2.0.pow(overpullCents(midi) / 1200.0)
}
