package pl.strojenie.fortepianow.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Pik widma unisonu: położenie jednej struny względem częstotliwości docelowej (ct) i jej względna siła (0..1). */
data class UnisonPeak(val cents: Double, val rel: Double)

/**
 * Widmo wysokiej rozdzielczości wokół jednego alikwotu: [values] (0..1) rozłożone równo od -[halfRangeCents]
 * do +[halfRangeCents] względem [centerHz] (alikwot [partial] wg częstotliwości docelowej).
 * [peaks] to rozdzielone struny chóru (do trzech), od najniższej.
 */
class UnisonView(
    val partial: Int,
    val centerHz: Double,
    val halfRangeCents: Double,
    val values: FloatArray,
    val peaks: List<UnisonPeak>,
    val seconds: Double
)

/**
 * Rozdzielanie strun chóru (unisonu) w jednym długim odcinku dźwięku (0,8-3 s).
 *
 * Sygnał mnożony jest przez okno Hanna i przesuwany do pasma podstawowego wokół [centerHz], po czym
 * sumowany w blokach (decymacja). Widmo liczone jest bezpośrednio na siatce centów (bez
 * zerowego dopełniania całego FFT), więc rozdzielczość zależy tylko od długości odcinka:
 * ok. 1,4/T Hz (T = czas trwania), np. 1 Hz dla 1,5 s. Im wyższy alikwot, tym większy odstęp
 * strun w Hz przy tym samym rozstrojeniu w centach.
 */
object UnisonSpectrum {
    const val HALF_RANGE = 60.0
    const val MIN_SECONDS = 0.8
    private const val GRID = 721
    private const val DECIM = 64
    private const val PEAK_MIN = 0.12

    fun compute(x: DoubleArray, rate: Double, centerHz: Double, partial: Int): UnisonView? {
        val n = x.size
        if (n < MIN_SECONDS * rate || centerHz <= 0.0 || centerHz > 0.4 * rate) return null
        val blocks = n / DECIM
        val re = DoubleArray(blocks)
        val im = DoubleArray(blocks)
        val w0 = 2.0 * PI * centerHz / rate
        val cr = cos(w0)
        val ci = sin(w0)
        for (b in 0 until blocks) {
            val i0 = b * DECIM
            var c = cos(w0 * i0)
            var s = sin(w0 * i0)
            var sr = 0.0
            var si = 0.0
            for (j in 0 until DECIM) {
                val v = x[i0 + j]
                sr += v * c
                si -= v * s
                val nc = c * cr - s * ci
                s = s * cr + c * ci
                c = nc
            }
            val win = 0.5 - 0.5 * cos(2.0 * PI * (i0 + DECIM / 2.0) / n)
            re[b] = sr * win
            im[b] = si * win
        }
        val rd = rate / DECIM
        val mag = DoubleArray(GRID)
        for (g in 0 until GRID) {
            val cents = -HALF_RANGE + 2.0 * HALF_RANGE * g / (GRID - 1)
            val dHz = centerHz * (2.0.pow(cents / 1200.0) - 1.0)
            val om = 2.0 * PI * dHz / rd
            val rc = cos(om)
            val rs = sin(om)
            var c = 1.0
            var s = 0.0
            var ar = 0.0
            var ai = 0.0
            for (b in 0 until blocks) {
                // (re + i im) * (c - i s)
                ar += re[b] * c + im[b] * s
                ai += im[b] * c - re[b] * s
                val nc = c * rc - s * rs
                s = s * rc + c * rs
                c = nc
            }
            mag[g] = hypot(ar, ai)
        }
        var top = 0.0
        for (v in mag) top = max(top, v)
        if (top <= 0.0) return null
        val sorted = mag.sortedArray()
        val median = sorted[GRID / 2]
        if (top < 4.0 * median) return null
        val values = FloatArray(GRID) { (mag[it] / top).toFloat() }

        val found = ArrayList<UnisonPeak>()
        for (g in 2 until GRID - 2) {
            val v = mag[g] / top
            if (v < PEAK_MIN || mag[g] < mag[g - 1] || mag[g] <= mag[g + 1]) continue
            val a = mag[g - 1]
            val b = mag[g]
            val c = mag[g + 1]
            val den = a - 2.0 * b + c
            val off = if (den < 0.0) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
            val cents = -HALF_RANGE + 2.0 * HALF_RANGE * (g + off) / (GRID - 1)
            found.add(UnisonPeak(cents, v))
        }
        val peaks = found.sortedByDescending { it.rel }.take(3).sortedBy { it.cents }
        return UnisonView(partial, centerHz, HALF_RANGE, values, peaks, n / rate)
    }
}
