package pl.strojenie.fortepianow.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

enum class UnisonStatus { OK, NO_SIGNAL, TOO_SHORT, CLIPPING }

/** Rozdzielona składowa częstotliwościowa: odchylenie od częstotliwości środkowej (Hz). */
data class UnisonLine(val offsetHz: Double, val relAmplitude: Double)

data class UnisonResult(
    val centerHz: Double,             // częstotliwość analizowanego alikwotu (cel)
    val beating: Boolean,             // czy struny wyraźnie dudnią
    val beatHz: Double,               // dominująca częstotliwość dudnień przy tym alikwocie
    val beatReliable: Boolean,        // czy wartość beatHz jest wiarygodna (>= 1,5 cyklu w nagraniu)
    val lines: List<UnisonLine>,      // rozdzielone składowe, od najniższej
    val modulationDepth: Double,      // głębokość modulacji obwiedni (0 = brak)
    val segmentSeconds: Double        // długość użytego odcinka dźwięku
) {
    /** Odchylenie składowej od celu w centach. */
    fun lineCents(line: UnisonLine): Double = Pitch.cents(centerHz + line.offsetHz, centerHz)
}

data class UnisonOutcome(val status: UnisonStatus, val result: UnisonResult? = null)

/**
 * Analiza unisonu (chóru strun) z jednego nagrania ok. 4 s.
 *
 * 1. Wybrany alikwot jest przesuwany do pasma podstawowego i filtrowany (okno Hanna 0,1 s).
 * 2. Z odcinka od końca ataku do zaniku wyznaczane są: głębokość modulacji obwiedni (czy są
 *    dudnienia), dominująca częstotliwość dudnień oraz rozdzielone składowe widma.
 *
 * Granice (z walidacji na sygnałach syntetycznych):
 *  - dudnienia >= ok. 0,5 Hz: błąd poniżej 5%; poniżej ok. 0,4 Hz wartość jest niewiarygodna,
 *  - składowe rozdzielane są dobrze przy odstępie >= ok. 0,8 Hz; bliższe mogą się zlewać,
 *  - przy krótkim dźwięku (np. góra klawiatury) wynik jest oznaczany jako przybliżony.
 */
object UnisonAnalyzer {
    const val HOP_SEC = 0.005
    const val WIN_SEC = 0.1
    const val SKIP_SEC = 0.15          // pomijany atak (uderzenie młoteczka)
    const val MIN_SEGMENT_SEC = 1.0
    const val SIGNAL_GATE = 2e-3       // minimalny poziom obwiedni alikwotu (pełna skala = 1)
    const val DEPTH_THRESHOLD = 0.2    // powyżej: struny dudnią
    private const val NFFT = 1 shl 14

    private class Baseband(val re: DoubleArray, val im: DoubleArray, val rate: Double)

    fun analyze(samples: DoubleArray, sampleRate: Double, centerHz: Double): UnisonOutcome {
        val bb = baseband(samples, sampleRate, centerHz)
        val count = bb.re.size
        if (count < 10) return UnisonOutcome(UnisonStatus.TOO_SHORT)

        val env = DoubleArray(count) { hypot(bb.re[it], bb.im[it]) }
        val peak = env.maxOrNull() ?: 0.0
        if (peak < SIGNAL_GATE) return UnisonOutcome(UnisonStatus.NO_SIGNAL)

        val rate = bb.rate
        val start = env.indexOfFirst { it > 0.3 * peak } + (SKIP_SEC * rate).toInt()
        val end = env.indexOfLast { it > 0.03 * peak } + 1
        if (end - start < (MIN_SEGMENT_SEC * rate).toInt()) return UnisonOutcome(UnisonStatus.TOO_SHORT)

        val segEnv = env.copyOfRange(start, end)
        val segRe = bb.re.copyOfRange(start, end)
        val segIm = bb.im.copyOfRange(start, end)
        val seconds = segEnv.size / rate

        val depth = modulationDepth(segEnv)
        val beatHz = dominantBeat(segEnv, rate)
        val lines = resolveLines(segRe, segIm, rate)
        val beating = depth > DEPTH_THRESHOLD
        val reliable = beating && beatHz >= 0.45 && seconds * beatHz >= 1.5

        return UnisonOutcome(
            UnisonStatus.OK,
            UnisonResult(centerHz, beating, beatHz, reliable, lines, depth, seconds)
        )
    }

