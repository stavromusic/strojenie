package pl.strojenie.fortepianow.engine

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Automatyczne rozpoznawanie, który klawisz fortepianu został zagrany.
 *
 * Metoda: z widma wybierane są najsilniejsze piki. Każdy z 88 klawiszy dostaje wynik równy energii
 * pików, które tłumaczy jego szereg alikwotów (z nieharmonicznością), minus kara za silne piki,
 * których nie tłumaczy. Dzięki karze za niewyjaśnione piki:
 *  - bas z nieobecną podstawową (np. A0, gdzie słychać dopiero 4.-7. alikwot) wygrywa z oktawą wyżej,
 *    bo tylko on tłumaczy cały "grzebień" pików;
 *  - dyszkant z jednym silnym pikiem (podstawowa) nie jest karany za brak wyższych alikwotów,
 *    bo ich nieobecność nie jest karana; premia za obecną podstawową rozstrzyga oktawę.
 * Piki o równym odstępie bez wspólnej podstawowej (np. szum, brum) nie dają rozpoznania.
 */
object NoteDetector {
    const val FIRST = 21
    const val LAST = 108

    private const val MAX_FREQ = 12_000.0
    private const val MIN_FREQ = 33.0
    private const val TOLERANCE_CENTS = 35.0
    private const val MAX_PARTIAL = 12
    private const val PEAK_THRESHOLD = 8.0        // krotność mediany widma
    private const val MAX_PEAKS = 24
    private const val MIN_REL = 0.04              // najsłabszy uwzględniany pik (względem najsilniejszego)
    private const val UNEXPLAINED_PENALTY = 0.6
    private const val FUNDAMENTAL_BONUS = 0.8
    private const val FUNDAMENTAL_MIN_REL = 0.15
    private const val MIN_SCORE = 0.6
    private const val MERGE_CENTS = 45.0
    private const val HUM_BELOW_HZ = 135.0
    private const val UNEXPLAINED_MIN_REL = 0.2   // słabsze niewyjaśnione piki nie są karane
    private val B_VARIANTS = doubleArrayOf(0.4, 1.0, 2.5)

    private class Peak(val freq: Double, val rel: Double, val w: Double)

    /**
     * @param targetsHz docelowe częstotliwości podstawowe klawiszy, indeks = midi - FIRST (88 wartości)
     * @param bs        współczynniki nieharmoniczności klawiszy w tej samej kolejności
     * @param minTop    najmniejszy stosunek najsilniejszego piku do mediany widma (poniżej: cisza)
     * @return numer MIDI rozpoznanego klawisza albo null (brak wyraźnego dźwięku)
     */
    class Detection(val midi: Int, val score: Double, val margin: Double)

    fun detect(spec: Spectrum, targetsHz: DoubleArray, bs: DoubleArray, referenceMedian: Double = 0.0, minTop: Double = 8.0): Detection? {
        val full = detectFull(spec, targetsHz, bs, referenceMedian, minTop)
        // Brak wyniku albo słaby niski dźwięk: to bywa wysoka nuta zagłuszona niskim hukiem uderzenia.
        // Szukamy wtedy tylko wśród pików powyżej 850 Hz.
        if (full != null && !(full.midi < 57 && full.score < 2.5)) return full
        return detectTreble(spec, targetsHz, bs, referenceMedian, minTop) ?: full
    }

    private const val TREBLE_MIN_HZ = 850.0
    private const val TREBLE_MIN_SCORE = 1.3

    private fun detectTreble(spec: Spectrum, targetsHz: DoubleArray, bs: DoubleArray, referenceMedian: Double, minTop: Double): Detection? {
        val mag = spec.magnitude
        val binHz = spec.binHz
        val loBin = (50.0 / binHz).toInt().coerceAtLeast(2)
        val hiBin = (5000.0 / binHz).toInt().coerceAtMost(mag.size - 2)
        if (hiBin <= loBin) return null
        val floor = (if (referenceMedian > 0.0) referenceMedian else median(mag, loBin, hiBin)) + 1e-18
        val peaks = pickPeaks(mag, binHz, floor, minTop, TREBLE_MIN_HZ) ?: return null
        if (peaks.isEmpty()) return null
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        var second = Double.NEGATIVE_INFINITY
        for (i in targetsHz.indices) {
            val f0 = targetsHz[i]
            if (f0 < TREBLE_MIN_HZ * 0.97) continue
            val sc = B_VARIANTS.maxOf { scoreKey(peaks, f0, bs[i] * it) }
            if (sc > bestScore) { second = bestScore; bestScore = sc; best = FIRST + i }
            else if (sc > second) second = sc
        }
        return if (best >= 0 && bestScore >= TREBLE_MIN_SCORE) Detection(best, bestScore, bestScore - second) else null
    }

