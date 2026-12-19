package pl.strojenie.fortepianow.engine

import kotlin.math.*

/** Przeliczenia częstotliwość <-> centy <-> nuty. */
object Pitch {
    /** Odchylenie f względem fRef w centach. */
    fun cents(f: Double, fRef: Double): Double = 1200.0 * ln(f / fRef) / ln(2.0)

    /** Częstotliwość nuty MIDI (A4 = 69) przy zadanym A4. */
    fun midiToHz(midi: Int, a4: Double = 440.0): Double = a4 * 2.0.pow((midi - 69) / 12.0)

    /** Numer MIDI dla fortepianu: klawisz 1..88 -> MIDI 21..108. */
    fun keyToMidi(key: Int): Int = key + 20

    private val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    fun noteName(midi: Int): String = names[midi % 12] + (midi / 12 - 1)
}

/** FFT radix-2 (in-place) z tablicami obrotów liczonymi raz dla danego rozmiaru. Rozmiar musi być potęgą dwójki. */
object Fft {
    private class Plan(n: Int) {
        val cos = DoubleArray(n / 2) { cos(-2.0 * PI * it / n) }
        val sin = DoubleArray(n / 2) { sin(-2.0 * PI * it / n) }
        val rev = IntArray(n).also { r ->
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                r[i] = j
            }
        }
    }
    private val plans = HashMap<Int, Plan>()
    @Synchronized private fun plan(n: Int): Plan = plans.getOrPut(n) { Plan(n) }

    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n and (n - 1) == 0) { "Rozmiar FFT musi być potęgą 2" }
        val pl = plan(n)
        val rev = pl.rev
        for (i in 1 until n) {
            val j = rev[i]
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        val c = pl.cos; val sn = pl.sin
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val step = n / len
            var i = 0
            while (i < n) {
                var tw = 0
                for (k in i until i + half) {
                    val cr = c[tw]; val ci = sn[tw]
                    val m = k + half
                    val vr = re[m] * cr - im[m] * ci
                    val vi = re[m] * ci + im[m] * cr
                    re[m] = re[k] - vr; im[m] = im[k] - vi
                    re[k] += vr; im[k] += vi
                    tw += step
                }
                i += len
            }
            len = len shl 1
        }
    }

    private val twiddles = HashMap<Int, Pair<DoubleArray, DoubleArray>>()
    /** cos i sin(-2*pi*k/n), k < n/2 (z pamięci podręcznej). */
    @Synchronized fun twiddle(n: Int): Pair<DoubleArray, DoubleArray> = twiddles.getOrPut(n) {
        DoubleArray(n / 2) { cos(-2.0 * PI * it / n) } to DoubleArray(n / 2) { sin(-2.0 * PI * it / n) }
    }

    private val windows = HashMap<Int, DoubleArray>()
    /** Okno Hanna o długości n (z pamięci podręcznej; nie modyfikować). */
    @Synchronized fun hann(n: Int): DoubleArray = windows.getOrPut(n) {
        DoubleArray(n) { if (n > 1) 0.5 - 0.5 * cos(2.0 * PI * it / (n - 1)) else 1.0 }
    }

    private var scratchRe = DoubleArray(0)
    private var scratchIm = DoubleArray(0)
    /** Bufory robocze (jeden wątek analizy naraz); zwracane wyzerowane. */
    @Synchronized fun scratch(n: Int): Pair<DoubleArray, DoubleArray> {
        if (scratchRe.size != n) { scratchRe = DoubleArray(n); scratchIm = DoubleArray(n) }
        else { java.util.Arrays.fill(scratchRe, 0.0); java.util.Arrays.fill(scratchIm, 0.0) }
        return scratchRe to scratchIm
    }
}

/** Widmo amplitudowe z oknem Hanna. */
class Spectrum(val sampleRate: Double, val magnitude: DoubleArray) {
    val binHz: Double get() = sampleRate / (magnitude.size * 2)