    /** Mieszanie do pasma podstawowego + filtr Hanna + decymacja. */
    private fun baseband(x: DoubleArray, sr: Double, fc: Double): Baseband {
        val n = x.size
        val w = (sr * WIN_SEC).toInt()
        val h = (sr * HOP_SEC).toInt()
        if (n < w + h) return Baseband(DoubleArray(0), DoubleArray(0), sr / h)

        val zr = DoubleArray(n)
        val zi = DoubleArray(n)
        val dphi = 2.0 * PI * fc / sr
        for (i in 0 until n) {
            val ph = dphi * i
            zr[i] = x[i] * cos(ph)
            zi[i] = -x[i] * sin(ph)
        }
        val win = DoubleArray(w) { 0.5 - 0.5 * cos(2.0 * PI * (it + 0.5) / w) }
        val sum = win.sum()
        for (k in 0 until w) win[k] /= sum

        val count = (n - w) / h + 1
        val re = DoubleArray(count)
        val im = DoubleArray(count)
        for (o in 0 until count) {
            val s = o * h
            var ar = 0.0
            var ai = 0.0
            for (k in 0 until w) {
                ar += zr[s + k] * win[k]
                ai += zi[s + k] * win[k]
            }
            re[o] = ar; im[o] = ai
        }
        return Baseband(re, im, sr / h)
    }

    /** ln(obwiednia) z usuniętym trendem liniowym (zanik dźwięku). */
    private fun logDetrended(env: DoubleArray): DoubleArray {
        val n = env.size
        val y = DoubleArray(n) { ln(env[it] + 1e-12) }
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (k in 0 until n) {
            sx += k; sy += y[k]; sxx += k.toDouble() * k; sxy += k * y[k]
        }
        val d = n * sxx - sx * sx
        val slope = if (abs(d) < 1e-12) 0.0 else (n * sxy - sx * sy) / d
        val icpt = (sy - slope * sx) / n
        for (k in 0 until n) y[k] -= slope * k + icpt
        return y
    }

    private fun modulationDepth(env: DoubleArray): Double {
        val y = logDetrended(env)
        var s = 0.0
        for (v in y) s += v * v
        return sqrt(s / y.size)
    }

    /** Dominująca częstotliwość zmian obwiedni w zakresie 0,15-25 Hz. */
    private fun dominantBeat(env: DoubleArray, rate: Double): Double {
        val y = logDetrended(env)
        val len = y.size
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        for (i in 0 until len) re[i] = y[i] * (0.5 - 0.5 * cos(2.0 * PI * i / (len - 1)))
        Fft.transform(re, im)

        val half = NFFT / 2
        val mag = DoubleArray(half + 1) { hypot(re[it], im[it]) }
        val binHz = rate / NFFT
        val lo = ceil(0.15 / binHz).toInt().coerceAtLeast(2)
        val hi = floor(25.0 / binHz).toInt().coerceAtMost(half - 2)

        var best = -1
        for (i in lo..hi) {
            val isPeak = mag[i] > mag[i - 1] && mag[i] >= mag[i + 1] &&
                mag[i] > mag[i - 2] && mag[i] >= mag[i + 2]
            if (isPeak && (best < 0 || mag[i] > mag[best])) best = i
        }
        if (best < 0) return 0.0
        val a = ln(mag[best - 1] + 1e-18)
        val b = ln(mag[best] + 1e-18)
        val c = ln(mag[best + 1] + 1e-18)
        val d = a - 2 * b + c
        val delta = if (abs(d) < 1e-12) 0.0 else 0.5 * (a - c) / d
        return (best + delta) * binHz
    }

    /** Składowe widma w paśmie podstawowym (znak: dodatni = powyżej celu). */
    private fun resolveLines(segRe: DoubleArray, segIm: DoubleArray, rate: Double): List<UnisonLine> {
        val len = segRe.size
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        for (i in 0 until len) {
            val w = 0.5 - 0.5 * cos(2.0 * PI * i / (len - 1))
            re[i] = segRe[i] * w
            im[i] = segIm[i] * w
        }
        Fft.transform(re, im)
        val mag = DoubleArray(NFFT) { hypot(re[it], im[it]) }
        val maxAll = mag.maxOrNull() ?: return emptyList()
        val binHz = rate / NFFT
        fun at(i: Int) = mag[Math.floorMod(i, NFFT)]

        val found = ArrayList<UnisonLine>()
        for (k in 0 until NFFT) {
            val signedK = if (k < NFFT / 2) k else k - NFFT
            if (abs(signedK * binHz) >= 15.0) continue
            val v = mag[k]
            if (v <= 0.2 * maxAll) continue
            if (v > at(k - 1) && v >= at(k + 1) && v > at(k - 2) && v >= at(k + 2)) {
                val a = ln(at(k - 1) + 1e-18)
                val b = ln(v + 1e-18)
                val c = ln(at(k + 1) + 1e-18)
                val d = a - 2 * b + c
                val delta = if (abs(d) < 1e-12) 0.0 else 0.5 * (a - c) / d
                found += UnisonLine((signedK + delta) * binHz, v / maxAll)
            }
        }
        return found.sortedByDescending { it.relAmplitude }.take(4).sortedBy { it.offsetHz }
    }
}
