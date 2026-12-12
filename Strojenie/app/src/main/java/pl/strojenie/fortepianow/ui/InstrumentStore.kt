package pl.strojenie.fortepianow.ui

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID
import pl.strojenie.fortepianow.engine.MapCodec
import pl.strojenie.fortepianow.engine.OctaveRuleSettings

/** Zapisany instrument: pomiary B, zastosowana krzywa i ustawienia strojenia. */
data class Instrument(
    val id: String,
    val name: String,
    val savedAt: Long,
    val a4: Double,
    val measuredB: Map<Int, Double>,
    val appliedB: Map<Int, Double>,
    val octaveRule: OctaveRuleSettings,
    val appliedRule: OctaveRuleSettings,
    val octaveAuto: Boolean,
    val appliedAuto: Boolean,
)

/**
 * Zapis instrumentów w pamięci telefonu: jeden plik JSON na instrument w prywatnym katalogu aplikacji
 * (files/instrumenty). Nic nie wychodzi poza telefon; pliki znikają dopiero z odinstalowaniem aplikacji.
 */
class InstrumentStore(context: Context) {
    private val dir = File(context.filesDir, "instrumenty").apply { mkdirs() }

    fun list(): List<Instrument> =
        (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
            .mapNotNull { runCatching { parse(it.readText()) }.getOrNull() }
            .sortedByDescending { it.savedAt }

    fun save(i: Instrument) {
        // Zapis przez plik tymczasowy, żeby przerwany zapis nie uszkodził istniejącego instrumentu.
        val tmp = File(dir, "${i.id}.tmp")
        tmp.writeText(toJson(i).toString())
        val target = File(dir, "${i.id}.json")
        if (!tmp.renameTo(target)) { target.writeText(tmp.readText()); tmp.delete() }
    }

    fun delete(id: String) { File(dir, "$id.json").delete() }

    fun newId(): String = UUID.randomUUID().toString()

    /** Tekst JSON instrumentu do eksportu do pliku. */
    fun encode(i: Instrument): String = toJson(i).toString(2)

    /** Odczyt instrumentu z tekstu JSON (null, gdy plik nie jest instrumentem tej aplikacji). */
    fun decode(text: String): Instrument? = runCatching { parse(text) }.getOrNull()

    private fun toJson(i: Instrument) = JSONObject().apply {
        put("id", i.id); put("nazwa", i.name); put("zapisano", i.savedAt); put("a4", i.a4)
        put("pomiaryB", MapCodec.encode(i.measuredB)); put("zastosowaneB", MapCodec.encode(i.appliedB))
        put("zasada", i.octaveRule.encode()); put("zastosowanaZasada", i.appliedRule.encode())
        put("auto", i.octaveAuto); put("zastosowaneAuto", i.appliedAuto)
    }

    private fun parse(text: String): Instrument {
        val j = JSONObject(text)
        return Instrument(
            id = j.getString("id"), name = j.getString("nazwa"), savedAt = j.getLong("zapisano"),
            a4 = j.getDouble("a4").coerceIn(415.0, 466.0),
            measuredB = MapCodec.decode(j.optString("pomiaryB", "")),
            appliedB = MapCodec.decode(j.optString("zastosowaneB", "")),
            octaveRule = OctaveRuleSettings.parse(j.optString("zasada", "")),
            appliedRule = OctaveRuleSettings.parse(j.optString("zastosowanaZasada", "")),
            octaveAuto = j.optBoolean("auto", true), appliedAuto = j.optBoolean("zastosowaneAuto", true),
        )
    }
}
