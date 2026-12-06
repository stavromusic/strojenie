package pl.strojenie.fortepianow.data

import android.content.Context

/**
 * Zapis roboczy sesji (gdy nie wybrano instrumentu z bazy) oraz numer aktywnego instrumentu.
 * Dzięki temu pomiary nie giną po zamknięciu aplikacji, a po uruchomieniu wraca ostatni instrument.
 */
class ScratchStore(context: Context) {

    data class Data(
        val a4: Double,
        val temperament: String,
        val measuredB: String,
        val overrides: String,
        val octaveRules: String
    )

    private val prefs = context.applicationContext
        .getSharedPreferences("sesja_robocza", Context.MODE_PRIVATE)

    fun save(d: Data) {
        prefs.edit()
            .putString("a4", d.a4.toString())
            .putString("temperament", d.temperament)
            .putString("measuredB", d.measuredB)
            .putString("overrides", d.overrides)
            .putString("octaveRules", d.octaveRules)
            .apply()
    }

    /** Wczytuje sesję roboczą; null, gdy nic nie zapisano (lub zapis jest uszkodzony). */
    fun load(): Data? {
        val a4 = prefs.getString("a4", null)?.toDoubleOrNull() ?: return null
        return Data(
            a4 = a4,
            temperament = prefs.getString("temperament", "") ?: "",
            measuredB = prefs.getString("measuredB", "") ?: "",
            overrides = prefs.getString("overrides", "") ?: "",
            octaveRules = prefs.getString("octaveRules", "") ?: ""
        )
    }

    /** Kasuje tylko sesję roboczą (numer aktywnego instrumentu zostaje). */
    fun clear() {
        prefs.edit()
            .remove("a4").remove("temperament").remove("measuredB")
            .remove("overrides").remove("octaveRules")
            .apply()
    }

    var activeInstrumentId: Long
        get() = prefs.getLong("activeId", 0L)
        set(value) { prefs.edit().putLong("activeId", value).apply() }
}
