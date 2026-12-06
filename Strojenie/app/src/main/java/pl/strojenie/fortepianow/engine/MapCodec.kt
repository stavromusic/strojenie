package pl.strojenie.fortepianow.engine

/**
 * Prosta, niezależna od ustawień regionalnych serializacja map klawisz(MIDI) -> wartość
 * do kolumny tekstowej, np. "60:1.2E-4;61:1.3E-4". Używana dla zmierzonych B i korekt ręcznych.
 */
object MapCodec {
    fun encode(map: Map<Int, Double>): String =
        map.entries.sortedBy { it.key }.joinToString(";") { "${it.key}:${it.value}" }

    /** Uszkodzone wpisy są pomijane, a nie przerywają odczytu. */
    fun decode(text: String): Map<Int, Double> {
        if (text.isBlank()) return emptyMap()
        val out = LinkedHashMap<Int, Double>()
        for (part in text.split(';')) {
            val kv = part.split(':')
            if (kv.size != 2) continue
            val k = kv[0].trim().toIntOrNull() ?: continue
            val v = kv[1].trim().toDoubleOrNull() ?: continue
            if (v.isNaN() || v.isInfinite()) continue
            out[k] = v
        }
        return out
    }
}
