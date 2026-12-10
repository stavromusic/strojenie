package pl.strojenie.fortepianow.engine

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.min

/**
 * Przechwytywanie dźwięku z mikrofonu do bufora kołowego.
 *
 * Wymaga uprawnienia RECORD_AUDIO (sprawdź i poproś o nie PRZED wywołaniem start()).
 * Do pomiarów używamy źródła UNPROCESSED (API 24+), które omija automatyczną regulację
 * wzmocnienia, redukcję szumów i korekcję - te funkcje fałszują amplitudy alikwotów.
 */
/** Źródło próbek dla analizy: mikrofon albo (w testach) nagrany plik. */
interface AudioSource {
    val sampleRate: Int
    val isWindowFull: Boolean
    val availableSamples: Int
    val clipped: Boolean
    fun latestWindow(length: Int = MicCapture.WINDOW): DoubleArray
}

class MicCapture(
    override val sampleRate: Int = 44100,
    private val preferredDevice: AudioDeviceInfo? = null   // np. zewnętrzny mikrofon USB
) : AudioSource {
    companion object {
        const val WINDOW = 1 shl 16        // 65536 próbek ~ 1,49 s przy 44,1 kHz (pomiar pojedynczej struny)
        const val RING = 1 shl 18          // 262144 próbek ~ 5,9 s (analiza unisonu potrzebuje ok. 4 s)
    }

    private val ring = DoubleArray(RING)
    private var writePos = 0
    private var filled = 0
    private val lock = Any()

    @Volatile private var running = false
    @Volatile var peakLevel = 0.0          // 0..1, szczyt z ostatniego bloku
        private set
    @Volatile override var clipped = false          // true, gdy w ostatnim bloku było przesterowanie
        private set

    private var record: AudioRecord? = null
    private var thread: Thread? = null

    /** Czy bufor jest już pełny (można analizować pełne okno). */
    override val isWindowFull: Boolean get() = synchronized(lock) { filled >= WINDOW }

    /** Liczba próbek zgromadzonych w buforze (maks. RING). */
    override val availableSamples: Int get() = synchronized(lock) { filled }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false
        val bufBytes = max(minBuf, 8192) * 2

        val sources = buildList {
            if (Build.VERSION.SDK_INT >= 24) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }
        var rec: AudioRecord? = null
        for (src in sources) {
            val r = AudioRecord(
                src, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, bufBytes
            )
            if (r.state == AudioRecord.STATE_INITIALIZED) { rec = r; break } else r.release()
        }
        val recorder = rec ?: return false   // wartość stała: bezpieczne użycie także w wątku
        if (Build.VERSION.SDK_INT >= 23 && preferredDevice != null) {
            recorder.setPreferredDevice(preferredDevice)
        }

        synchronized(lock) { writePos = 0; filled = 0 }
        record = recorder
        running = true
        recorder.startRecording()

        thread = Thread({
            val block = ShortArray(2048)
            while (running) {
                val n = recorder.read(block, 0, block.size)
                if (n <= 0) continue
                var peak = 0
                synchronized(lock) {
                    for (i in 0 until n) {
                        val s = block[i].toInt()
                        peak = max(peak, abs(s))
                        ring[writePos] = s / 32768.0
                        writePos = (writePos + 1) % RING
                    }
                    filled = minOf(RING, filled + n)
                }
                peakLevel = peak / 32768.0
                clipped = peak >= 32000
            }
        }, "MicCapture").also { it.priority = Thread.MAX_PRIORITY; it.start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record?.apply { try { stop() } catch (_: IllegalStateException) {}; release() }
        record = null
    }

    /** Kopia ostatnich [length] próbek w kolejności czasowej (domyślnie WINDOW). */
    override fun latestWindow(length: Int): DoubleArray = synchronized(lock) {
        val len = length.coerceIn(1, RING)
        val start = Math.floorMod(writePos - len, RING)
        DoubleArray(len) { ring[(start + it) % RING] }
    }
}

