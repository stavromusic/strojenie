package pl.strojenie.fortepianow.engine

import kotlin.math.abs
import kotlin.math.ln

private fun median(values: List<Double>): Double {
    val s = values.sorted()
    val n = s.size
    return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
}

/**
 * Zbiera kolejne odczyty jednej struny i zwraca współczynnik B dopiero wtedy, gdy kilka
 * ostatnich odczytów jest zgodnych (stabilna wysokość i stabilne B, mała reszta dopasowania).
 * Zapobiega zapisaniu B z niepewnego, przejściowego pomiaru (np. w trakcie ataku).
 */
class StableBCollector(
    private val needed: Int = 4,
    private val bTolerance: Double = 0.15,          // dopuszczalny stosunek największego do najmniejszego B - 1
    private val f0ToleranceCents: Double = 2.0,     // dopuszczalny rozrzut wysokości
    private val maxResidualCents: Double = 2.5      // maks. RMS reszt dopasowania
) {
    private class Sample(val f0: Double, val b: Double)

    private val buffer = ArrayDeque<Sample>()

    /** @return mediana B z ostatnich [needed] odczytów, gdy są stabilne; w przeciwnym razie null. */
    fun add(f0: Double, b: Double, residualCents: Double): Double? {
        if (b <= 0.0 || residualCents > maxResidualCents) {
            buffer.clear()
            return null
        }
        buffer.addLast(Sample(f0, b))
        while (buffer.size > needed) buffer.removeFirst()
        if (buffer.size < needed) return null

        val bs = buffer.map { it.b }
        val fs = buffer.map { it.f0 }
        val bMax = bs.maxOrNull() ?: return null
        val bMin = bs.minOrNull() ?: return null
        val fMax = fs.maxOrNull() ?: return null
        val fMin = fs.minOrNull() ?: return null
        if (bMax / bMin > 1.0 + bTolerance) return null
        if (Pitch.cents(fMax, fMin) > f0ToleranceCents) return null

        val result = median(bs)
        buffer.clear()          // następny zapis wymaga świeżych odczytów
        return result
    }

    fun reset() = buffer.clear()
}

/** Klawisz, którego B wyraźnie odbiega od sąsiednich. lnDeviation > 0: B za duże. */
data class BOutlier(val midi: Int, val lnDeviation: Double)

/**
 * Wykrywa klawisze, których współczynnik B odbiega od sąsiadów.
 *
 * Sąsiedzi to do dwóch zmierzonych klawiszy z każdej strony, nie dalej niż [REACH] półtonów.
 * Klawisz jest odstający, gdy odbiega od mediany sąsiadów po OBU stronach w tę samą stronę o więcej
 * niż [threshold] (skala logarytmiczna, 0,35 ~ +-42%). Dzięki temu prawdziwy skok B, np. przy
 * przejściu ze strun owijanych na gładkie (nowy poziom trzyma się też po drugiej stronie), nie jest
 * błędem. Gdy zmierzono dopiero jedną stronę (koniec serii), alarm dają tylko duże odchylenia
 * ([EDGE_THRESHOLD], ok. x2,2), bo skoku nie da się jeszcze odróżnić od błędu.
 *
 * Uwaga: to jest sygnał "sprawdź", a nie dowód błędu.
 */
object BOutlierDetector {
    const val THRESHOLD = 0.35
    const val EDGE_THRESHOLD = 0.8
    const val REACH = 4

    fun find(measured: Map<Int, Double>, threshold: Double = THRESHOLD): List<BOutlier> {
        val keys = measured.filter { it.value > 0 }.keys.sorted()
        val ln = keys.associateWith { ln(measured.getValue(it)) }
        val out = ArrayList<BOutlier>()
        for (m in keys) {
            val below = keys.filter { it < m && m - it <= REACH }.takeLast(2).map { ln.getValue(it) }
            val above = keys.filter { it > m && it - m <= REACH }.take(2).map { ln.getValue(it) }
            val own = ln.getValue(m)
            val devLow = if (below.isNotEmpty()) own - median(below) else null
            val devHigh = if (above.isNotEmpty()) own - median(above) else null
            val flagged = when {
                devLow != null && devHigh != null ->
                    (devLow > threshold && devHigh > threshold) || (devLow < -threshold && devHigh < -threshold)
                devLow != null && below.size >= 2 -> abs(devLow) > EDGE_THRESHOLD
                devHigh != null && above.size >= 2 -> abs(devHigh) > EDGE_THRESHOLD
                else -> false
            }
            if (flagged) out += BOutlier(m, ((devLow ?: 0.0) + (devHigh ?: 0.0)) / (if (devLow != null && devHigh != null) 2 else 1))
        }
        return out
    }
}