    companion object {
        /** Rozmiar FFT dla okna o [len] próbkach: ok. 4x dopełnienie zerami (dokładna interpolacja piku), 16384..65536. */
        fun sizeFor(len: Int, maxSize: Int = 1 shl 16): Int {
            var n = 1 shl 14
            while (n < len * 4 && n < maxSize) n = n shl 1
            return n
        }

        fun from(samples: DoubleArray, sampleRate: Double, fftSize: Int = 1 shl 16): Spectrum {
            // Sygnał rzeczywisty: FFT o połowę mniejsze (parzyste próbki jako część rzeczywista, nieparzyste jako urojona).
            val h = fftSize / 2
            val (re, im) = Fft.scratch(h)
            val n = min(samples.size, fftSize)
            val w = Fft.hann(n)
            val pairs = n / 2
            for (i in 0 until pairs) {
                re[i] = samples[2 * i] * w[2 * i]
                im[i] = samples[2 * i + 1] * w[2 * i + 1]
            }
            if (n and 1 == 1) re[pairs] = samples[n - 1] * w[n - 1]
            Fft.transform(re, im)
            val (wc, ws) = Fft.twiddle(fftSize)
            val mask = h - 1
            val mag = DoubleArray(h)
            for (k in 0 until h) {
                val j = (h - k) and mask
                val ar = 0.5 * (re[k] + re[j]); val ai = 0.5 * (im[k] - im[j])
                val br = 0.5 * (im[k] + im[j]); val bi = -0.5 * (re[k] - re[j])
                val xr = ar + wc[k] * br - ws[k] * bi
                val xi = ai + wc[k] * bi + ws[k] * br
                mag[k] = sqrt(xr * xr + xi * xi)
            }
            return Spectrum(sampleRate, mag)
        }

        /**
         * Widma dwóch sygnałów rzeczywistych jednym FFT (jeden w części rzeczywistej, drugi w urojonej),
         * dwa razy taniej niż dwa osobne przeliczenia. Wyniki takie same jak z [from].
         */
        fun pair(a: DoubleArray, b: DoubleArray, sampleRate: Double, fftSize: Int = 1 shl 16): Pair<Spectrum, Spectrum> {
            val (re, im) = Fft.scratch(fftSize)
            val na = min(a.size, fftSize); val nb = min(b.size, fftSize)
            val wa = Fft.hann(na); val wb = Fft.hann(nb)
            for (i in 0 until na) re[i] = a[i] * wa[i]
            for (i in 0 until nb) im[i] = b[i] * wb[i]
            Fft.transform(re, im)
            val h = fftSize / 2
            val ma = DoubleArray(h); val mb = DoubleArray(h)
            val mask = fftSize - 1
            for (k in 0 until h) {
                val j = (fftSize - k) and mask
                val xr = re[k] + re[j]; val xi = im[k] - im[j]
                val yr = im[k] + im[j]; val yi = re[j] - re[k]
                ma[k] = 0.5 * sqrt(xr * xr + xi * xi)
                mb[k] = 0.5 * sqrt(yr * yr + yi * yi)
            }
            return Spectrum(sampleRate, ma) to Spectrum(sampleRate, mb)
        }
    }

    /** Szczyt w oknie [fLo, fHi] z interpolacją paraboliczną (na logarytmie amplitudy). */
    fun peak(fLo: Double, fHi: Double): Peak? {
        val lo = max(1, (fLo / binHz).toInt())
        val hi = min(magnitude.size - 2, ceil(fHi / binHz).toInt())
        if (hi <= lo) return null
        var best = lo
        for (i in lo..hi) if (magnitude[i] > magnitude[best]) best = i
        if (best <= 1 || best >= magnitude.size - 2) return null
        val a = ln(magnitude[best - 1] + 1e-12)
        val b = ln(magnitude[best] + 1e-12)
        val c = ln(magnitude[best + 1] + 1e-12)
        val denom = a - 2 * b + c
        val delta = if (abs(denom) < 1e-12) 0.0 else 0.5 * (a - c) / denom
        return Peak((best + delta) * binHz, magnitude[best])
    }

