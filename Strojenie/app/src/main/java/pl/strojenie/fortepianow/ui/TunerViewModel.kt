package pl.strojenie.fortepianow.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pl.strojenie.fortepianow.engine.BProfile
import pl.strojenie.fortepianow.engine.MicCapture
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.Quality
import pl.strojenie.fortepianow.engine.Reading
import pl.strojenie.fortepianow.engine.ToneGenerator
import pl.strojenie.fortepianow.engine.TuningSession

data class TunerState(
    val reading: Reading? = null,
    val midi: Int = 0,                  // ostatnio rozpoznany albo zablokowany klawisz (0 = brak)
    val lockedMidi: Int? = null,        // klawisz zablokowany ręcznie
    val frozen: Boolean = false,        // odczyt zatrzymany
    val tone: Boolean = false,          // gra dźwięk wzorcowy
    val a4: Double = 440.0,
    val theme: ThemeMode = ThemeMode.NIGHT,
    val listening: Boolean = false,
    val micDenied: Boolean = false,
)

class TunerViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("ustawienia", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        TunerState(
            a4 = prefs.getFloat("a4", 440f).toDouble().coerceIn(415.0, 466.0),
            theme = runCatching { ThemeMode.valueOf(prefs.getString("motyw", "NIGHT") ?: "NIGHT") }
                .getOrDefault(ThemeMode.NIGHT)
        )
    )
    val state: StateFlow<TunerState> = _state

    @Volatile private var targets = DoubleArray(88) { Pitch.midiToHz(21 + it, _state.value.a4) }
    private val bArr = DoubleArray(88) { BProfile.defaultB(21 + it) }

    private var capture: MicCapture? = null
    private var session: TuningSession? = null
    private var job: Job? = null
    private var tone: ToneGenerator? = null

    @Volatile private var lastGood: Reading? = null
    @Volatile private var lastGoodAt = 0L

    companion object {
        /** Jak długo po wybrzmieniu dźwięku zostaje na ekranie ostatni dobry odczyt. */
        const val HOLD_MS = 6000L
    }

    /* ---------- Ustawienia ---------- */

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString("motyw", mode.name).apply()
        _state.update { it.copy(theme = mode) }
    }

    fun setA4(value: Double) {
        val v = (Math.round(value * 10.0) / 10.0).coerceIn(415.0, 466.0)
        prefs.edit().putFloat("a4", v.toFloat()).apply()
        targets = DoubleArray(88) { Pitch.midiToHz(21 + it, v) }
        lastGood = null
        _state.update { it.copy(a4 = v) }
        tone?.setFrequency(toneHz())
    }

    fun setMicDenied(denied: Boolean) = _state.update { it.copy(micDenied = denied) }

    /* ---------- Sterowanie ---------- */

    fun toggleFreeze() = _state.update { it.copy(frozen = !it.frozen) }

    /** Dotknięcie klawisza blokuje go; ponowne dotknięcie tego samego wraca do rozpoznawania. */
    fun tapKey(midi: Int) {
        lastGood = null
        _state.update {
            if (it.lockedMidi == midi) it.copy(lockedMidi = null)
            else it.copy(lockedMidi = midi, midi = midi, reading = null)
        }
        session?.reset()
        tone?.setFrequency(toneHz())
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
        session = TuningSession(cap).also { it.reset() }
        _state.update { it.copy(listening = true, micDenied = false) }

        job = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val s = _state.value
                if (s.frozen || s.tone) {
                    delay(150)
                    continue
                }
                val r = session?.pollAuto(s.lockedMidi, targets, bArr, 20.0)
                if (r != null) onReading(r)
                delay(200)
            }
        }
    }

    fun stop() {
        tone?.stop(); tone = null
        job?.cancel(); job = null
        capture?.stop(); capture = null
        session = null
        _state.update { it.copy(listening = false, tone = false) }
    }

    private fun onReading(r: Reading) {
        val now = System.currentTimeMillis()
        val s = _state.value
        var shown = r
        if (r.quality == Quality.GOOD) {
            lastGood = r
            lastGoodAt = now
        } else if (r.quality != Quality.CLIPPING) {
            val g = lastGood
            if (g != null && now - lastGoodAt < HOLD_MS && (s.lockedMidi == null || s.lockedMidi == g.midi)) {
                shown = g.copy(stale = true)
            }
        }
        val midi = s.lockedMidi ?: if (shown.midi != 0) shown.midi else s.midi
        _state.update { it.copy(reading = shown, midi = midi) }
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }
}
