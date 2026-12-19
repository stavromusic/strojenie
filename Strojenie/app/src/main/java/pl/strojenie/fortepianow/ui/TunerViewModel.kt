package pl.strojenie.fortepianow.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pl.strojenie.fortepianow.engine.BCurve
import pl.strojenie.fortepianow.engine.BProfile
import pl.strojenie.fortepianow.engine.MapCodec
import pl.strojenie.fortepianow.engine.StableBCollector
import pl.strojenie.fortepianow.engine.TuningCurve
import pl.strojenie.fortepianow.engine.MicCapture
import pl.strojenie.fortepianow.engine.OctaveRuleSettings
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.Quality
import pl.strojenie.fortepianow.engine.Reading
import pl.strojenie.fortepianow.engine.ToneGenerator
import pl.strojenie.fortepianow.engine.TuningSession

data class TunerState(
    val reading: Reading? = null,
    val calibCents: Double = 0.0,        // aktualna poprawka kalibracji zegara mikrofonu [¢]
    val calibMsg: String = "",          // wynik ostatniego użycia kalibracji
    val strobeLive: Boolean = false,    // pasma stroboskopu: dźwięk wciąż brzmi i jest analizowany
    val harmonicsMidi: Int = 0,         // klawisz, do którego należą harmoniczne
    val harmonics: List<pl.strojenie.fortepianow.engine.Partial> = emptyList(),   // harmoniczne ostatniej nuty (zostają do następnego dźwięku)
    val midi: Int = 0,                  // ostatnio rozpoznany albo zablokowany klawisz (0 = brak)
    val lockedMidi: Int? = null,        // klawisz zablokowany ręcznie
    val frozen: Boolean = false,        // odczyt zatrzymany
    val trainer: Boolean = false,       // gra trener dudnień (dwa tony)
    val tone: Boolean = false,          // gra dźwięk wzorcowy
    val a4: Double = 440.0,
    val theme: ThemeMode = ThemeMode.AUTO,
    val skin: Skin = Skin.TURKUS,
    val instrumentName: String = "",   // nazwa ostatnio zapisanego/wczytanego instrumentu
    val measuring: Boolean = true,      // true: aplikacja zbiera pomiary B do krzywej (wyłączone po "Zastosuj")
    val f0Seen: Map<Int, Double> = emptyMap(),   // ostatnio zmierzone f0 dźwięków temperacji (MIDI 52..65)
    val measureMidi: Int = 0,           // klawisz mierzony do krzywej B (0 = żaden)
    val measureDone: Boolean = false,   // true: pomiar B tego klawisza zapisany
    val listening: Boolean = false,
    val micDenied: Boolean = false,
    val measuredB: Map<Int, Double> = emptyMap(),   // zmierzone B klawiszy (MIDI -> B)
    val appliedB: Map<Int, Double> = emptyMap(),    // pomiary B zastosowane w silniku (po "Zastosuj")
    val octaveRule: OctaveRuleSettings = OctaveRuleSettings(3, 2, 2, 1),         // zgrywanie oktaw wg rejestrów (q:2q)
    val appliedRule: OctaveRuleSettings = OctaveRuleSettings(3, 2, 2, 1),
    val octaveAuto: Boolean = true,                  // automatyczny dobór q (8:4, 10:5 w basie niskich pianin)
    val appliedAuto: Boolean = true,
)

/** Zakres dźwięków zbieranych do krzywej B: A0 (21) do C7 (96). */
private const val B_FIRST_MIDI = 21
private const val B_LAST_MIDI = 96
private const val WZOR_NAZWA = "Wzór: fortepian koncertowy"

class TunerViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("ustawienia", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        TunerState(
            a4 = prefs.getFloat("a4", 440f).toDouble().coerceIn(415.0, 466.0),
            instrumentName = prefs.getString("instrument", "") ?: "",
            skin = runCatching { Skin.valueOf(prefs.getString("skorka", "TURKUS") ?: "TURKUS") }.getOrDefault(Skin.TURKUS),
            theme = runCatching { ThemeMode.valueOf(prefs.getString("motyw", "AUTO") ?: "AUTO") }
                .getOrDefault(ThemeMode.AUTO),
            measuredB = MapCodec.decode(prefs.getString("pomiary_B", "") ?: ""),
            appliedB = MapCodec.decode(prefs.getString("zastosowane_B", "") ?: ""),
            octaveRule = OctaveRuleSettings.parse(prefs.getString("zasada_oktaw", "") ?: "")
                .takeIf { prefs.contains("zasada_oktaw") } ?: OctaveRuleSettings(3, 2, 2, 1),
            octaveAuto = prefs.getBoolean("oktawy_auto", true),
            appliedAuto = prefs.getBoolean("zastosowane_auto", true),
            appliedRule = OctaveRuleSettings.parse(prefs.getString("zastosowana_zasada", "") ?: "")
                .takeIf { prefs.contains("zastosowana_zasada") } ?: OctaveRuleSettings(3, 2, 2, 1)
        )
    )
    val state: StateFlow<TunerState> = _state

    private val _level = MutableStateFlow(pl.strojenie.fortepianow.engine.MicLevel())
    /** Poziom mikrofonu odświeżany ~20 razy na sekundę (osobno, by nie przerysowywać całego ekranu). */
    val level: StateFlow<pl.strojenie.fortepianow.engine.MicLevel> = _level

    /** Szybkie opadanie wskaźnika: wzrost natychmiast, spadek stopniowo (jak w mierniku). */
    private fun updateLevel() {
        val m = session?.micLevel() ?: return
        val prev = _level.value
        val sig = if (m.signalDb > prev.signalDb) m.signalDb else prev.signalDb - 4f
        _level.value = m.copy(signalDb = max(sig, m.signalDb))
    }

    @Volatile private var targets = DoubleArray(88) { Pitch.midiToHz(21 + it, _state.value.a4) }
    private val bArr = DoubleArray(88) { BProfile.defaultB(21 + it) }
    private val bCollector = StableBCollector()
    private var collectMidi = 0

    // Silnik używa krzywej B dopiero po naciśnięciu "Zastosuj"; wcześniej model ogólny.
    // Przy pierwszym uruchomieniu wczytywany jest wzór (model fortepianu koncertowego), żeby od razu był strój z rozciągnięciem.
    // Zbieranie pomiarów B rusza dopiero po naciśnięciu "Pomiar" w zakładce krzywych.
    init {
        if (!prefs.getBoolean("wzor_wczytany", false)) {
            if (_state.value.appliedB.isEmpty()) {
                val model = (B_FIRST_MIDI..108).associateWith { BProfile.defaultB(it) }
                prefs.edit()
                    .putString("pomiary_B", MapCodec.encode(model))
                    .putString("zastosowane_B", MapCodec.encode(model))
                    .putString("instrument", WZOR_NAZWA)
                    .apply()
                _state.update { it.copy(measuredB = model, appliedB = model, instrumentName = WZOR_NAZWA) }
            }
            prefs.edit().putBoolean("wzor_wczytany", true).apply()
        }
        // Wzór koncertowy: stałe zgrywanie oktaw (bas 6:3, dalej 4:2, sopran 2:1), bez automatyki (jednorazowo).
        if (!prefs.getBoolean("wzor_oktawy_v2", false)) {
            if (_state.value.instrumentName == WZOR_NAZWA) {
                val r = OctaveRuleSettings(3, 2, 2, 1)
                prefs.edit().putBoolean("oktawy_auto", false).putBoolean("zastosowane_auto", false)
                    .putString("zasada_oktaw", r.encode()).putString("zastosowana_zasada", r.encode()).apply()
                _state.update { it.copy(octaveAuto = false, appliedAuto = false, octaveRule = r, appliedRule = r) }
            }
            prefs.edit().putBoolean("wzor_oktawy_v2", true).apply()
        }
        rebuildPriors(_state.value.appliedB); rebuildTargets(_state.value.a4)
        _state.update { it.copy(measuring = false, calibCents = 1200.0 * Math.log(prefs.getFloat("kalibracja", 1f).toDouble().takeIf { c -> c in 0.99..1.01 } ?: 1.0) / Math.log(2.0)) }
    }

    /** Włącza/wyłącza zbieranie pomiarów B (przycisk "Pomiar" w zakładce krzywych). */
    fun toggleMeasuring() {
        _state.update { it.copy(measuring = !it.measuring, measureMidi = 0, measureDone = false) }
    }

    /** Zmiana zgrania oktaw w rejestrze (0 = bas ... 3 = góra): q = 0..6: 4:1 (podwójna oktawa), 2:1 ... 12:6. */
    fun setOctaveAuto(on: Boolean) {
        prefs.edit().putBoolean("oktawy_auto", on).apply()
        _state.update { it.copy(octaveAuto = on) }
    }

    fun setOctaveQ(region: Int, q: Int) {
        val rule = _state.value.octaveRule.withRegion(region, q.coerceIn(0, 6))
        prefs.edit().putString("zasada_oktaw", rule.encode()).apply()
        _state.update { it.copy(octaveRule = rule) }
    }

    /** Cele strojenia: do czasu "Zastosuj" strój równomierny, potem krzywa ze zmierzonych B. */
    private fun rebuildTargets(
        a4: Double,
        applied: Map<Int, Double> = _state.value.appliedB,
        rule: OctaveRuleSettings = _state.value.appliedRule,
        auto: Boolean = _state.value.appliedAuto
    ) {
        targets = if (applied.isEmpty()) DoubleArray(88) { Pitch.midiToHz(21 + it, a4) }
        else TuningCurve.build(a4, applied, rule, auto).let { c -> DoubleArray(88) { c.targetHz(21 + it) } }
    }

    /** Docelowa częstotliwość klawisza (z krzywej strojenia po "Zastosuj"). */
    fun targetFor(midi: Int): Double = targets[(midi - 21).coerceIn(0, 87)]

    /** B oczekiwane przez silnik: zmierzone dla klawisza, a dla pozostałych z dopasowanej krzywej. */
    private fun rebuildPriors(measured: Map<Int, Double>) {
        val curve = BCurve.fit(measured)
        for (i in bArr.indices) bArr[i] = measured[21 + i] ?: curve.b(21 + i)
    }

    private fun storeB(map: Map<Int, Double>) {
        prefs.edit().putString("pomiary_B", MapCodec.encode(map)).apply()
        _state.update { it.copy(measuredB = map) }
    }

    fun removeB(midi: Int) = storeB(_state.value.measuredB - midi)

    /** Przekazuje bieżące pomiary B (i dopasowaną z nich krzywą) do silnika rozpoznawania. */
    fun applyB() {
        val map = _state.value.measuredB
        prefs.edit().putString("zastosowane_B", MapCodec.encode(map)).apply()
        val rule = _state.value.octaveRule
        val auto = _state.value.octaveAuto
        prefs.edit().putString("zastosowana_zasada", rule.encode()).putBoolean("zastosowane_auto", auto).apply()
        rebuildPriors(map)
        rebuildTargets(_state.value.a4, map, rule, auto)
        lastGood = null
        _state.update { it.copy(appliedB = map, appliedRule = rule, appliedAuto = auto, measuring = false, measureMidi = 0, measureDone = false) }
    }

    fun clearB() {
        storeB(emptyMap())
        prefs.edit().putString("zastosowane_B", "").apply()
        rebuildPriors(emptyMap())
        rebuildTargets(_state.value.a4, emptyMap())
        lastGood = null
        _state.update { it.copy(appliedB = emptyMap(), measuring = false) }
    }

    private var capture: MicCapture? = null
    private var session: TuningSession? = null
    private var clockCorrection: Double = prefs.getFloat("kalibracja", 1f).toDouble().takeIf { it in 0.99..1.01 } ?: 1.0

    /**
     * Kalibracja zegara mikrofonu: gdy gra czysty wzorzec 440 Hz (np. kamerton lub inne urządzenie),
     * ostatni dobry odczyt służy do wyliczenia poprawki, tak by wzorzec pokazywał 440,00 Hz.
     */
    fun calibrate440() {
        val f0 = last440F0
        if (f0 <= 0.0 || System.currentTimeMillis() - last440At > 60_000L) {
            _state.update { it.copy(calibMsg = "Zagraj wzorzec 440 Hz i spróbuj ponownie") }
            return
        }
        val next = (clockCorrection * 440.0 / f0).coerceIn(0.99, 1.01)
        clockCorrection = next
        prefs.edit().putFloat("kalibracja", next.toFloat()).apply()
        session?.clockCorrection = next
        lastGood = null
        last440F0 = 0.0
        _state.update { it.copy(calibCents = corrCents(), calibMsg = "Skalibrowano: ${String.format(java.util.Locale.forLanguageTag("pl"), "%+.2f", 1200.0 * Math.log(440.0 / f0) / Math.log(2.0))} ¢") }
    }

    fun resetCalibration() {
        clockCorrection = 1.0
        prefs.edit().remove("kalibracja").apply()
        session?.clockCorrection = 1.0
        lastGood = null
        last440F0 = 0.0
        _state.update { it.copy(calibCents = 0.0, calibMsg = "Kalibrację wyzerowano") }
    }

    /** Aktualna poprawka kalibracji w centach (do wyświetlenia w ustawieniach). */
    private fun corrCents(): Double = 1200.0 * Math.log(clockCorrection) / Math.log(2.0)

    // Ostatni dobry odczyt bliski 440 Hz (do kalibracji), niezależny od tego, co robi reszta ekranu.
    private var last440F0 = 0.0
    private var last440At = 0L
    private var job: Job? = null
    private var tone: ToneGenerator? = null
    private var trainerTone: ToneGenerator? = null

    /**
     * Trener dudnień: dwa czyste tony. Pierwszy to alikwot dźwięku odniesienia ([baseHz]), drugi leży o [beat] Hz wyżej,
     * czyli tak, jak alikwot nastawianego dźwięku, gdy interwał ma zadane dudnienia.
     */
    fun startTrainer(baseHz: Double, beat: Double) {
        if (trainerTone != null) return
        if (tone != null) { tone?.stop(); tone = null; _state.update { it.copy(tone = false) } }
        val g = ToneGenerator()
        if (g.start(baseHz, 0.5f)) {
            g.setSecondFrequency(baseHz + beat)
            trainerTone = g
            _state.update { it.copy(trainer = true) }
        }
    }

    fun setTrainer(baseHz: Double, beat: Double) {
        trainerTone?.setFrequency(baseHz)
        trainerTone?.setSecondFrequency(baseHz + beat)
    }

    fun stopTrainer() {
        trainerTone?.stop(); trainerTone = null
        _state.update { it.copy(trainer = false) }
    }

    @Volatile private var lastGood: Reading? = null
    @Volatile private var lastGoodAt = 0L

    companion object {
    }

    /* ---------- Ustawienia ---------- */

    fun setSkin(skin: Skin) {
        prefs.edit().putString("skorka", skin.name).apply()
        _state.update { it.copy(skin = skin) }
    }

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString("motyw", mode.name).apply()
        _state.update { it.copy(theme = mode) }
    }

    fun setA4(value: Double) {
        val v = (Math.round(value * 100.0) / 100.0).coerceIn(415.0, 466.0)
        prefs.edit().putFloat("a4", v.toFloat()).apply()
        rebuildTargets(v)
        lastGood = null
        _state.update { it.copy(a4 = v) }
        tone?.setFrequency(toneHz())
    }

    /* ---------- Instrumenty (zapis w pamięci telefonu) ---------- */

    private val store by lazy { InstrumentStore(getApplication()) }

    fun listInstruments(): List<Instrument> = store.list()

    /** Zapisuje bieżący stan pod [name]; instrument o tej samej nazwie jest nadpisywany. */
    fun saveInstrument(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val s = _state.value
        val id = store.list().firstOrNull { it.name.equals(n, ignoreCase = true) }?.id ?: store.newId()
        return runCatching {
            store.save(Instrument(id, n, System.currentTimeMillis(), s.a4, s.measuredB, s.appliedB,
                s.octaveRule, s.appliedRule, s.octaveAuto, s.appliedAuto))
            prefs.edit().putString("instrument", n).apply()
            _state.update { it.copy(instrumentName = n) }
        }.isSuccess
    }

    /** Wczytuje instrument: pomiary B, zastosowaną krzywą, regułę oktaw i A4. */
    fun loadInstrument(i: Instrument) {
        prefs.edit()
            .putFloat("a4", i.a4.toFloat())
            .putString("pomiary_B", MapCodec.encode(i.measuredB))
            .putString("zastosowane_B", MapCodec.encode(i.appliedB))
            .putString("zasada_oktaw", i.octaveRule.encode())
            .putString("zastosowana_zasada", i.appliedRule.encode())
            .putBoolean("oktawy_auto", i.octaveAuto)
            .putBoolean("zastosowane_auto", i.appliedAuto)
            .putString("instrument", i.name)
            .apply()
        rebuildPriors(i.appliedB)
        rebuildTargets(i.a4, i.appliedB, i.appliedRule, i.appliedAuto)
        lastGood = null
        _state.update {
            it.copy(a4 = i.a4, measuredB = i.measuredB, appliedB = i.appliedB, octaveRule = i.octaveRule,
                appliedRule = i.appliedRule, octaveAuto = i.octaveAuto, appliedAuto = i.appliedAuto,
                instrumentName = i.name, measuring = false, measureMidi = 0, measureDone = false)
        }
        tone?.setFrequency(toneHz())
    }

    fun deleteInstrument(id: String) { store.delete(id) }

    /** Zapisuje instrument jako plik JSON w miejscu wybranym przez użytkownika (SAF). */
    fun exportInstrument(i: Instrument, uri: android.net.Uri): Boolean = runCatching {
        getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use {
            it.write(store.encode(i).toByteArray(Charsets.UTF_8))
        }
    }.isSuccess

    /** Wczytuje instrument z pliku JSON i dopisuje go do listy (ta sama nazwa = nadpisanie). */
    fun importInstrument(uri: android.net.Uri): Boolean {
        val text = runCatching {
            getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return false
        val inst = store.decode(text) ?: return false
        val id = store.list().firstOrNull { it.name.equals(inst.name, ignoreCase = true) }?.id ?: store.newId()
        return runCatching { store.save(inst.copy(id = id)) }.isSuccess
    }

    fun setMicDenied(denied: Boolean) = _state.update { it.copy(micDenied = denied) }

    /* ---------- Sterowanie ---------- */

    fun toggleFreeze() = _state.update { it.copy(frozen = !it.frozen) }

    /** Dotknięcie klawisza blokuje go; ponowne dotknięcie tego samego wraca do rozpoznawania. */
    /** Dotknięcie klawisza tylko wybiera dźwięk (nie blokuje). Blokada dopiero ikoną kłódki. */
    fun tapKey(midi: Int) {
        lastGood = null
        _state.update {
            if (it.lockedMidi != null) it.copy(lockedMidi = midi, midi = midi, reading = null)   // zablokowany: przenosi blokadę
            else it.copy(midi = midi, reading = null)
        }
        session?.reset()
        tone?.setFrequency(toneHz())
    }

    /** Kłódka: blokuje aktualnie wybrany/odczytany dźwięk. */
    fun lock() {
        val m = _state.value.midi
        if (m == 0) return
        _state.update { it.copy(lockedMidi = m) }
    }

    fun unlock() {
        lastGood = null
        _state.update { it.copy(lockedMidi = null) }
    }

    private fun toneHz(): Double {
        val s = _state.value
        val m = s.lockedMidi ?: if (s.midi != 0) s.midi else 69
        return targets[(m - 21).coerceIn(0, 87)]
    }

    fun toggleTone() {
        if (trainerTone != null) stopTrainer()
        val playing = tone != null
        if (playing) {
            tone?.stop(); tone = null
            _state.update { it.copy(tone = false) }
        } else {
            val g = ToneGenerator()
            if (g.start(toneHz(), 0.6f)) {
                tone = g
                _state.update { it.copy(tone = true) }
            }
        }
    }

    /* ---------- Pomiar ---------- */

    fun start() {
        if (_state.value.listening) return
        val cap = MicCapture()
        if (!cap.start()) return
        capture = cap
        session = TuningSession(cap).also { it.clockCorrection = clockCorrection; it.reset() }
        _state.update { it.copy(listening = true, micDenied = false) }

        job = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val s = _state.value
                if (s.frozen || s.tone || s.trainer) {
                    updateLevel()
                    delay(50)
                    continue
                }
                session?.wantStability = s.measuring
                val r = session?.pollAuto(s.lockedMidi, targets, bArr, 20.0)
                if (r != null) onReading(r)
                // Kolejny odczyt zaraz po poprzednim: tempo wyznacza czas analizy, a nie uśpienie (reakcja na zmiany ma być natychmiastowa).
                updateLevel(); delay(15)
            }
        }
    }

    fun stop() {
        tone?.stop(); tone = null
        trainerTone?.stop(); trainerTone = null
        job?.cancel(); job = null
        capture?.stop(); capture = null
        session = null
        _state.update { it.copy(listening = false, tone = false, trainer = false) }
    }

    private var peakMidi = 0
    private var lastLiveAt = 0L
    private var peakSnr = 0.0

    private fun onReading(r: Reading) {
        val now = System.currentTimeMillis()
        val s = _state.value
        var shown = r
        val held = lastGood
        // Po wybrzmieniu dźwięku analiza szumu daje słabe, "pływające" wyniki: nie zastępują one
        // dobrego pomiaru, jeśli odbiegają od niego o więcej niż 12 ct przy niewielkim sygnale.
        val noisy = r.quality == Quality.GOOD && held != null && held.midi == r.midi && r.snr < 60.0 &&
            kotlin.math.abs(1200.0 * kotlin.math.ln(r.f0 / held.f0) / kotlin.math.ln(2.0)) > 12.0
        if (r.quality == Quality.GOOD && r.f0 > 0.0 && kotlin.math.abs(r.f0 / 440.0 - 1.0) < 0.012 && r.snr >= 20.0) {
            last440F0 = r.f0; last440At = now
        }
        var newHarmMidi = 0
        var tailKeep = false
        var newHarmonics: List<pl.strojenie.fortepianow.engine.Partial>? = null
        // Ogon wybrzmiewania: gdy sygnał spadł poniżej ~1/4 szczytu tej nuty, odczyt zostaje zatrzymany
        // (jak w aplikacji wzorcowej); pasma stroboskopu dalej się poruszają z ostatnim odchyleniem.
        if (r.quality == Quality.GOOD && !r.stale) {
            if (r.midi != peakMidi || (held != null && now - lastGoodAt > 1500L)) { peakMidi = r.midi; peakSnr = 0.0 }
            if (r.snr > peakSnr) peakSnr = r.snr
            if (r.partials.size >= 2 && r.snr >= peakSnr * 0.7) { newHarmonics = r.partials; newHarmMidi = r.midi }
        }
        // Śledzenie na żywo: dopóki silnik daje odczyt, pokazujemy go (także w ogonie wybrzmiewania), bo przy kręceniu
        // kołkiem wysokość zmienia się cały czas. Odczyt zatrzymuje się dopiero, gdy silnik przestaje go dawać.
        val tail = false
        if (tail) {
            lastGoodAt = now
            shown = held!!.copy(stale = true)
        } else if (r.quality == Quality.GOOD && !noisy) {
            lastGood = r
            lastGoodAt = now
            if (!r.stale && r.midi in 52..65) {
                val f = targetFor(r.midi) * Math.pow(2.0, r.cents / 1200.0)
                _state.update { it.copy(f0Seen = it.f0Seen + (r.midi to f)) }
            }
            // Zapis B tylko z pomiaru z co najmniej 4 alikwotów i tylko po kilku zgodnych odczytach.
            if (_state.value.measuring && !r.stale && r.settled && r.partialCount >= 4 && r.midi in B_FIRST_MIDI..B_LAST_MIDI && r.inharmonicityB > 0.0) {
                if (r.midi != collectMidi) {
                    bCollector.reset(); collectMidi = r.midi
                    // Nowy dźwięk: poprzedni klawisz wraca do zwykłego koloru, nowy zaczyna migać na czerwono.
                    _state.update { it.copy(measureMidi = r.midi, measureDone = false) }
                }
                val b = bCollector.add(r.f0, r.inharmonicityB, r.residualCents)
                if (b != null) {
                    storeB(_state.value.measuredB + (r.midi to b))
                    _state.update { it.copy(measureMidi = r.midi, measureDone = true) }   // zapisano: zielony
                }
            } else if (!r.stale && r.midi != 0 && r.midi != _state.value.measureMidi && _state.value.measureMidi != 0) {
                // Zagrano inny dźwięk, którego nie da się zmierzyć do krzywej: znacznik znika.
                _state.update { it.copy(measureMidi = 0, measureDone = false) }
            }
        } else if (noisy) {
            shown = held!!.copy(stale = true)
        } else if (r.quality != Quality.CLIPPING) {
            // Pomiar zostaje na ekranie do następnego dźwięku (jak w aplikacji wzorcowej).
            val g = lastGood
            if (g != null && (s.lockedMidi == null || s.lockedMidi == g.midi)) shown = g.copy(stale = true)
            // Zwykła analiza już nie działa (został prawie sam ton podstawowy), ale ton wciąż słychać: pasma stroboskopu
            // żyją dalej z ostatnim odchyleniem, jak w aplikacji wzorcowej.
            if (g != null && now - lastLiveAt < 3000L && session?.tailAlive(g.f0, g.inharmonicityB) == true) tailKeep = true
        }
        // Pasma stroboskopu żyją, dopóki analiza dźwięku trwa (także w ogonie wybrzmiewania) i mikrofon wciąż coś słyszy.
        // (Flaga "settled" służy tylko do pomiaru B: poniżej 1 kHz po pierwszym odczycie nie jest już liczona, bo stabilność sprawdzana jest
        // tylko przy nowej nucie. Odczyt GOOD oznacza, że nuta przeszła już weryfikację.)
        if (r.quality == Quality.GOOD && !r.stale) lastLiveAt = now
        // (Poziom mikrofonu względem szumu nie jest tu sprawdzany: szum liczony jest z ostatnich sekund, więc wybrzmiewający
        // ton sam stawał się "szumem" i pasma gasły po ok. sekundzie.)
        if (tailKeep) lastLiveAt = now
        val live = now - lastLiveAt < 3000L
        val midi = s.lockedMidi ?: if (shown.quality == Quality.GOOD || shown.stale) shown.midi.takeIf { it != 0 } ?: s.midi else s.midi
        _state.update { it.copy(reading = shown, midi = midi, strobeLive = live, harmonics = newHarmonics ?: it.harmonics,
            harmonicsMidi = if (newHarmonics != null) newHarmMidi else it.harmonicsMidi) }
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }
}