    /** Mediana amplitudy w paśmie [fLo, fHi] - poziom szumu niezależny od pojedynczych alikwotów. */
    fun medianMagnitude(fLo: Double, fHi: Double): Double {
        val lo = max(2, (fLo / binHz).toInt())
        val hi = min(magnitude.size - 2, (fHi / binHz).toInt())
        if (hi <= lo) return 0.0
        val copy = magnitude.copyOfRange(lo, hi + 1)
        copy.sort()
        return copy[copy.size / 2]
    }

    /** Średnia amplituda w oknie - do oceny szumu tła. */
    fun noiseFloor(fLo: Double, fHi: Double): Double {
        val lo = max(1, (fLo / binHz).toInt())
        val hi = min(magnitude.size - 1, (fHi / binHz).toInt())
        if (hi <= lo) return 0.0
        var s = 0.0
        for (i in lo..hi) s += magnitude[i]
        return s / (hi - lo + 1)
    }
}

data class Peak(val freq: Double, val amplitude: Double)

data class Partial(val n: Int, val freq: Double, val amplitude: Double)

data class StringAnalysis(
    val f0: Double,                 // częstotliwość podstawowa po uwzględnieniu nieharmoniczności
    val inharmonicityB: Double,     // współczynnik B w f_n = n f0 sqrt(1 + B n^2)
    val partials: List<Partial>,
    val snr: Double,                // najsilniejszy alikwot / mediana widma (jakość pomiaru)
    val residualCents: Double = 0.0,   // RMS reszt dopasowania modelu nieharmoniczności (ct)
    val droppedPartials: Int = 0       // liczba odrzuconych, zaburzonych alikwotów
)

object InharmonicityAnalyzer {

    /** Przy dwóch-trzech alikwotach używamy B z modelu, ale nie większego niż to. */
    private const val MAX_FIXED_B = 1e-3

    /** f0 ze średniej ważonej amplitudą (f_n/n)/sqrt(1+B n^2) przy stałym B. */
    private fun fixedB(parts: List<Partial>, b: Double): Double {
        var sw = 0.0; var s = 0.0
        for (p in parts) {
            val w = ln(1 + p.amplitude)
            sw += w
            s += w * (p.freq / p.n) / sqrt(1 + b * p.n * p.n)
        }
        return s / sw
    }

    /** Najwyższe B, jakie uznajemy za wiarygodne (fortepiany: do ok. 1e-2 w ekstremalnej górze). */
    const val MAX_PLAUSIBLE_B = 0.03

