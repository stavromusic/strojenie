package pl.strojenie.fortepianow.engine

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Czysta synteza tonu wzorcowego (bez zależności od Androida).
 *
 * - faza jest ciągła przy zmianie częstotliwości (brak trzasków),
 * - głośność zmienia się płynnie (stała czasowa ok. 10 ms), więc włączenie i wyciszenie
 *   nie powodują kliknięć.
 */
class ToneSynth(private val sampleRate: Double) {

    @Volatile var frequency: Double = 440.0
    @Volatile var targetGain: Double = 0.0

    private var gain = 0.0
    private var phase = 0.0
    private val smoothing = 1.0 - exp(-1.0 / (0.01 * sampleRate))

    /** True, gdy ton jest wyciszony i nie ma już czego odtwarzać. */
    val isSilent: Boolean get() = targetGain == 0.0 && gain < 1e-4

    fun render(out: DoubleArray) {
        for (i in out.indices) {
            gain += (targetGain - gain) * smoothing
            out[i] = gain * sin(phase)
            phase += 2.0 * PI * frequency / sampleRate
            if (phase > 2.0 * PI) phase -= 2.0 * PI
        }
    }
}