/** Jeden odczyt gotowy do wyświetlenia na ekranie strojenia. */
data class Reading(
    val f0: Double,
    val cents: Double,           // odchylenie od docelowej częstotliwości (po wygładzeniu)
    val inharmonicityB: Double,
    val snr: Double,
    val clipped: Boolean,
    val quality: Quality,
    val residualCents: Double = 0.0,  // jakość dopasowania modelu nieharmoniczności (RMS, ct)
    val midi: Int = 0,                // rozpoznany (lub zablokowany) klawisz; 0 = brak
    val slice: SpectrumSlice? = null,  // wycinek widma do narysowania na ekranie
    val stale: Boolean = false,        // true: odczyt przytrzymany po wybrzmieniu dźwięku
    val partialCount: Int = 0          // ile alikwotów dopasowano (B jest zmierzone dopiero od 4)
)

/**
 * Wycinek widma wokół wybranego alikwotu: [values] (0..1) rozmieszczone równo od -[halfRangeCents]
 * do +[halfRangeCents] względem celu [centerHz]. [peakCents] to położenie zmierzonego alikwotu
 * względem celu (ct).
 */
class SpectrumSlice(
    val partial: Int,
    val centerHz: Double,
    val halfRangeCents: Double,
    val values: FloatArray,
    val peakCents: Double
)

enum class Quality { GOOD, WEAK_SIGNAL, CLIPPING, NO_PITCH }

/**
 * Łączy przechwytywanie, analizę widma i wygładzanie.
 * Wywołuj poll() cyklicznie (np. co 200-300 ms) z wątku roboczego, nie z UI.
 */
class TuningSession(private val capture: AudioSource) {
    private val smoother = ReadingSmoother(7)

    /** Poprawka zegara próbkowania mikrofonu (kalibracja do wzorca 440 Hz); 1.0 = brak poprawki. */
    @Volatile var clockCorrection: Double = 1.0
    private fun rate(): Double = capture.sampleRate * clockCorrection

    companion object {
        /** Minimalny stosunek najsilniejszego alikwotu do mediany widma, by uznać odczyt za dobry. */
        const val MIN_SNR = 12.0
        private const val ONSET_BLOCK = 1024
        private const val MIN_WINDOW = 8192
        private const val PRE_WINDOW = 32768
        private const val ONSET_RATIO = 3.0
        private const val SURE_SCORE = 1.6
        private const val STRONG_ONSET = 5.0
        private const val SURE_MARGIN = 0.5
    }

    /** Okno analizy: [cur] od ostatniego uderzenia, [pre] to dźwięk tuż przed nim (do odjęcia dźwięku wybrzmiewającego). */
    private class Windows(val cur: DoubleArray, val pre: DoubleArray?, val onset: Boolean, val strength: Double = 0.0)

    /**
     * Okno analizy zaczynające się tuż przed ostatnim uderzeniem klawisza. Stałe okno 1,5 s
     * rozcieńczało krótki, szybko gasnący dźwięk (dyszkant) ciszą sprzed uderzenia oraz nowszym
     * szumem; okno od ataku zawiera tylko dźwięk. Gdy dźwięk trwa dłużej niż okno (bas) albo nie
     * wykryto nowego uderzenia, używane jest pełne okno. Dodatkowo zwracany jest fragment sprzed
     * uderzenia: odjęcie jego widma wyłania nowo dodaną nutę spośród wciąż wybrzmiewających.
     */
    private fun analysisWindows(): Windows {
        val full = capture.latestWindow()
        val count = full.size / ONSET_BLOCK
        val rms = DoubleArray(count) { k ->
            var sum = 0.0
            for (i in k * ONSET_BLOCK until (k + 1) * ONSET_BLOCK) sum += full[i] * full[i]
            sqrt(sum / ONSET_BLOCK)
        }
        var maxRms = 0.0
        for (v in rms) if (v > maxRms) maxRms = v
        if (maxRms <= 0.0) return Windows(full, null, false)
        var onset = -1
        for (k in count - 1 downTo 3) {
            if (rms[k] >= 0.25 * maxRms && rms[k] > ONSET_RATIO * rms[k - 3]) { onset = k; break }
        }
        if (onset < 0) return Windows(full, null, false)
        val start = (onset - 1) * ONSET_BLOCK
        val cur = if (full.size - start < MIN_WINDOW) full.copyOfRange(full.size - MIN_WINDOW, full.size)
        else full.copyOfRange(start, full.size)
        val preLen = min(start, PRE_WINDOW)
        val pre = if (preLen >= 4096) full.copyOfRange(start - preLen, start) else null
        return Windows(cur, pre, true, rms[onset] / max(rms[onset - 3], 1e-9))
    }

