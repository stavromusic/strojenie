package pl.strojenie.fortepianow.engine

/**
 * Geometria klawiatury fortepianu (88 klawiszy, A0..C8). Wspólna dla rysowania klawiatury i
 * wykresów, żeby wykres był wyrównany poziomo z klawiaturą pod nim.
 */
object PianoGeometry {
    const val FIRST = 21
    const val LAST = 108

    private val BLACK_PITCH_CLASSES = intArrayOf(1, 3, 6, 8, 10)

    fun isBlack(midi: Int): Boolean = midi % 12 in BLACK_PITCH_CLASSES

    val whiteKeys: List<Int> = (FIRST..LAST).filter { !isBlack(it) }
    val blackKeys: List<Int> = (FIRST..LAST).filter { isBlack(it) }
    val whiteCount: Int get() = whiteKeys.size   // 52

    /** Liczba białych klawiszy o numerze mniejszym niż [midi]. */
    fun whitesBefore(midi: Int): Int = whiteKeys.count { it < midi }

    /**
     * Pozycja środka klawisza jako ułamek szerokości klawiatury (0..1).
     * Biały: środek jego pola; czarny: granica między sąsiednimi białymi.
     */
    fun centerFraction(midi: Int): Double {
        val before = whitesBefore(midi).toDouble()
        return if (isBlack(midi)) before / whiteCount else (before + 0.5) / whiteCount
    }

    /** Wysokość czarnych klawiszy jako ułamek wysokości klawiatury. */
    const val BLACK_HEIGHT_FRACTION = 0.62

    /** Szerokość czarnego klawisza jako ułamek szerokości białego. */
    const val BLACK_WIDTH_FRACTION = 0.62

    /**
     * Który klawisz leży pod dotkniętym punktem (współrzędne jako ułamki 0..1 szerokości i wysokości
     * klawiatury). Czarne klawisze mają pierwszeństwo w swojej górnej części.
     */
    fun keyAt(xFraction: Double, yFraction: Double): Int? {
        if (xFraction < 0.0 || xFraction >= 1.0 || yFraction < 0.0 || yFraction > 1.0) return null
        val whiteWidth = 1.0 / whiteCount
        if (yFraction <= BLACK_HEIGHT_FRACTION) {
            for (m in blackKeys) {
                if (kotlin.math.abs(xFraction - centerFraction(m)) <= whiteWidth * BLACK_WIDTH_FRACTION / 2.0) return m
            }
        }
        return whiteKeys[(xFraction / whiteWidth).toInt().coerceIn(0, whiteCount - 1)]
    }

    /** Numer klawisza dla etykiety oktawy: C1..C8 -> midi. */
    fun isC(midi: Int): Boolean = midi % 12 == 0

    /** Numer oktawy w zapisie naukowym (C4 = środkowe C = midi 60). */
    fun octaveOf(midi: Int): Int = midi / 12 - 1
}