    /**
     * Mierzy współczynnik B pojedynczej struny.
     * @param approxF0 przybliżona częstotliwość (np. z temperacji lub z poprzedniego pomiaru)
     * @param maxPartials liczba alikwotów branych pod uwagę
     * @param searchCents zakres szukania alikwotów wokół oczekiwanej pozycji (±centy); przy
     *        mocno odstrojonym instrumencie (podniesienie stroju) trzeba go poszerzyć do ok. 60
     * @param priorB spodziewane B (z pomiarów lub modelu). Dzięki niemu w dyszkancie, gdzie B jest
     *        duże, alikwoty nie wypadają poza okno szukania. Wynik od niego nie zależy, o ile
     *        znaleziono co najmniej dwa alikwoty.
     *
     * Alikwoty dodawane są stopniowo (3, 5, 8, 12, 16): po każdej rundzie f0 i B są dopasowywane
     * ponownie, więc kolejne alikwoty szukane są już w dobrze przewidzianych miejscach.
     * Wystarczą dwa alikwoty (wysoki dyszkant ma ich mało) - wtedy B wynika z ich stosunku.
     */
    fun analyze(
        spec: Spectrum, approxF0: Double, maxPartials: Int = 16, searchCents: Double = 20.0,
        priorB: Double = 0.0
    ): StringAnalysis? {
        var f0 = approxF0
        var b = priorB
        var found = emptyList<Partial>()
        var residual = 0.0
        var dropped = 0
        var lastList = emptyList<Partial>()
        val nyquist = spec.sampleRate / 2 * 0.95

        for ((round, limit) in intArrayOf(3, 5, 8, 12, 16).withIndex()) {
            val maxN = min(limit, maxPartials)
            val list = ArrayList<Partial>()
            for (n in 1..maxN) {
                val expected = n * f0 * sqrt(1 + b * n * n)
                if (expected > nyquist) break
                // W pierwszej rundzie okno rośnie o niepewność B (1731 ct * B * n^2), by nie zgubić alikwotów.
                val uncertainty = if (found.isEmpty()) min(60.0, 1731.0 * priorB * n * n) else 0.0
                val tol = max(spec.binHz * 3, expected * (2.0.pow((searchCents + uncertainty) / 1200.0) - 1.0))
                val p = spec.peak(expected - tol, expected + tol) ?: continue
                val floor = spec.noiseFloor(expected * 0.8, expected * 1.2)
                if (p.amplitude > floor * 6) list += Partial(n, p.freq, p.amplitude)
            }
            lastList = list
            if (list.size >= 4) {
                val rf = robustFit(list) ?: return null
                if (rf.b > MAX_PLAUSIBLE_B) return null
                f0 = rf.f0; b = rf.b
                found = rf.kept
                residual = rf.rmsCents; dropped = rf.dropped
            } else if (list.size >= 2) {
                // Kilka alikwotów (dyszkant, bas z nieobecnymi niskimi): z dwóch-trzech punktów nie da się
                // wiarygodnie wyznaczyć B (błąd rośnie lawinowo), więc B zostaje z modelu, a f0 wynika
                // ze średniej ważonej. Wynik jest stabilny i nie "ucieka" przy zakłóconym alikwocie.
                val bFix = priorB.coerceAtMost(MAX_FIXED_B)
                val top = list.maxOf { it.amplitude }
                val strong = list.filter { it.amplitude >= 0.2 * top }   // szumowe "alikwoty" odpadają
                f0 = fixedB(strong, bFix); b = bFix
                found = strong
                residual = 0.0; dropped = 0
            } else if (found.isNotEmpty()) {
                break      // po udanym dopasowaniu brak nowych alikwotów: kończymy
            }
            // Brak dwóch alikwotów w tej rundzie: szukamy dalej (bas bez podstawowej, np. A0,
            // ma pierwsze słyszalne alikwoty dopiero od 4.).
        }
        if (found.isEmpty()) {
            // Dyszkant: słychać tylko podstawową. B jest tam małe, więc f0 wynika z jednego piku
            // (błąd poprawki nieharmoniczności dla n = 1 to ułamek centa).
            val one = lastList.firstOrNull { it.n == 1 } ?: return null
            val f0One = one.freq / sqrt(1 + priorB.coerceAtMost(MAX_FIXED_B))
            val noiseOne = spec.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)
            return StringAnalysis(f0One, priorB, listOf(one), one.amplitude / noiseOne, 0.0, 0)
        }
        if (found.isEmpty()) return null
        val strongest = found.maxOf { it.amplitude }
        // Szum: mediana widma w paśmie użytecznym (odporna na same alikwoty, w odróżnieniu od średniej).
        val noise = spec.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)
        return StringAnalysis(f0, b, found, strongest / noise, residual, dropped)
    }

    /**
     * Regresja liniowa: (f_n / n)^2 = f0^2 + f0^2 B n^2  ->  y = a + c x, x = n^2.
     * Ważona amplitudą, aby słabe alikwoty nie psuły dopasowania.
     */
    private fun fit(parts: List<Partial>): Pair<Double, Double>? {
        var sw = 0.0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (p in parts) {
            val w = ln(1 + p.amplitude)
            val x = (p.n * p.n).toDouble()
            val y = (p.freq / p.n).pow(2)
            sw += w; sx += w * x; sy += w * y; sxx += w * x * x; sxy += w * x * y
        }
        val d = sw * sxx - sx * sx
        if (abs(d) < 1e-9) return null
        val c = (sw * sxy - sx * sy) / d
        val a = (sy - c * sx) / sw
        if (a <= 0) return null
        val f0 = sqrt(a)
        val b = (c / a).coerceAtLeast(0.0)
        return f0 to b
    }

    private class RobustFit(
        val f0: Double, val b: Double, val kept: List<Partial>, val rmsCents: Double, val dropped: Int
    )

    private const val TRIM_THRESHOLD_CENTS = 1.5   // alikwot odstający od modelu o więcej niż to jest odrzucany
    private const val MIN_KEEP = 5
    private const val MAX_DROP = 3

    /** Reszty dopasowania w centach: zmierzona częstotliwość alikwotu względem modelu. */
    private fun residuals(parts: List<Partial>, f0: Double, b: Double): List<Double> =
        parts.map { 1200.0 * ln(it.freq / (it.n * f0 * sqrt(1 + b * it.n * it.n))) / ln(2.0) }

    /**
     * Dopasowanie z odrzucaniem zaburzonych alikwotów (np. przez dudnienia strun chóru):
     * najgorszy alikwot jest usuwany, dopóki jego reszta przekracza próg (do MAX_DROP usunięć,
     * zostaje co najmniej MIN_KEEP). Czyste struny nie są ruszane.
     */
    private fun robustFit(parts: List<Partial>): RobustFit? {
        val cur = parts.toMutableList()
        var r = fit(cur) ?: return null
        var dropped = 0
        while (dropped < MAX_DROP && cur.size > MIN_KEEP) {
            val res = residuals(cur, r.first, r.second)
            val worst = res.indices.maxByOrNull { abs(res[it]) } ?: break
            if (abs(res[worst]) <= TRIM_THRESHOLD_CENTS) break
            cur.removeAt(worst)
            r = fit(cur) ?: return null
            dropped++
        }
        val res = residuals(cur, r.first, r.second)
        var sum = 0.0
        for (v in res) sum += v * v
        return RobustFit(r.first, r.second, cur, sqrt(sum / res.size), dropped)
    }
}

