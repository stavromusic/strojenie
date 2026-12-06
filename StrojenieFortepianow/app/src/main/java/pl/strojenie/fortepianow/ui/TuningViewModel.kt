package pl.strojenie.fortepianow.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pl.strojenie.fortepianow.data.Instrument
import pl.strojenie.fortepianow.data.ScratchStore
import pl.strojenie.fortepianow.data.withTuningData
import pl.strojenie.fortepianow.engine.BProfile
import pl.strojenie.fortepianow.engine.MapCodec
import pl.strojenie.fortepianow.engine.MicCapture
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.Quality
import pl.strojenie.fortepianow.engine.Reading
import pl.strojenie.fortepianow.engine.StretchCurve
import pl.strojenie.fortepianow.engine.Temperament
import pl.strojenie.fortepianow.engine.UnisonOutcome
import pl.strojenie.fortepianow.engine.UnisonResult
import pl.strojenie.fortepianow.engine.UnisonStatus
import pl.strojenie.fortepianow.engine.ToneGenerator
import pl.strojenie.fortepianow.engine.PitchRaisePlan
import pl.strojenie.fortepianow.engine.PitchRaiseSettings
import pl.strojenie.fortepianow.engine.BOutlierDetector
import pl.strojenie.fortepianow.engine.OctaveRuleSettings
import pl.strojenie.fortepianow.engine.StableBCollector
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow
import kotlin.math.sqrt
import pl.strojenie.fortepianow.engine.TuningSession

/** Klawisze pokazywane w podglądzie rozciągnięcia: A0, C2, C3, C6, C8. */
val STRETCH_PREVIEW_KEYS = listOf(21, 36, 48, 84, 108)

/** Jak długo (ms) po wybrzmieniu dźwięku ekran głównego okna przytrzymuje ostatni dobry odczyt. */
const val HOLD_MS = 6000L

/** Po tylu zmierzonych klawiszach offset jest stosowany automatycznie. */
const val OFFSET_AUTO_KEYS = 5

enum class TuningMode { SINGLE, UNISON }

/** OFF = zwykłe strojenie; MEASURE -> COARSE -> FINE = kolejne etapy podniesienia stroju. */
enum class RaisePhase { OFF, MEASURE, COARSE, FINE }

data class TuningUiState(
    val midi: Int = 69,
    val a4: Double = 440.0,
    val temperament: Temperament = Temperament.EQUAL,
    val running: Boolean = false,
    val reading: Reading? = null,
    val targetHz: Double = 440.0,
    val stretchCents: Double = 0.0,
    val manualCorrectionCents: Double = 0.0,
    val measuredKeys: Int = 0,
    val mode: TuningMode = TuningMode.SINGLE,
    val partial: Int = 2,                       // numer alikwotu analizowanego w trybie unisonu
    val unison: UnisonResult? = null,
    val unisonPartialHz: Double = 0.0,
    val tonePlaying: Boolean = false,
    val toneVolume: Float = 0.5f,
    val raisePhase: RaisePhase = RaisePhase.OFF,
    val raiseMeasuredCount: Int = 0,
    val raiseMeanDeviation: Double = 0.0,   // średnia odchyłka (ujemna = za nisko)
    val raiseOffsetCents: Double = 0.0,     // nadmiar celu zgrubnego dla bieżącego klawisza
    val raiseFactorPct: Int = 30,
    val lockedMidi: Int? = null,               // klawisz zablokowany ręcznie; null = rozpoznawanie automatyczne
    val measureMode: Boolean = false,          // otwarta karta pomiaru nieharmoniczności
    val measuredMidis: Set<Int> = emptySet(),  // klawisze z zapisanym B (zielone na klawiaturze)
    val lastMeasuredMidi: Int? = null,
    val scanFlagged: List<Int> = emptyList(),  // klawisze (MIDI) z podejrzanym B do sprawdzenia
    val curveVersion: Int = 0,                 // rośnie przy każdej przebudowie krzywej (odświeżanie wykresów)
    val vsEqualCents: Double? = null,          // odchylenie od stroju równomiernego przy A4 odniesienia
    val octaveRules: OctaveRuleSettings = OctaveRuleSettings.DEFAULT,
    val stretchPreview: List<Double> = emptyList(),   // rozciągnięcie (ct) dla STRETCH_PREVIEW_KEYS
    val stretchJump: Double = 0.0,                    // największy skok rozciągnięcia między sąsiednimi klawiszami
    val offsetMode: Boolean = false,           // automatyczny pomiar offsetu stroju instrumentu
    val offsetCents: Double? = null,           // zmierzony offset (ct) względem A4 odniesienia
    val offsetKeys: Int = 0,                   // z ilu klawiszy liczony
    val offsetApplied: Boolean = false,        // czy offset został zastosowany do A4
    val offsetBaseA4: Double = 440.0,          // A4 sprzed zastosowania offsetu
    val message: String = "Zagraj dźwięk – rozpoznam go automatycznie"
) {
    val noteName: String get() = Pitch.noteName(midi)
}