    /** Widmo nowej nuty: to, co w oknie [cur] doszło ponad dźwięk wybrzmiewający sprzed uderzenia. */
    private fun addedSpectrum(cur: Spectrum, curLen: Int, pre: Spectrum, preLen: Int): Spectrum {
        val out = DoubleArray(cur.magnitude.size)
        val k = curLen.toDouble() / preLen
        for (i in out.indices) out[i] = max(0.0, cur.magnitude[i] - 1.5 * k * pre.magnitude[i])
        return Spectrum(cur.sampleRate, out)
    }

    // Stan automatycznego rozpoznawania klawisza (z histerezą: zmiana wymaga dwóch zgodnych odczytów).
    private var detected: Int? = null
    private var pending: Int? = null
    private var smoothedMidi = -1
    var lastDebug: String = ""

    /**
     * @param approxF0 częstotliwość, której się spodziewamy (z krzywej strojenia)
     * @param targetF0 częstotliwość docelowa, względem której liczymy centy
     */
    fun poll(approxF0: Double, targetF0: Double = approxF0, searchCents: Double = 20.0): Reading? {
        if (!capture.isWindowFull) return null
        if (capture.clipped) {
            return Reading(0.0, 0.0, 0.0, 0.0, true, Quality.CLIPPING)
        }
        val spec = Spectrum.from(analysisWindows().cur, rate())
        // Najpierw wąski zakres (mniej pomyłek); gdy nic nie znajdzie - awaryjnie szeroki (struna
        // odstrojona o więcej niż ok. 20 ct).
        val a = InharmonicityAnalyzer.analyze(spec, approxF0, searchCents = searchCents)
            ?: (if (searchCents < 60.0) InharmonicityAnalyzer.analyze(spec, approxF0, searchCents = 60.0) else null)
            ?: return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH)
        if (a.snr < MIN_SNR) return Reading(a.f0, 0.0, a.inharmonicityB, a.snr, false, Quality.WEAK_SIGNAL)