/**
 * Stabilizacja odczytu: mediana z ostatnich [size] pomiarów (odrzuca pojedyncze odstające wartości),
 * a następnie wygładzanie wykładnicze [alpha]. Sama mediana z wielu próbek zwraca wartości "schodkowo"
 * i spóźnia się o ponad sekundę, więc drobne ruchy kołka (ułamki centa) były słabo widoczne.
 */
class ReadingSmoother(private val size: Int = 3, private val alpha: Double = 0.6) {
    private val buf = ArrayDeque<Double>()
    private var ema: Double? = null
    fun add(v: Double): Double {
        buf.addLast(v)
        if (buf.size > size) buf.removeFirst()
        val s = buf.sorted()
        val med = s[s.size / 2]
        val e = ema?.let { it + alpha * (med - it) } ?: med
        ema = e
        return e
    }
    fun reset() { buf.clear(); ema = null }

    /** Czy jest już wartość poprzednia (od niej zaczyna się szybkie wygładzanie). */
    val hasValue: Boolean get() = ema != null

    /**
     * Lekkie wygładzanie do śledzenia na żywo: bez mediany (która opóźnia o jeden odczyt), tylko średnia wykładnicza.
     * Odczyt jest już liczony z krótkiego okna z kilku alikwotów, więc szum jest rzędu setnych centa.
     */
    fun addLight(v: Double, alpha: Double = 0.85): Double {
        buf.clear(); buf.addLast(v)
        val e = ema?.let { it + alpha * (v - it) } ?: v
        ema = e
        return e
    }
}

/** Dudnienia: częstotliwość dudnień (Hz) między dwoma strunami / alikwotami. */
object Beats {
    fun beatHz(f1: Double, f2: Double): Double = abs(f1 - f2)

    /** Dudnienia między n-tym alikwotem nuty niższej a m-tym nuty wyższej (np. oktawa 2:1). */
    fun partialBeat(fLow: Double, bLow: Double, n: Int, fHigh: Double, bHigh: Double, m: Int): Double {
        val a = n * fLow * sqrt(1 + bLow * n * n)
        val c = m * fHigh * sqrt(1 + bHigh * m * m)
        return abs(a - c)
    }
}