    private fun detectFull(spec: Spectrum, targetsHz: DoubleArray, bs: DoubleArray, referenceMedian: Double = 0.0, minTop: Double = 8.0): Detection? {
        require(targetsHz.size == LAST - FIRST + 1 && bs.size == targetsHz.size)
        val mag = spec.magnitude
        val binHz = spec.binHz

        val loBin = (50.0 / binHz).toInt().coerceAtLeast(2)
        val hiBin = (5000.0 / binHz).toInt().coerceAtMost(mag.size - 2)
        if (hiBin <= loBin) return null
        val floor = (if (referenceMedian > 0.0) referenceMedian else median(mag, loBin, hiBin)) + 1e-18

        val peaks = pickPeaks(mag, binHz, floor, minTop) ?: return null
        if (peaks.isEmpty()) return null

        var bestMidi = -1
        var bestScore = Double.NEGATIVE_INFINITY
        var secondScore = Double.NEGATIVE_INFINITY
        for (i in targetsHz.indices) {
            val f0 = targetsHz[i]
            var score = Double.NEGATIVE_INFINITY
            for (mult in B_VARIANTS) {
                val s = scoreKey(peaks, f0, bs[i] * mult)
                if (s > score) score = s
            }
            if (score > bestScore) { secondScore = bestScore; bestScore = score; bestMidi = FIRST + i }
            else if (score > secondScore) secondScore = score
        }
        // Kontrola oktawy w dół: w basie podstawowa bywa cicha, a drugi alikwot najsilniejszy. Jeśli
        // klawisz oktawę niżej ma prawie taki sam wynik i w widmie są piki w nieparzystych
        // wielokrotnościach jego podstawowej (1,5 i 2,5 razy f0 wybranego), to jest to ten niższy.
        if (bestMidi - 12 >= FIRST) {
            val lowIdx = bestMidi - 12 - FIRST
            val lowScore = B_VARIANTS.maxOf { scoreKey(peaks, targetsHz[lowIdx], bs[lowIdx] * it) }
            val f = targetsHz[bestMidi - FIRST]
            val odd = peaks.any { p ->
                p.rel >= 0.08 && listOf(1.5, 2.5).any { m -> abs(1200.0 * ln(p.freq / (m * f)) / LN2) < 25.0 }
            }
            if (odd && lowScore >= bestScore - 0.4 && lowScore >= MIN_SCORE) {
                return Detection(bestMidi - 12, lowScore, 0.0)
            }
        }
        return if (bestMidi >= 0 && bestScore >= MIN_SCORE) Detection(bestMidi, bestScore, bestScore - secondScore) else null
    }

    /** Do diagnostyki: piki branane pod uwagę (częstotliwość, amplituda względna). */
    fun debugPeaks(spec: Spectrum, referenceMedian: Double): List<Pair<Double, Double>> {
        val pk = pickPeaks(spec.magnitude, spec.binHz, referenceMedian, 0.0) ?: return emptyList()
        return pk.map { it.freq to it.rel }
    }

    /** Do testów i diagnostyki: wynik każdego klawisza (malejąco). */
    fun ranking(spec: Spectrum, targetsHz: DoubleArray, bs: DoubleArray, referenceMedian: Double = 0.0): List<Pair<Int, Double>> {
        val mag = spec.magnitude
        val binHz = spec.binHz
        val loBin = (50.0 / binHz).toInt().coerceAtLeast(2)
        val hiBin = (5000.0 / binHz).toInt().coerceAtMost(mag.size - 2)
        val floor = (if (referenceMedian > 0.0) referenceMedian else median(mag, loBin, hiBin)) + 1e-18
        val peaks = pickPeaks(mag, binHz, floor, 0.0) ?: return emptyList()
        return targetsHz.indices.map { i ->
            FIRST + i to B_VARIANTS.maxOf { scoreKey(peaks, targetsHz[i], bs[i] * it) }
        }.sortedByDescending { it.second }
    }

    private fun scoreKey(peaks: List<Peak>, f0: Double, b: Double): Double {
        // Dyszkant jest rozciągnięty ponad stroik równomierny (nawet +40 ct przy C8): tolerancja rośnie.
        val tol = if (f0 > 1000.0) TOLERANCE_CENTS + 30.0 * minOf(1.0, (f0 - 1000.0) / 3000.0) else TOLERANCE_CENTS
        var explained = 0.0
        var unexplained = 0.0
        var fundamental = false
        var lowestStrongN = 99
        var strongestN = 0
        for (p in peaks) {
            val r = p.freq / f0
            if (r < 0.7) { if (p.rel >= UNEXPLAINED_MIN_REL) unexplained += p.w; continue }       // poniżej podstawowej: nie należy do tej struny
            val nEst = r.roundToInt()
            if (nEst > MAX_PARTIAL + 1) continue                // wysokie alikwoty: nie oceniamy
            var bestD = Double.MAX_VALUE
            var bestN = 0
            for (n in (nEst - 1)..(nEst + 1)) {
                if (n < 1 || n > MAX_PARTIAL) continue
                val expected = n * f0 * sqrt(1.0 + b * n * n)
                val d = abs(1200.0 * ln(p.freq / expected) / LN2)
                if (d < bestD) { bestD = d; bestN = n }
            }
            if (bestN > 0 && bestD <= tol) {
                explained += p.w
                if (bestN == 1 && p.rel >= FUNDAMENTAL_MIN_REL) fundamental = true
                if (p.rel >= 0.3 && bestN < lowestStrongN) lowestStrongN = bestN
                if (p.rel >= 0.999) strongestN = bestN
            } else if (p.rel >= UNEXPLAINED_MIN_REL) {
                unexplained += p.w
            }
        }
        var score = explained - UNEXPLAINED_PENALTY * unexplained + (if (fundamental) FUNDAMENTAL_BONUS else 0.0)
        // Silny pik jako wysoki alikwot klawisza powyżej C3 (u którego podstawowa i niskie alikwoty
        // zawsze są słyszalne) jest nieprawdopodobny: to oktawowa pomyłka.
        val highN = maxOf(if (lowestStrongN <= MAX_PARTIAL) lowestStrongN else 0, strongestN)
        if (f0 >= 130.0 && highN >= 4) score -= 0.5 * (highN - 3)
        // W dyszkancie podstawowa jest najsilniejsza albo druga: najsilniejszy trzeci alikwot to pomyłka o kwintę i oktawę (B5 zamiast F7).
        else if (f0 >= 500.0 && highN == 3) score -= 0.7
        return score
    }

