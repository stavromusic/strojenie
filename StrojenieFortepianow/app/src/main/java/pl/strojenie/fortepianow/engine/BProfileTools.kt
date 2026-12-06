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
 * Wykrywa klawisze, których współczynnik B odbiega od mediany czterech najbliższych sąsiadów
 * (po dwóch z każdej strony) o więcej niż [threshold] w skali logarytmicznej (0,35 ~ +-42%).
 *
 * Uwaga: to jest sygnał "sprawdź", a nie dowód błędu. Odchylenie może być prawdziwą cechą
 * instrumentu (np. przejście od strun owijanych do gładkich) albo błędem pomiaru.
 * Wykrywa dobrze duże błędy (>= ok. x1,5); umiarkowane (x1,2-x1,3) zwykle nie.
 */
object BOutlierDetector {
    const val THRESHOLD = 0.35

    fun find(measured: Map<Int, Double>, threshold: Double = THRESHOLD): List<BOutlier> {
        val keys = measured.filter { it.value > 0 }.keys.sorted()
        val ln = keys.associateWith { ln(measured.getValue(it)) }
        val out = ArrayList<BOutlier>()
        for ((i, m) in keys.withIndex()) {
            val neighbors = listOf(i - 2, i - 1, i + 1, i + 2)
                .filter { it in keys.indices }
                .map { ln.getValue(keys[it]) }
            if (neighbors.size < 3) continue
            val dev = ln.getValue(m) - median(neighbors)
            if (abs(dev) > threshold) out += BOutlier(m, dev)
        }
        return out
    }
}