class TuningViewModel(app: Application) : AndroidViewModel(app) {

    val availableTemperaments = Temperament.ALL

    private var capture: MicCapture? = null
    private var session: TuningSession? = null
    private var job: Job? = null

    // ConcurrentHashMap: zapis B z pętli pomiarowej (wątek roboczy) i odczyt z UI.
    private val measuredB = ConcurrentHashMap<Int, Double>()
    private val overrides = ConcurrentHashMap<Int, Double>()
    @Volatile private var curve: StretchCurve = StretchCurve.build()
    @Volatile private var profile: BProfile = BProfile(emptyMap())
    private var tone: ToneGenerator? = null
    private val raiseMeasured = mutableMapOf<Int, Double>()
    private val measureCollector = StableBCollector()
    @Volatile private var doneMidi = -1          // klawisz właśnie zapisany - czeka na ciszę lub zmianę klawisza
    @Volatile private var targetsArr = DoubleArray(88)   // cele wszystkich klawiszy (dla detektora)
    @Volatile private var bArr = DoubleArray(88)         // B wszystkich klawiszy
    private val scratch = ScratchStore(app)
    @Volatile private var raisePlan: PitchRaisePlan? = null
    @Volatile private var ignoreUntil = 0L   // do tego czasu pomiar ignoruje resztki tonu wzorcowego w buforze

    private val _state = MutableStateFlow(TuningUiState())
    val state: StateFlow<TuningUiState> = _state.asStateFlow()

    init {
        restoreScratch()
        rebuildCurve()
    }

    /* ---------- Ustawienia ---------- */

    fun selectKey(midi: Int) {
        val m = midi.coerceIn(StretchCurve.FIRST, StretchCurve.LAST)
        session?.reset()
        measureCollector.reset()
        doneMidi = -1
        _state.update { it.copy(midi = m, lockedMidi = m, reading = null, unison = null) }
        rebuildCurve()
    }

    /** Wraca do automatycznego rozpoznawania klawisza. */
    fun unlockKey() {
        session?.reset()
        measureCollector.reset()
        _state.update { it.copy(lockedMidi = null, reading = null) }
    }

    fun shiftKey(delta: Int) = selectKey(_state.value.midi + delta)

    fun setA4(hz: Double) {
        _state.update { it.copy(a4 = hz.coerceIn(415.0, 466.0)) }
        rebuildCurve()
    }

    /* ---------- Automatyczny offset stroju ---------- */

    private val offsetByKey = ConcurrentHashMap<Int, Double>()
    private val offsetRecent = ArrayDeque<Double>()
    private var offsetRecentMidi = -1
    private var offsetCounted = -1

    /** Rozpoczyna pomiar offsetu: grane klawisze są uśredniane, po 5 klawiszach A4 dopasowuje się samo. */
    fun startOffset() {
        offsetByKey.clear(); offsetRecent.clear(); offsetRecentMidi = -1; offsetCounted = -1
        _state.update {
            it.copy(
                offsetMode = true, offsetCents = null, offsetKeys = 0, offsetApplied = false, offsetBaseA4 = it.a4,
                message = "Offset: zagraj po kolei kilka klawiszy z różnych rejestrów"
            )
        }
    }