        val cents = smoother.add(Pitch.cents(a.f0, targetF0))
        return Reading(a.f0, cents, a.inharmonicityB, a.snr, false, Quality.GOOD, a.residualCents)
    }

    /**
     * Pomiar z automatycznym rozpoznawaniem klawisza.
     *
     * @param lockedMidi klawisz zablokowany ręcznie albo null (wtedy klawisz jest rozpoznawany)
     * @param targetsHz  cele podstawowe wszystkich 88 klawiszy (indeks = midi - 21)
     * @param bs         współczynniki B wszystkich 88 klawiszy
     */
    fun pollAuto(
        lockedMidi: Int?, targetsHz: DoubleArray, bs: DoubleArray, searchCents: Double = 20.0
    ): Reading? {
        if (!capture.isWindowFull) return null
        if (capture.clipped) return Reading(0.0, 0.0, 0.0, 0.0, true, Quality.CLIPPING)
        val w = analysisWindows()
        val spec = Spectrum.from(w.cur, rate())
        val rawMedian = spec.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)

        val midi: Int
        if (lockedMidi != null) {
            detected = null
            pending = null
            midi = lockedMidi
        } else {
            val current = detected
            // Nowy klawisz rozpoznajemy tylko po uderzeniu. Bez nowego uderzenia (dźwięk wybrzmiewa,
            // w tle brum, rezonans strun) zostaje poprzednio rozpoznany klawisz: nic nie "przeskakuje".
            // Uderzenie, które wypadło na sam początek okna (za nim prawie nie ma ciszy), jest już stare:
            // to to samo uderzenie, co przed chwilą, tylko z oknem przesuniętym o kolejne ułamki sekundy.
            val newOnset = w.onset && (current == null || (w.pre != null && w.pre.size >= 8192))
            if (!newOnset && current != null) {
                midi = current
            } else if (!newOnset) {
                return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH)
            } else {
                var det: NoteDetector.Detection? = null
                lastDebug = "onset len=${w.cur.size} pre=${w.pre?.size} str=${w.strength}"
                if (w.pre != null) {
                    val pre = Spectrum.from(w.pre, rate())
                    det = NoteDetector.detect(addedSpectrum(spec, w.cur.size, pre, w.pre.size), targetsHz, bs, rawMedian)
                }
                // Bez wyraźnego nowego dźwięku (samo wybrzmiewanie, stuk) nie zgadujemy z całego widma.
                if (det == null && (w.pre == null || w.strength >= STRONG_ONSET)) {
                    det = NoteDetector.detect(spec, targetsHz, bs, rawMedian)
                }
                lastDebug += " det=${det?.midi}/${det?.score}"
                if (det == null) return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = current ?: 0)
                // Niska nuta o słabym wyniku i słabym ataku to zwykle stuk klawisza lub dłoni, nie struna.
                if (det.midi < 57 && (det.score < 2.5 || w.strength < STRONG_ONSET)) {
                    return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = current ?: 0)
                }
                // Pewne rozpoznanie (wysoki wynik albo wyraźna przewaga) przyjmujemy od razu: dyszkant
                // gaśnie w ułamku sekundy i nie doczekałby drugiego potwierdzenia.
                val sure = det.score >= SURE_SCORE || det.margin >= SURE_MARGIN
                if (current == null || det.midi == current || det.midi == pending || sure) {
                    detected = det.midi
                    pending = null
                    midi = det.midi
                } else {
                    pending = det.midi       // nowy klawisz musi się potwierdzić w kolejnym odczycie
                    return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = current)
                }
            }
        }

        if (midi != smoothedMidi) {
            smoother.reset()
            smoothedMidi = midi
        }
        val target = targetsHz[midi - NoteDetector.FIRST]
        val priorB = bs[midi - NoteDetector.FIRST]
        val a = InharmonicityAnalyzer.analyze(spec, target, searchCents = searchCents, priorB = priorB)
            ?: (if (searchCents < 60.0) InharmonicityAnalyzer.analyze(spec, target, searchCents = 60.0, priorB = priorB) else null)
            ?: return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = midi)
        val snr = a.partials.maxOf { it.amplitude } / rawMedian
        if (snr < MIN_SNR) {
            return Reading(a.f0, 0.0, a.inharmonicityB, snr, false, Quality.WEAK_SIGNAL, midi = midi)
        }
        val cents = smoother.add(Pitch.cents(a.f0, target))
        return Reading(
            a.f0, cents, a.inharmonicityB, snr, false, Quality.GOOD, a.residualCents,
            midi, buildSlice(spec, a, target), partialCount = a.partials.size
        )
    }

    /** Wycinek widma (+-260 ct) wokół najsilniejszego z pierwszych czterech alikwotów. */
    private fun buildSlice(spec: Spectrum, a: StringAnalysis, targetF0: Double): SpectrumSlice? {
        val partial = a.partials.filter { it.n <= 4 }.maxByOrNull { it.amplitude }
            ?: a.partials.firstOrNull() ?: return null
        val center = partial.n * targetF0 * sqrt(1.0 + a.inharmonicityB * partial.n * partial.n)
        val half = 260.0
        val count = 1041
        val values = FloatArray(count)
        var maxValue = 0.0
        for (i in 0 until count) {
            val cents = -half + 2.0 * half * i / (count - 1)
            val pos = center * 2.0.pow(cents / 1200.0) / spec.binHz
            val i0 = floor(pos).toInt()
            val frac = pos - i0
            val v = if (i0 >= 0 && i0 + 1 < spec.magnitude.size) {
                spec.magnitude[i0] * (1.0 - frac) + spec.magnitude[i0 + 1] * frac
            } else 0.0
            values[i] = v.toFloat()
            maxValue = max(maxValue, v)
        }
        if (maxValue <= 0.0) return null
        for (i in values.indices) values[i] = (values[i] / maxValue).toFloat()
        return SpectrumSlice(partial.n, center, half, values, Pitch.cents(partial.freq, center))
    }

    /**
     * Analiza unisonu: ostatnie [seconds] s dźwięku, alikwot o częstotliwości [centerHz].
     * Zwraca null, dopóki bufor nie zawiera pełnego okna.
     */
    fun pollUnison(centerHz: Double, seconds: Double = 4.0): UnisonOutcome? {
        val need = (seconds * capture.sampleRate).toInt()
        if (capture.availableSamples < need) return null
        if (capture.clipped) return UnisonOutcome(UnisonStatus.CLIPPING)
        val samples = capture.latestWindow(need)
        return UnisonAnalyzer.analyze(samples, rate(), centerHz)
    }

    /** Wywołaj po przejściu na inną strunę/klawisz. */
    fun reset() = smoother.reset()
}