    private val LN2 = ln(2.0)

    private fun median(a: DoubleArray, from: Int, to: Int): Double {
        val copy = a.copyOfRange(from, to + 1)
        copy.sort()
        return copy[copy.size / 2]
    }

    private const val LOCAL_SNR = 12.0

    private fun amaxLocalRatio(mag: DoubleArray, binHz: Double, f: Double, amp: Double): Double {
        val lo = (f * 0.7 / binHz).toInt().coerceAtLeast(2)
        val hi = (f * 1.3 / binHz).toInt().coerceAtMost(mag.size - 2)
        if (hi - lo < 8) return Double.MAX_VALUE
        return amp / (median(mag, lo, hi) + 1e-18)
    }

    private fun pickPeaks(mag: DoubleArray, binHz: Double, floor: Double, minTop: Double, minHz: Double = 0.0): List<Peak>? {
        val lo = (maxOf(MIN_FREQ, minHz) / binHz).toInt().coerceAtLeast(2)
        val hi = (MAX_FREQ / binHz).toInt().coerceAtMost(mag.size - 3)
        val raw = ArrayList<Pair<Double, Double>>()   // (częstotliwość, amplituda)
        for (j in lo..hi) {
            val v = mag[j]
            if (v > mag[j - 1] && v >= mag[j + 1] && v > floor * PEAK_THRESHOLD) {
                val a = ln(mag[j - 1] + 1e-12)
                val b = ln(v + 1e-12)
                val c = ln(mag[j + 1] + 1e-12)
                val d = a - 2 * b + c
                val delta = if (abs(d) < 1e-12) 0.0 else 0.5 * (a - c) / d
                raw += (j + delta) * binHz to v
            }
        }
        raw.sortByDescending { it.second }
        // Piki leżące w odległości do MERGE_CENTS od silniejszego (struny chóru, listki boczne,
        // dudnienia) to jeden alikwot - zostaje najsilniejszy.
        val merged = ArrayList<Pair<Double, Double>>()
        for (pk in raw) {
            if (merged.size >= MAX_PEAKS) break
            if (merged.none { abs(1200.0 * ln(pk.first / it.first) / LN2) < MERGE_CENTS }) merged += pk
        }
        val amax0 = merged.firstOrNull()?.second ?: return null
        val strongestHz = merged.first().first
        // Brum sieciowy i szum pokoju (ok. 40/120 Hz) nie należą do wysokiej nuty: gdy w widmie jest
        // wyraźny pik powyżej 1 kHz (nuta dyszkantu) albo najsilniejszy pik jest wysoki, piki poniżej
        // HUM_BELOW_HZ są pomijane.
        val highStrong = merged.any { it.first >= 1000.0 && it.second >= 0.5 * amax0 }
        // Najwyższy dyszkant (powyżej 2 kHz) brzmi prawie czystym tonem; niższe, słabsze piki to
        // resztki wybrzmiewających wcześniej nut i rezonanse, nie jego alikwoty.
        val afterHum = merged.filter {
            !(it.first < HUM_BELOW_HZ && (highStrong || (it.second < 0.7 * amax0 && strongestHz > 400.0)))
        }
        val top = afterHum.firstOrNull()
        val kept = if (top != null && top.first >= 2000.0) {
            afterHum.filter { !(it.first < 0.6 * top.first && it.second < 0.8 * top.second) }
        } else afterHum
        val amax = kept.firstOrNull()?.second ?: return null
        if (amax < floor * minTop) return null           // za cicho: to tło, nie dźwięk
        // Lokalnie (+-30% częstotliwości) pik musi też wyraźnie wystawać ponad szum wokół siebie:
        // szum pokoju jest barwny, więc globalna mediana nie wystarcza dla niskich częstotliwości.
        if (amaxLocalRatio(mag, binHz, kept.first().first, amax) < LOCAL_SNR) return null
        return kept.map { Peak(it.first, it.second / amax, (it.second / amax).pow(0.6)) }
            .filter { it.rel >= MIN_REL }
    }
}
