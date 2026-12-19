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
        val out = DoubleArray(len)
        val first = min(len, RING - start)
        System.arraycopy(ring, start, out, 0, first)
        if (first < len) System.arraycopy(ring, 0, out, first, len - first)
        out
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
    val partialCount: Int = 0,         // ile alikwotów dopasowano (B jest zmierzone dopiero od 4)
    val partials: List<Partial> = emptyList(),   // zmierzone alikwoty (n, Hz, amplituda) do widoku harmonicznych
    val settled: Boolean = false,      // true: alikwoty są stabilne w czasie (struna, nie mowa ani szum); tylko takie odczyty trafiają do B
    val unison: UnisonView? = null     // rozdzielone struny chóru (widmo wysokiej rozdzielczości); null, dopóki dźwięk trwa za krótko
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

/** Poziom mikrofonu w dBFS: bieżący sygnał, szum mikrofonu i próg, od którego uderzenie jest uznawane za dźwięk. */
data class MicLevel(val signalDb: Float = -120f, val floorDb: Float = -120f, val gateDb: Float = -120f)

enum class Quality { GOOD, WEAK_SIGNAL, CLIPPING, NO_PITCH }

/**
 * Łączy przechwytywanie, analizę widma i wygładzanie.
 * Wywołuj poll() cyklicznie (np. co 200-300 ms) z wątku roboczego, nie z UI.
 */