    /** Wyłącza tryb offsetu; [restore] = true przywraca A4 sprzed zastosowania offsetu. */
    fun stopOffset(restore: Boolean) {
        val s = _state.value
        if (restore && s.offsetApplied) setA4(s.offsetBaseA4)
        _state.update {
            it.copy(offsetMode = false, offsetCents = null, offsetKeys = 0, offsetApplied = false,
                message = if (restore) "Offset anulowany" else "Offset wyłączony")
        }
    }

    /** Ustawia A4 tak, by cele odpowiadały zmierzonemu offsetowi instrumentu. */
    fun applyOffset() {
        val s = _state.value
        val off = s.offsetCents ?: return
        val newA4 = Math.round(s.offsetBaseA4 * 2.0.pow(off / 1200.0) * 100.0) / 100.0
        _state.update { it.copy(offsetApplied = true, message = "Offset ${String.format(java.util.Locale("pl", "PL"), "%+.1f", off)} ct zastosowany") }
        setA4(newA4)
    }

    /** Z pętli pomiarowej: dodaje stabilny odczyt klawisza do mediany offsetu. */
    private fun handleOffset(r: Reading, s: TuningUiState) {
        if (!s.offsetMode || s.offsetApplied) return
        if (r.quality == Quality.NO_PITCH) { offsetCounted = -1; return }
        if (r.quality != Quality.GOOD || r.midi == 0) return
        if (r.midi != offsetRecentMidi) { offsetRecent.clear(); offsetRecentMidi = r.midi }
        offsetRecent.addLast(r.cents)
        if (offsetRecent.size > 3) offsetRecent.removeFirst()
        val stable = offsetRecent.size == 3 && (offsetRecent.max() - offsetRecent.min()) <= 1.0
        if (stable && r.midi != offsetCounted) {
            offsetByKey[r.midi] = offsetRecent.average()
            offsetCounted = r.midi
            val sorted = offsetByKey.values.sorted()
            val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2]
            else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
            _state.update { it.copy(offsetCents = median, offsetKeys = sorted.size) }
            if (sorted.size >= OFFSET_AUTO_KEYS) applyOffset()
        }
    }

    fun setTemperament(t: Temperament) {
        _state.update { it.copy(temperament = t) }
        rebuildCurve()
    }

    /** Ręczna korekta celu bieżącego dźwięku (w centach). */
    fun nudgeCorrection(deltaCents: Double) {
        val m = _state.value.midi
        val v = ((overrides[m] ?: 0.0) + deltaCents)
        if (kotlin.math.abs(v) < 0.001) overrides.remove(m) else overrides[m] = v
        rebuildCurve()
    }

    fun clearCorrection() {
        overrides.remove(_state.value.midi)
        rebuildCurve()
    }

    /** Zapisuje zmierzony współczynnik B bieżącego klawisza i przelicza krzywą. */
    fun saveInharmonicity() {
        val r = _state.value.reading
        if (r == null || r.quality != Quality.GOOD || r.inharmonicityB <= 0.0) {
            _state.update { it.copy(message = "Brak wiarygodnego pomiaru nieharmoniczności") }
            return
        }
        measuredB[_state.value.midi] = r.inharmonicityB
        rebuildCurve()
        _state.update { it.copy(message = "Zapisano B dla ${it.noteName}") }
    }

    fun setMessage(text: String) = _state.update { it.copy(message = text) }

    /** Krzywa jako tekst CSV do zapisu/eksportu. */
    fun exportCsv(): String = curve.toCsv()

    /* ---------- Reguły zgrywania oktaw ---------- */

    fun setOctaveRule(region: Int, q: Int) {
        _state.update { it.copy(octaveRules = it.octaveRules.withRegion(region, q.coerceIn(1, 6))) }
        rebuildCurve()
    }

    fun resetOctaveRules() {
        _state.update { it.copy(octaveRules = OctaveRuleSettings.DEFAULT) }
        rebuildCurve()
    }

    /* ---------- Pomiar nieharmoniczności (klawisze w dowolnej kolejności) ---------- */

    /** Włącza lub wyłącza zapisywanie B z odczytów (karta pomiaru nieharmoniczności). */
    fun setMeasureMode(on: Boolean) {
        measureCollector.reset()
        doneMidi = -1
        _state.update {
            it.copy(
                measureMode = on,
                message = if (on) "Zagraj klawisz – zapiszę B po stabilnym odczycie" else it.message
            )
        }
    }

    /** Wywoływane z pętli pomiarowej: zapisuje B rozpoznanego klawisza po stabilnym odczycie. */
    private fun handleMeasure(r: Reading) {
        val midi = r.midi
        if (midi == 0) return
        if (r.quality == Quality.NO_PITCH) { doneMidi = -1; return }
        if (midi == doneMidi) return           // ten dźwięk został już zapisany - poczekaj na ciszę lub inny klawisz
        val stable: Double? = if (r.quality == Quality.GOOD) {
            measureCollector.add(r.f0, r.inharmonicityB, r.residualCents)
        } else {
            measureCollector.reset()
            null
        }
        if (stable == null) return
        measuredB[midi] = stable
        doneMidi = midi
        rebuildCurve()
        _state.update { it.copy(lastMeasuredMidi = midi, message = "Zapisano B dla ${Pitch.noteName(midi)}") }
    }

    fun clearMeasurement(midi: Int) {
        measuredB.remove(midi)
        rebuildCurve()
        _state.update { it.copy(message = "Usunięto pomiar dla ${Pitch.noteName(midi)}", scanFlagged = it.scanFlagged - midi) }
    }

    fun clearAllMeasurements() {
        measuredB.clear()
        doneMidi = -1
        rebuildCurve()
        _state.update { it.copy(message = "Usunięto wszystkie pomiary", scanFlagged = emptyList(), lastMeasuredMidi = null) }
    }

    /** Oznacza klawisze, których B wyraźnie odbiega od sąsiednich. */
    fun checkMeasurements() {
        val flagged = BOutlierDetector.find(measuredB.toMap()).map { it.midi }
        _state.update {
            it.copy(
                scanFlagged = flagged,
                message = if (flagged.isEmpty()) "Pomiary wyglądają spójnie (zmierzone: ${measuredB.size})"
                else "Do sprawdzenia: ${flagged.size} klawiszy (oznaczone na bursztynowo)"
            )
        }
    }

    /* ---------- Dostęp do danych dla wykresów ---------- */

    fun currentCurve(): StretchCurve = curve
    fun currentProfile(): BProfile = profile
    fun measuredSnapshot(): Map<Int, Double> = measuredB.toMap()
    fun correctionsSnapshot(): Map<Int, Double> = overrides.toMap()
    fun raiseMeasuredSnapshot(): Map<Int, Double> = raiseMeasured.toMap()

    /* ---------- Sesja robocza (bez przypisanego instrumentu) ---------- */

    /** Zapisuje bieżące dane jako sesję roboczą, żeby nie zginęły po zamknięciu aplikacji. */
    fun saveScratch() {
        val s = _state.value
        scratch.save(
            ScratchStore.Data(
                a4 = s.a4, temperament = s.temperament.name,
                measuredB = MapCodec.encode(measuredB), overrides = MapCodec.encode(overrides),
                octaveRules = s.octaveRules.encode()
            )
        )
    }

    private fun restoreScratch() {
        val d = scratch.load() ?: return
        measuredB.putAll(MapCodec.decode(d.measuredB))
        overrides.putAll(MapCodec.decode(d.overrides))
        val t = Temperament.ALL.firstOrNull { it.name == d.temperament } ?: Temperament.EQUAL
        _state.update { it.copy(a4 = d.a4, temperament = t, octaveRules = OctaveRuleSettings.parse(d.octaveRules)) }
    }

    /** Nowa, pusta sesja: kasuje pomiary, korekty i ustawienia (A4 = 440, temperacja równomierna). */
    fun newSession() {
        measuredB.clear(); overrides.clear(); raiseMeasured.clear(); raisePlan = null
        doneMidi = -1
        session?.reset()
        scratch.clear()
        _state.update {
            it.copy(
                a4 = 440.0, temperament = Temperament.EQUAL, octaveRules = OctaveRuleSettings.DEFAULT,
                reading = null, lockedMidi = null, raisePhase = RaisePhase.OFF,
                raiseMeasuredCount = 0, raiseMeanDeviation = 0.0, scanFlagged = emptyList(),
                lastMeasuredMidi = null, offsetMode = false, offsetCents = null, offsetKeys = 0, offsetApplied = false,
                message = "Nowa sesja"
            )
        }
        rebuildCurve()
    }

    /* ---------- Podniesienie stroju ---------- */

    private fun raiseSettings() =
        PitchRaiseSettings(overpullFactor = _state.value.raiseFactorPct / 100.0)

    /** Nadmiar celu zgrubnego (centy) - tylko w fazie COARSE. */
    private fun raiseOffsetFor(midi: Int, phase: RaisePhase = _state.value.raisePhase): Double =
        if (phase == RaisePhase.COARSE) raisePlan?.overpullCents(midi) ?: 0.0 else 0.0

    private fun refreshRaiseStats() {
        val plan = PitchRaisePlan(raiseMeasured.toMap(), raiseSettings())
        _state.update { it.copy(raiseMeasuredCount = plan.measuredCount, raiseMeanDeviation = plan.meanDeviation) }
    }

    fun startRaise() {
        raiseMeasured.clear(); raisePlan = null
        session?.reset()
        _state.update {
            it.copy(
                raisePhase = RaisePhase.MEASURE, raiseMeasuredCount = 0, raiseMeanDeviation = 0.0,
                message = "Pomiar odchyłek: zagraj klawisz i zapisz odchyłkę – po kilka z basu, środka i góry"
            )
        }
        rebuildCurve()
    }

    /** Zapisuje bieżącą odchyłkę od celu (z odczytu wskaźnika) dla wybranego klawisza. */
    fun recordDeviation() {
        val s = _state.value
        if (s.raisePhase != RaisePhase.MEASURE) return
        val r = s.reading
        if (r == null || r.quality != Quality.GOOD) {
            _state.update { it.copy(message = "Brak wiarygodnego pomiaru – zagraj klawisz i poczekaj na odczyt") }
            return
        }
        raiseMeasured[s.midi] = r.cents
        refreshRaiseStats()
        val txt = String.format(Locale("pl", "PL"), "%+.1f", r.cents)
        _state.update { it.copy(message = "Zapisano odchyłkę ${it.noteName}: $txt ct") }
    }

    fun beginCoarse() {
        val plan = PitchRaisePlan(raiseMeasured.toMap(), raiseSettings())
        session?.reset()
        val mean = String.format(Locale("pl", "PL"), "%+.1f", plan.meanDeviation)
        when {
            plan.measuredCount < plan.settings.minMeasuredKeys -> {
                _state.update { it.copy(message = "Zmierz co najmniej ${plan.settings.minMeasuredKeys} klawisze") }
                return
            }
            !plan.needsRaise -> {
                raisePlan = null
                _state.update {
                    it.copy(
                        raisePhase = RaisePhase.FINE,
                        message = "Średnie odchylenie $mean ct – podniesienie niepotrzebne, stroj dokładnie"
                    )
                }
            }
            else -> {
                raisePlan = plan
                _state.update {
                    it.copy(raisePhase = RaisePhase.COARSE, message = "Przejście zgrubne (średnio $mean ct): celuj w cel z nadmiarem")
                }
            }
        }
        rebuildCurve()
    }

    fun beginFine() {
        raisePlan = null
        session?.reset()
        _state.update { it.copy(raisePhase = RaisePhase.FINE, message = "Strojenie dokładne – cele według krzywej") }
        rebuildCurve()
    }

    fun cancelRaise() {
        raisePlan = null; raiseMeasured.clear()
        session?.reset()
        _state.update {
            it.copy(raisePhase = RaisePhase.OFF, raiseMeasuredCount = 0, raiseMeanDeviation = 0.0, raiseOffsetCents = 0.0)
        }
        rebuildCurve()
    }

    fun setRaiseFactor(pct: Int) {
        _state.update { it.copy(raiseFactorPct = pct.coerceIn(10, 60)) }
        when (_state.value.raisePhase) {
            RaisePhase.MEASURE -> refreshRaiseStats()
            RaisePhase.COARSE -> raisePlan = PitchRaisePlan(raiseMeasured.toMap(), raiseSettings())
            else -> {}
        }
        rebuildCurve()
    }

    /* ---------- Dźwięk wzorcowy ---------- */

    /** Ton: cel struny w trybie pojedynczym albo wybrany alikwot w trybie unisonu. */
    private fun currentToneHz(): Double {
        val s = _state.value
        return if (s.mode == TuningMode.UNISON) partialHz(s.midi, s.partial) else curve.targetHz(s.midi) * 2.0.pow(raiseOffsetFor(s.midi, s.raisePhase) / 1200.0)
    }

    fun toggleTone() {
        if (_state.value.tonePlaying) { stopTone(); return }
        val g = tone ?: ToneGenerator().also { tone = it }
        if (!g.start(currentToneHz(), _state.value.toneVolume)) {
            _state.update { it.copy(message = "Nie udało się uruchomić dźwięku wzorcowego") }
            return
        }
        _state.update { it.copy(tonePlaying = true, reading = null) }
    }

    fun stopTone() {
        if (!_state.value.tonePlaying) return
        tone?.stop()
        // Bufor mikrofonu przechowuje jeszcze ton wzorcowy: wstrzymaj analizę na czas jego wypłukania.
        val hold = if (_state.value.mode == TuningMode.UNISON) 4500L else 1600L
        ignoreUntil = System.currentTimeMillis() + hold
        session?.reset()
        _state.update { it.copy(tonePlaying = false, message = "Dźwięk wzorcowy zatrzymany") }
    }

    fun setToneVolume(v: Float) {
        tone?.setVolume(v)
        _state.update { it.copy(toneVolume = v) }
    }

    /* ---------- Tryb pracy (pojedyncza struna / unison) ---------- */

    fun setMode(mode: TuningMode) {
        session?.reset()
        _state.update {
            it.copy(
                mode = mode, reading = null, unison = null,
                lockedMidi = if (mode == TuningMode.UNISON) it.midi else it.lockedMidi
            )
        }
        rebuildCurve()
    }

    fun setPartial(n: Int) {
        _state.update { it.copy(partial = n.coerceIn(1, 8), unison = null) }
        rebuildCurve()
    }

    /** Częstotliwość n-tego alikwotu struny docelowej z uwzględnieniem nieharmoniczności. */
    private fun partialHz(midi: Int, n: Int): Double {
        val target = curve.targetHz(midi)
        val b = profile.b(midi)
        return n * target * sqrt(1 + b * n * n)
    }

    /* ---------- Zapis i odczyt instrumentu ---------- */

    /** Wczytuje A4, temperację, zmierzone B i korekty zapisane przy instrumencie. */
    fun load(instrument: Instrument) {
        raiseMeasured.clear(); raisePlan = null
        measuredB.clear(); measuredB.putAll(MapCodec.decode(instrument.measuredB))
        overrides.clear(); overrides.putAll(MapCodec.decode(instrument.overrides))
        val t = availableTemperaments.firstOrNull { it.name == instrument.temperament }
            ?: Temperament.EQUAL
        session?.reset()
        _state.update {
            it.copy(
                a4 = instrument.a4, temperament = t, reading = null,
                raisePhase = RaisePhase.OFF, raiseMeasuredCount = 0, raiseMeanDeviation = 0.0,
                scanFlagged = emptyList(), lastMeasuredMidi = null,
                octaveRules = OctaveRuleSettings.parse(instrument.octaveRules)
            )
        }
        rebuildCurve()
    }

    /** Zwraca instrument z aktualnymi danymi strojenia, gotowy do zapisu w bazie. */
    fun snapshot(base: Instrument): Instrument {
        val s = _state.value
        return base.withTuningData(s.a4, s.temperament, measuredB, overrides, s.octaveRules)
    }

    /* ---------- Pomiar ---------- */

    fun start() {
        if (_state.value.running) return
        val cap = MicCapture()
        if (!cap.start()) {
            _state.update { it.copy(message = "Nie udało się uruchomić mikrofonu") }
            return
        }
        capture = cap
        session = TuningSession(cap).also { it.reset() }
        _state.update { it.copy(running = true, message = "Słucham…") }

        job = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val s = _state.value
                if (s.tonePlaying || System.currentTimeMillis() < ignoreUntil) {
                    if (s.tonePlaying) {
                        _state.update { it.copy(message = "Gra dźwięk wzorcowy – pomiar wstrzymany") }
                    }
                    delay(200)
                    continue
                }
                if (s.mode == TuningMode.UNISON) {
                    val fc = partialHz(s.midi, s.partial)
                    if (fc > 19_000.0) {
                        // Alikwot powyżej zakresu użytecznego przy próbkowaniu 44,1 kHz.
                        _state.update { it.copy(message = "Ten alikwot jest poza zakresem pomiaru – wybierz niższy") }
                        delay(500)
                        continue
                    }
                    val out = session?.pollUnison(fc)
                    if (out != null) {
                        _state.update {
                            // Ostatni dobry wynik zostaje na ekranie, gdy dźwięk już wybrzmiał.
                            val keep = if (out.status == UnisonStatus.OK) out.result else it.unison
                            it.copy(
                                unison = keep, unisonPartialHz = fc,
                                message = unisonMessage(out, hasPrevious = keep != null && out.status != UnisonStatus.OK)
                            )
                        }
                    }
                    delay(500)
                } else {
                    // Cele: w przejściu zgrubnym podniesienia stroju z nadmiarem. Podczas pomiaru odchyłek,
                    // przejścia zgrubnego i pomiaru B struna może być mocno odstrojona - szeroki zakres.
                    val finalTargets = targetsArr
                    val aimTargets = if (s.raisePhase == RaisePhase.COARSE) {
                        DoubleArray(88) { finalTargets[it] * 2.0.pow(raiseOffsetFor(21 + it, s.raisePhase) / 1200.0) }
                    } else finalTargets
                    val wide = s.raisePhase == RaisePhase.MEASURE || s.raisePhase == RaisePhase.COARSE || s.measureMode
                    val reading = session?.pollAuto(s.lockedMidi, aimTargets, bArr, if (wide) 60.0 else 20.0)
                    if (reading != null) onReading(reading, s)
                    delay(250)
                }
            }
        }
    }

    fun stop() {
        stopTone()
        job?.cancel(); job = null
        capture?.stop(); capture = null
        session = null
        _state.update { it.copy(running = false, reading = null, message = "Zatrzymano") }
    }

    /** Zapisuje odczyt w stanie; w trybie automatycznym przełącza wyświetlany klawisz. */
    // Ostatni dobry odczyt jest przytrzymywany po wybrzmieniu dźwięku, żeby wartość, widmo i wskazanie
    // nie znikały w pół sekundy (fortepian gaśnie szybko, a stroiciel chce odczytać wynik).
    @Volatile private var lastGood: Reading? = null
    @Volatile private var lastGoodAt = 0L

    private fun onReading(r: Reading, s: TuningUiState) {
        val now = System.currentTimeMillis()
        var shown = r
        var held = false
        if (r.quality == Quality.GOOD) {
            lastGood = r
            lastGoodAt = now
        } else if (r.quality != Quality.CLIPPING) {
            val g = lastGood
            if (g != null && now - lastGoodAt < HOLD_MS && (s.lockedMidi == null || s.lockedMidi == g.midi)) {
                shown = g.copy(stale = true)
                held = true
            }
        }
        val auto = s.lockedMidi == null
        val newMidi = if (auto && shown.midi != 0) shown.midi else s.midi
        val vsEqual = if (shown.quality == Quality.GOOD && shown.midi != 0) {
            Pitch.cents(shown.f0, Pitch.midiToHz(shown.midi, s.a4))
        } else null
        val text = if (held) "Dźwięk wybrzmiewa – odczyt przytrzymany" else messageFor(r.quality)
        _state.update { it.copy(reading = shown, midi = newMidi, vsEqualCents = vsEqual, message = text) }
        if (newMidi != s.midi) rebuildCurve()    // odśwież cel i rozciągnięcie dla nowego klawisza
        if (s.measureMode) handleMeasure(r)
        handleOffset(r, s)
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }

    /* ---------- Wewnętrzne ---------- */

    private fun rebuildCurve() {
        val s = _state.value
        val p = BProfile(measuredB.toMap())
        profile = p
        curve = StretchCurve.build(
            a4 = s.a4,
            temperament = s.temperament,
            profile = p,
            rule = s.octaveRules.toRule(),
            overrides = overrides.toMap()   // kopia: krzywa nie dzieli zmiennej mapy z wątkami
        )
        targetsArr = DoubleArray(88) { curve.targetHz(21 + it) }
        bArr = DoubleArray(88) { p.b(21 + it) }
        _state.update {
            it.copy(
                targetHz = curve.targetHz(it.midi),
                stretchCents = curve.stretchCents(it.midi),
                manualCorrectionCents = overrides[it.midi] ?: 0.0,
                measuredKeys = measuredB.size,
                measuredMidis = measuredB.keys.toSet(),
                curveVersion = it.curveVersion + 1,
                unisonPartialHz = partialHz(it.midi, it.partial),
                raiseOffsetCents = raiseOffsetFor(it.midi, it.raisePhase),
                stretchPreview = STRETCH_PREVIEW_KEYS.map { k -> curve.stretchCents(k) },
                stretchJump = curve.maxStretchJump().first
            )
        }
        // Ton wzorcowy podąża za zmianą klawisza, A4, temperacji, korekty i trybu.
        tone?.takeIf { it.isPlaying }?.setFrequency(currentToneHz())
    }

    private fun unisonMessage(o: UnisonOutcome, hasPrevious: Boolean): String {
        val suffix = if (hasPrevious) " (pokazuję ostatni pomiar)" else ""
        return when (o.status) {
            UnisonStatus.NO_SIGNAL -> "Nie wykryto dźwięku – zagraj nutę, wszystkie struny chóru$suffix"
            UnisonStatus.TOO_SHORT -> "Dźwięk za krótki – uderz mocniej i trzymaj klawisz$suffix"
            UnisonStatus.CLIPPING -> "Przesterowanie – oddal mikrofon lub zagraj ciszej"
            UnisonStatus.OK -> {
                val r = o.result!!
                when {
                    !r.beating -> "Unison zgrany – brak wyraźnych dudnień"
                    r.beatReliable -> "Struny dudnią – dostrajaj, aż dudnienia znikną"
                    else -> "Dudnienia wolne lub dźwięk krótki – wynik przybliżony"
                }
            }
        }
    }

    private fun messageFor(q: Quality) = when (q) {
        Quality.GOOD -> "Sygnał dobry"
        Quality.WEAK_SIGNAL -> "Sygnał zbyt słaby – zbliż mikrofon"
        Quality.CLIPPING -> "Przesterowanie – oddal mikrofon lub zagraj ciszej"
        Quality.NO_PITCH -> "Zagraj dźwięk – rozpoznam go automatycznie"
    }
}