class TuningSession(private val capture: AudioSource) {
    private val smoother = ReadingSmoother(3, 0.75)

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
        /** Uderzenie musi być głośniejsze od szumu mikrofonu co najmniej tyle razy (RMS bloku ~23 ms). */
        private const val ONSET_NOISE_MARGIN = 6.0
        /** Uderzenie cichsze niż ta część typowego poziomu dotychczasowych nut jest pomijane. */
        private const val ONSET_MIN_REL = 0.03
        /** Największy dopuszczalny dryf częstotliwości alikwotu między dwiema połówkami okna (ct). */
        const val MAX_DRIFT_CENTS = 20.0
        /** Od tej częstotliwości docelowej nie sprawdzamy stabilności alikwotów (wysokie nuty to czyste tony). */
        private const val DRIFT_MAX_HZ = 1000.0
        private const val MIN_PARTIALS_MID = 4
        private const val LATE_MIN_HZ = 1000.0
        private const val KEPT_MAX_CENTS = 45.0
        /** Śledzenie na żywo: tak daleko od celu (ct) odczyt jeszcze uznajemy za tę samą nutę (kręcenie kołkiem z daleka). */
        private const val TRACK_MAX_CENTS = 150.0
    }

    /**
     * Poziom szumu mikrofonu: 20. percentyl RMS bloków z ostatnich kilku sekund. Mikrofon w trybie bez
     * obróbki jest dużo cichszy niż nagranie z aparatu, więc żadnych stałych progów głośności nie ma,
     * wszystko liczone jest względem szumu tego konkretnego mikrofonu.
     */
    private var nfValue = 0.0
    private var nfAt = -1

    /** Szum zmienia się powoli: liczony najwyżej raz na ~0,5 s (wcześniej przy każdym odczycie kopiowano ~2 MB). */
    private fun noiseFloor(): Double {
        val avail = capture.availableSamples
        if (nfAt >= 0 && avail >= nfAt && avail - nfAt < 22050) return nfValue
        nfValue = computeNoiseFloor()
        nfAt = avail
        return nfValue
    }

    private fun computeNoiseFloor(): Double {
        // Ostatnie ~4 s wystarczą do oceny szumu.
        val n = min(capture.availableSamples, 176400)
        if (n < 4 * ONSET_BLOCK) return 0.0
        val h = capture.latestWindow(n)
        val count = h.size / ONSET_BLOCK
        val r = DoubleArray(count) { k ->
            var sum = 0.0
            for (i in k * ONSET_BLOCK until (k + 1) * ONSET_BLOCK) sum += h[i] * h[i]
            sqrt(sum / ONSET_BLOCK)
        }
        r.sort()
        return max(r[count / 5], 1e-5)
    }

    /** Poziom mikrofonu do wskaźnika: RMS ostatnich ~46 ms, szum mikrofonu i próg wykrywania uderzenia. */
    fun micLevel(): MicLevel {
        if (capture.availableSamples < 2048) return MicLevel()
        val h = capture.latestWindow(2048)
        var sum = 0.0
        for (v in h) sum += v * v
        val rms = sqrt(sum / h.size)
        val floor = noiseFloor()
        val gate = max(ONSET_NOISE_MARGIN * floor, ONSET_MIN_REL * typicalOnset)
        fun db(x: Double) = (20.0 * kotlin.math.log10(max(x, 1e-6))).toFloat()
        return MicLevel(db(rms), db(max(floor, 1e-5)), db(max(gate, 1e-5)))
    }

    /**
     * Czy w ogonie wybrzmiewania wciąż słychać ton trzymanej nuty: czy w widmie ostatnich ~0,37 s jest wyraźny pik
     * (min. 4x ponad lokalne tło) w miejscu podstawowego lub 2.–3. alikwotu o częstotliwości [f0] (+-35 ct).
     * Służy do utrzymania pasm stroboskopu, gdy zwykła analiza (wymaga kilku alikwotów) już nie działa.
     */
    fun tailAlive(f0: Double, b: Double): Boolean {
        if (f0 <= 0.0 || capture.availableSamples < 32768) return false
        // Dłuższe okno (ok. 0,74 s) wyławia słabszy, wciąż brzmiący ton z szumu niż krótkie.
        val spec = Spectrum.from(capture.latestWindow(32768), rate(), 65536)
        val m = spec.magnitude
        for (n in 1..3) {
            val f = n * f0 * sqrt(1.0 + b * n * n)
            if (f > spec.sampleRate * 0.4) break
            val lo = max(1, floor(f * 2.0.pow(-35.0 / 1200.0) / spec.binHz).toInt())
            val hi = min(m.size - 2, (f * 2.0.pow(35.0 / 1200.0) / spec.binHz).toInt() + 1)
            if (hi <= lo) continue
            var peak = 0.0
            for (i in lo..hi) peak = max(peak, m[i])
            // Tło: mediana widma w paśmie f*0.8..f*1.25 poza oknem piku.
            val bl = max(1, (f * 0.8 / spec.binHz).toInt())
            val bh = min(m.size - 2, (f * 1.25 / spec.binHz).toInt())
            val vals = ArrayList<Double>()
            var i = bl
            while (i <= bh) { if (i < lo - 3 || i > hi + 3) vals.add(m[i]); i += 2 }
            if (vals.size < 8) continue
            vals.sort()
            val med = vals[vals.size / 2]
            if (peak > 3.0 * med && peak > 0.0) return true
        }
        return false
    }

    /** Okno analizy: [cur] od ostatniego uderzenia, [pre] to dźwięk tuż przed nim (do odjęcia dźwięku wybrzmiewającego). */
    private class Windows(val cur: DoubleArray, val pre: DoubleArray?, val onset: Boolean, val strength: Double = 0.0, val level: Double = 0.0, val late: DoubleArray? = null)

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
        // Poziom uderzenia: największy RMS w kilku blokach od początku narastania.
        var level = 0.0
        for (k in onset until min(count, onset + 4)) if (rms[k] > level) level = rms[k]
        // Zbyt ciche narastanie (mowa, telewizor, szmer w pokoju) nie jest uderzeniem klawisza.
        if (level < max(ONSET_NOISE_MARGIN * noiseFloor(), ONSET_MIN_REL * typicalOnset)) return Windows(full, null, false)
        val start = (onset - 1) * ONSET_BLOCK
        val cur = if (full.size - start < MIN_WINDOW) full.copyOfRange(full.size - MIN_WINDOW, full.size)
        else full.copyOfRange(start, full.size)
        val preLen = min(start, PRE_WINDOW)
        val pre = if (preLen >= 4096) full.copyOfRange(start - preLen, start) else null
        // Okno bez początkowego huku (ok. 90 ms od uderzenia), o ile jest już dość długie.
        val lateStart = (onset + 3) * ONSET_BLOCK
        val late = if (full.size - lateStart >= MIN_WINDOW) full.copyOfRange(lateStart, full.size) else null
        return Windows(cur, pre, true, rms[onset] / max(rms[onset - 3], 1e-9), level, late)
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
    private var unverified = 0
    /** Ostatnio zmierzona częstotliwość podstawowa rozpoznanej nuty (środek szukania przy śledzeniu na żywo). */
    private var trackF0 = 0.0

    /** Długość okna kroczącego przy śledzeniu (próbki): niskie dźwięki wymagają dłuższego okna, by rozdzielić alikwoty. */
    private fun trackLen(targetHz: Double): Int = when {
        targetHz < 100.0 -> 12288
        else -> 8192
    }
    var lastDebug: String = ""
    /** true: potwierdzaj stabilność alikwotów przy każdym odczycie (zbieranie B do krzywej); inaczej tylko przy nowej nucie. */
    @Volatile var wantStability: Boolean = true
    /** Typowy poziom uderzeń rozpoznanych dotąd nut (średnia ruchoma), do odsiewania cichych zakłóceń. */
    private var typicalOnset = 0.0
    /** Do diagnostyki: dryf ostatniego odczytu (ct) albo null, gdy okno było za krótkie. */
    var lastDrift: Double? = null

    /**
     * Stabilność alikwotów w czasie: okno dzielone na dwie połówki, dla najsilniejszych alikwotów
     * liczone jest przesunięcie częstotliwości między połówkami (mediana, ct). Struna fortepianu
     * trzyma wysokość (dryf poniżej kilku ct), głos ludzki i inne dźwięki z otoczenia nie.
     * Zwraca null, gdy okno jest za krótkie albo żaden alikwot nie nadaje się do porównania.
     */
    private fun partialDrift(cur: DoubleArray, a: StringAnalysis): Double? {
        if (cur.size < 8192) return null
        val half = cur.size / 2
        var fft = 1 shl 12
        while (fft < half * 2 && fft < (1 shl 15)) fft = fft shl 1
        val sr = rate()
        val (s1, s2) = Spectrum.pair(cur.copyOfRange(0, half), cur.copyOfRange(half, cur.size), sr, fft)
        val binActual = sr / half            // szerokość "prążka" przy rzeczywistej długości połówki
        val drifts = ArrayList<Double>()
        for (p in a.partials.sortedByDescending { it.amplitude }) {
            if (drifts.size >= 3) break
            if (p.freq < 12.0 * binActual) continue          // za niska, by rozdzielić ją w krótkiej połówce
            val tol = max(3.0 * s1.binHz, p.freq * (2.0.pow(30.0 / 1200.0) - 1.0))
            val k1 = s1.peak(p.freq - tol, p.freq + tol) ?: continue
            val k2 = s2.peak(p.freq - tol, p.freq + tol) ?: continue
            val m1 = s1.medianMagnitude(p.freq * 0.7, p.freq * 1.3)
            val m2 = s2.medianMagnitude(p.freq * 0.7, p.freq * 1.3)
            if (k1.amplitude < 8.0 * m1 || k2.amplitude < 8.0 * m2) continue   // alikwot zanikł w jednej połówce
            drifts += abs(Pitch.cents(k1.freq, k2.freq))
        }
        if (drifts.isEmpty()) return null
        drifts.sort()
        return drifts[drifts.size / 2]
    }

    /**
     * @param approxF0 częstotliwość, której się spodziewamy (z krzywej strojenia)
     * @param targetF0 częstotliwość docelowa, względem której liczymy centy
     */
    fun poll(approxF0: Double, targetF0: Double = approxF0, searchCents: Double = 20.0): Reading? {
        if (!capture.isWindowFull) return null
        if (capture.clipped) {
            return Reading(0.0, 0.0, 0.0, 0.0, true, Quality.CLIPPING)
        }
        val spec = analysisWindows().cur.let { Spectrum.from(it, rate(), Spectrum.sizeFor(it.size)) }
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
        var cur = w.cur
        val sr = rate()

        val current0 = detected
        // Nowy klawisz rozpoznajemy tylko po uderzeniu. Bez nowego uderzenia (dźwięk wybrzmiewa,
        // w tle brum, rezonans strun) zostaje poprzednio rozpoznany klawisz: nic nie "przeskakuje".
        // Uderzenie, które wypadło na sam początek okna (za nim prawie nie ma ciszy), jest już stare:
        // to to samo uderzenie, co przed chwilą, tylko z oknem przesuniętym o kolejne ułamki sekundy.
        val newOnset = lockedMidi == null && w.onset && (current0 == null || (w.pre != null && w.pre.size >= 8192))
        // Śledzenie na żywo (nuta już rozpoznana, brak nowego uderzenia): analizujemy krótkie okno kroczące zamiast
        // całego dźwięku od uderzenia, żeby zmiany wysokości (kręcenie kołkiem) były widoczne od razu.
        val trackMidi = if (!newOnset) (lockedMidi ?: current0) else null
        if (trackMidi != null) {
            val tl = trackLen(targetsHz[trackMidi - NoteDetector.FIRST])
            if (cur.size > tl) cur = cur.copyOfRange(cur.size - tl, cur.size)
        }
        // Jedno FFT dla okna i dźwięku sprzed uderzenia (dwa sygnały rzeczywiste w jednym przeliczeniu).
        var spec: Spectrum
        var pre: Spectrum? = null
        if (newOnset && w.pre != null) {
            val size = Spectrum.sizeFor(max(cur.size, w.pre.size))
            val pr = Spectrum.pair(cur, w.pre, sr, size)
            spec = pr.first; pre = pr.second
        } else {
            spec = Spectrum.from(cur, sr, Spectrum.sizeFor(cur.size))
        }
        var rawMedian = spec.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)

        val midi: Int
        var kept = false           // uderzenie bez rozpoznania nowej nuty: zostawiony poprzedni klawisz
        var fresh = false          // klawisz rozpoznany właśnie teraz (po uderzeniu), jeszcze niepotwierdzony
        if (lockedMidi != null) {
            detected = null
            pending = null
            midi = lockedMidi
        } else {
            val current = detected
            if (!newOnset && current != null) {
                midi = current
            } else if (!newOnset) {
                return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH)
            } else {
                var det: NoteDetector.Detection? = null
                lastDebug = "onset len=${cur.size} pre=${w.pre?.size} str=${w.strength}"
                if (pre != null) {
                    det = NoteDetector.detect(addedSpectrum(spec, cur.size, pre, w.pre!!.size), targetsHz, bs, rawMedian)
                }
                // Bez wyraźnego nowego dźwięku (samo wybrzmiewanie, stuk) nie zgadujemy z całego widma.
                if (det == null && (w.pre == null || w.strength >= STRONG_ONSET)) {
                    det = NoteDetector.detect(spec, targetsHz, bs, rawMedian)
                }
                // Stuk klawisza i uderzenie młoteczka dają na początku szeroki, niski huk, który w wysokich
                // nutach bywa tak samo głośny jak sama nuta. Gdy nic nie rozpoznano, analizujemy okno od
                // chwili, gdy huk przycichł (jeśli jest już dość długie).
                val late = w.late
                if (det == null && late != null) {
                    val s2 = Spectrum.from(late, sr, Spectrum.sizeFor(late.size))
                    val m2 = s2.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)
                    val d2 = NoteDetector.detect(s2, targetsHz, bs, m2)
                    if (d2 != null) { det = d2; spec = s2; cur = late; rawMedian = m2 }
                }
                lastDebug += " det=${det?.midi}/${det?.score}"
                if (det == null) {
                    // Dudnienia strun chóru i drgania amplitudy bywają wzięte za uderzenie. Gdy w widmie nie ma
                    // nowej nuty, grana nuta trwa: zostaje bieżący klawisz (inaczej stroboskop co chwilę gasł).
                    if (current != null) { midi = current; kept = true }
                    else { lastDebug += " REJ:nodet"; return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH) }
                } else {
                // Niska nuta o słabym wyniku i słabym ataku to zwykle stuk klawisza lub dłoni, nie struna.
                if (det.midi < 57 && det.midi != current && det.score < SURE_SCORE && w.strength < STRONG_ONSET) {
                    lastDebug += " REJ:weakbass"
                    return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = current ?: 0)
                }
                // Pewne rozpoznanie (wysoki wynik albo wyraźna przewaga) przyjmujemy od razu: dyszkant
                // gaśnie w ułamku sekundy i nie doczekałby drugiego potwierdzenia.
                val sure = det.score >= SURE_SCORE || det.margin >= SURE_MARGIN
                if (current == null || det.midi == current || det.midi == pending || sure) {
                    fresh = current == null || det.midi != current
                    detected = det.midi
                    pending = null
                    midi = det.midi
                } else {
                    lastDebug += " REJ:pending"
                    pending = det.midi       // nowy klawisz musi się potwierdzić w kolejnym odczycie
                    return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = current)
                }
                }
            }
        }

        if (midi != smoothedMidi) {
            smoother.reset()
            smoothedMidi = midi
            trackF0 = 0.0
        }
        val target = targetsHz[midi - NoteDetector.FIRST]
        val priorB = bs[midi - NoteDetector.FIRST]
        // Wysoka nuta: dokładny pomiar z okna po przycichnięciu huku uderzenia (atak ma zafałszowaną wysokość).
        val lateW = w.late
        if (target >= LATE_MIN_HZ && lateW != null && cur !== lateW && trackMidi == null && fresh) {
            cur = lateW
            spec = Spectrum.from(cur, sr, Spectrum.sizeFor(cur.size))
            rawMedian = spec.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)
        }
        // Nuta już znana (nie świeżo rozpoznana): krótkie okno kroczące także tuż po ponownym uderzeniu.
        val tracking = !fresh
        if (tracking) {
            val tl = trackLen(target)
            if (cur.size > tl) {
                cur = cur.copyOfRange(cur.size - tl, cur.size)
                spec = Spectrum.from(cur, sr, Spectrum.sizeFor(cur.size))
                rawMedian = spec.medianMagnitude(50.0, 5000.0).coerceAtLeast(1e-12)
            }
        }
        // Szukamy wokół ostatnio zmierzonej wysokości (struna się przesuwa pod kluczem), nie tylko wokół celu.
        val approx = if (tracking && trackF0 > 0.0 && abs(Pitch.cents(trackF0, target)) < TRACK_MAX_CENTS) trackF0 else target
        val range = if (tracking) max(searchCents, 40.0) else searchCents
        val a = InharmonicityAnalyzer.analyze(spec, approx, searchCents = range, priorB = priorB)
            ?: (if (approx != target) InharmonicityAnalyzer.analyze(spec, target, searchCents = 60.0, priorB = priorB) else null)
            ?: (if (range < 60.0) InharmonicityAnalyzer.analyze(spec, approx, searchCents = 60.0, priorB = priorB) else null)
            ?: run { lastDebug += " REJ:noanalysis"; return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = midi) }
        if (tracking && abs(Pitch.cents(a.f0, target)) > TRACK_MAX_CENTS) {
            lastDebug += " REJ:far"
            return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = midi)
        }
        // Nowe uderzenie, w którym nie rozpoznano nowej nuty, a odczyt leży daleko od zostawionego klawisza:
        // to jest inna nuta, nie ta sama (inaczej pokazywałaby się wartość poprzedniej).
        if (kept && abs(Pitch.cents(a.f0, target)) > KEPT_MAX_CENTS) {
            lastDebug += " REJ:kept"
            detected = null; pending = null
            smoother.reset()
            return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH)
        }
        val snr = a.partials.maxOf { it.amplitude } / rawMedian
        if (snr < MIN_SNR) {
            lastDebug += " REJ:snr"
            return Reading(a.f0, 0.0, a.inharmonicityB, snr, false, Quality.WEAK_SIGNAL, midi = midi)
        }
        // Struna w środku skali (60..800 Hz) daje przy mikrofonie przy instrumencie kilka wyraźnych
        // alikwotów; jeden-dwa piki w tym zakresie to najczęściej głos albo szmer, nie struna.
        if (!tracking && target in 60.0..800.0 && a.partials.size < MIN_PARTIALS_MID) {
            lastDebug += " REJ:partials${a.partials.size}"
            if (fresh && lockedMidi == null) { detected = null; pending = null }
            return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH, midi = if (fresh) 0 else midi)
        }
        // Czy alikwoty trzymają wysokość w czasie? Mowa i dźwięki z otoczenia mają wysokość "pływającą".
        // Sprawdzane tylko poniżej 1 kHz (wyższe nuty to niemal czyste tony, których głos nie naśladuje),
        // przy nowej nucie albo gdy trwa zbieranie B (potrzebne jest potwierdzenie stabilności).
        // Próg jest duży: strojony chór ma struny rozstrojone o kilka-kilkanaście centów i ich alikwoty
        // "skaczą" między strunami, a to jest prawdziwa nuta.
        val checkDrift = target < DRIFT_MAX_HZ && (fresh || wantStability)
        val drift = if (checkDrift) partialDrift(cur, a) else null
        lastDrift = drift
        if (drift != null && drift > MAX_DRIFT_CENTS) {
            lastDebug += " REJ:drift${drift.toInt()}"
            if (lockedMidi == null) { detected = null; pending = null }
            smoother.reset()
            return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH)
        }
        // Świeżo rozpoznana nuta średniej wysokości, której stabilności nie dało się jeszcze ocenić (mało
        // alikwotów), nie jest pokazywana od razu: kolejny odczyt ma dłuższe okno. Dyszkant (od 800 Hz)
        // przechodzi od razu: gaśnie w ułamku sekundy.
        if (fresh && drift == null && checkDrift && target < 800.0) {
            unverified++
            if (unverified < 2) {
                lastDebug += " REJ:unverified"
                detected = null; pending = midi
                smoother.reset()
                return Reading(0.0, 0.0, 0.0, 0.0, false, Quality.NO_PITCH)
            }
        }
        if (drift != null || !fresh) unverified = 0
        if (drift != null && w.onset && w.level > 0.0) {
            typicalOnset = if (typicalOnset == 0.0) w.level else 0.9 * typicalOnset + 0.1 * w.level
        }
        trackF0 = a.f0
        val centsRaw = Pitch.cents(a.f0, target)
        val cents = if (tracking && smoother.hasValue) smoother.addLight(centsRaw) else smoother.add(centsRaw)
        return Reading(
            a.f0, cents, a.inharmonicityB, snr, false, Quality.GOOD, a.residualCents,
            midi, buildSlice(spec, a, target), partialCount = a.partials.size, partials = completeHarmonics(spec, a),
            settled = drift != null || target >= DRIFT_MAX_HZ,
            unison = buildUnison(a, target, midi)
        )
    }

    // Widok strun chóru: liczony na żywo z kroczącego okna ok. 1,2 s (odświeżany co ~150 ms), bo przy kręceniu kołkiem
    // piki mają się przesuwać za dźwiękiem. Nowe uderzenie zaczyna widok od nowa.
    private var unisonCache: UnisonView? = null
    private var unisonCacheMidi = 0
    private var unisonCacheAt = 0L
    private var unisonOnsetMs = 0L
    private val UNISON_WINDOW_SEC = 1.2

    private class UnisonSeg(val onsetMs: Long, val samples: DoubleArray?)

    /**
     * Rozdzielone struny unisonu z kroczącego okna dźwięku (do 1,2 s, nie sięgającego przed ostatnie uderzenie).
     * Wybierany jest najwyższy alikwot (do 4 kHz), który jest jeszcze wyraźny, bo przy tym samym rozstrojeniu w
     * centach struny są wtedy najdalej od siebie w Hz. Zero osi = częstotliwość docelowa tego alikwotu.
     */
    private fun buildUnison(a: StringAnalysis, targetF0: Double, midi: Int): UnisonView? {
        if (midi != unisonCacheMidi) { unisonCache = null; unisonOnsetMs = 0L; unisonCacheMidi = midi; unisonCacheAt = 0L }
        val now = System.nanoTime()
        if (now - unisonCacheAt < 150_000_000L) return unisonCache
        unisonCacheAt = now
        val seg = unisonSegment() ?: return unisonCache
        if (seg.onsetMs != 0L && kotlin.math.abs(seg.onsetMs - unisonOnsetMs) >= 300L) { unisonCache = null; unisonOnsetMs = seg.onsetMs }
        val samples = seg.samples ?: return unisonCache
        val cur = unisonCache
        val n = if (cur != null) cur.partial else {
            val strongest = a.partials.filter { it.n <= 10 }.maxOfOrNull { it.amplitude } ?: return unisonCache
            var pick: Partial? = null
            for (p in a.partials) {
                if (p.n > 10 || p.amplitude < 0.3 * strongest) continue
                if (p.n * targetF0 * sqrt(1.0 + a.inharmonicityB * p.n * p.n) > 4000.0) continue
                if (pick == null || p.n > pick.n) pick = p
            }
            (pick ?: return unisonCache).n
        }
        val center = n * targetF0 * sqrt(1.0 + a.inharmonicityB * n * n)
        UnisonSpectrum.compute(samples, rate(), center, n)?.let { unisonCache = it }
        return unisonCache
    }

    /**
     * Okno dźwięku do widoku strun: ostatnie 1,2 s, ale nie wcześniej niż ok. 0,1 s po ostatnim uderzeniu
     * (z ostatnich 4 s). Brak uderzenia w tym czasie (długo brzmiąca struna) = zwykłe ostatnie 1,2 s.
     * Samples = null, gdy okno jest jeszcze krótsze niż minimum.
     */
    private fun unisonSegment(): UnisonSeg? {
        val avail = capture.availableSamples
        val len = min(avail, (4.0 * capture.sampleRate).toInt())
        if (len < 8 * ONSET_BLOCK) return null
        val full = capture.latestWindow(len)
        val count = full.size / ONSET_BLOCK
        val rms = DoubleArray(count) { k ->
            var sum = 0.0
            for (i in k * ONSET_BLOCK until (k + 1) * ONSET_BLOCK) sum += full[i] * full[i]
            sqrt(sum / ONSET_BLOCK)
        }
        var maxRms = 0.0
        for (v in rms) if (v > maxRms) maxRms = v
        if (maxRms <= 0.0) return null
        var onset = -1
        for (k in count - 1 downTo 3) {
            if (rms[k] >= 0.25 * maxRms && rms[k] > ONSET_RATIO * rms[k - 3]) { onset = k; break }
        }
        if (onset >= 0) {
            // Jak przy analizie nuty: zbyt ciche narastanie (garb w wygasającym ogonie, szmer) nie jest uderzeniem.
            var level = 0.0
            for (k in onset until min(count, onset + 4)) if (rms[k] > level) level = rms[k]
            if (level < max(ONSET_NOISE_MARGIN * noiseFloor(), ONSET_MIN_REL * typicalOnset)) onset = -1
        }
        val maxLen = (UNISON_WINDOW_SEC * capture.sampleRate).toInt()
        val minStart = full.size - maxLen
        val onsetMs = if (onset >= 0)
            System.currentTimeMillis() - ((full.size - onset * ONSET_BLOCK) * 1000.0 / capture.sampleRate).toLong() else 0L
        val start = if (onset >= 0) max((onset + 4) * ONSET_BLOCK, minStart) else max(0, minStart)
        if (full.size - start < UnisonSpectrum.MIN_SECONDS * capture.sampleRate) return UnisonSeg(onsetMs, null)
        return UnisonSeg(onsetMs, full.copyOfRange(start, full.size))
    }

    /**
     * Harmoniczne 1..10 do widoku na klawiaturze: znalezione alikwoty plus brakujące, dla których
     * amplitudę odczytujemy z widma w przewidzianym miejscu (f0 * n * sqrt(1 + B n^2), +-25 ct).
     */
    private fun completeHarmonics(spec: Spectrum, a: StringAnalysis): List<Partial> {
        val out = ArrayList<Partial>()
        for (n in 1..10) {
            val found = a.partials.firstOrNull { it.n == n }
            if (found != null) { out.add(found); continue }
            val f = n * a.f0 * sqrt(1.0 + a.inharmonicityB * n * n)
            if (f >= spec.sampleRate * 0.45) break
            val lo = floor(f * 2.0.pow(-25.0 / 1200.0) / spec.binHz).toInt().coerceAtLeast(1)
            val hi = (f * 2.0.pow(25.0 / 1200.0) / spec.binHz).toInt().coerceAtMost(spec.magnitude.size - 2)
            var best = 0.0
            for (i in lo..hi) best = max(best, spec.magnitude[i])
            out.add(Partial(n, f, max(best, 1e-12)))
        }
        return out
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
