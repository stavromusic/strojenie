package pl.strojenie.fortepianow.engine

import kotlin.math.sqrt

/**
 * Temperacja oktawy F3-E4 wg "Tuning graph" i "Big 3rd's" dostarczonych przez użytkownika.
 *
 * Każdy krok to interwał z zadaną szybkością dudnień (w uderzeniach na sekundę):
 *  - kwarta "większa" (4:3): 3. alikwot górnego dźwięku jest o [beats] Hz wyższy od 4. alikwotu dolnego,
 *  - kwinta "mniejsza" (3:2): 3. alikwot dolnego jest o [beats] Hz wyższy od 2. alikwotu górnego,
 *  - tercja wielka "większa" (5:4, tylko kontrola): 4. alikwot górnego o [beats] Hz wyższy od 5. dolnego.
 * Alikwoty uwzględniają nieharmoniczność B każdej struny: f_n = n * f0 * sqrt(1 + B n^2).
 * Wysokości wyliczane są łańcuchowo, od A3 = A4/2.
 */
object TemperamentPlan {
    enum class Kind { FOURTH_WIDE, FIFTH_NARROW, THIRD_WIDE }

    /**
     * @param number numer kroku z wykresu (1..14; 5/6 i 10/11 w oryginale są łączone)
     * @param lower dolny dźwięk interwału (MIDI), @param upper górny (MIDI)
     * @param tune dźwięk nastawiany w tym kroku (null = tylko kontrola)
     */
    data class Step(val number: Int, val kind: Kind, val lower: Int, val upper: Int, val tune: Int?, val beats: Double)

    // MIDI: F3=53, F#3=54, G3=55, G#3=56, A3=57, A#3=58, B3=59, C4=60, C#4=61, D4=62, D#4=63, E4=64
    val STEPS: List<Step> = listOf(
        Step(1, Kind.FOURTH_WIDE, 57, 62, 62, 0.89),
        Step(2, Kind.FIFTH_NARROW, 55, 62, 55, 0.63),
        Step(3, Kind.FOURTH_WIDE, 55, 60, 60, 0.81),
        Step(4, Kind.FIFTH_NARROW, 53, 60, 53, 0.56),
        Step(5, Kind.FOURTH_WIDE, 53, 58, 58, 0.73),
        Step(6, Kind.FOURTH_WIDE, 58, 63, 63, 0.93),
        Step(7, Kind.FIFTH_NARROW, 56, 63, 56, 0.65),
        Step(8, Kind.FOURTH_WIDE, 56, 61, 61, 0.85),
        Step(9, Kind.FIFTH_NARROW, 54, 61, 54, 0.59),
        Step(13, Kind.FOURTH_WIDE, 54, 59, 59, 0.77),
        Step(13, Kind.FOURTH_WIDE, 59, 64, 64, 0.97),
        Step(13, Kind.FIFTH_NARROW, 57, 64, null, 0.69),          // kontrola zamknięcia koła: A3-E4
    )

    /** Tercje wielkie (kontrola), kolejno od E3-G#3 do C4-E4: dolny dźwięk, dudnienia. */
    val THIRDS: List<Step> = listOf(
        Step(1, Kind.THIRD_WIDE, 52, 56, null, 6.0),
        Step(2, Kind.THIRD_WIDE, 53, 57, null, 6.5),
        Step(3, Kind.THIRD_WIDE, 54, 58, null, 7.0),
        Step(4, Kind.THIRD_WIDE, 55, 59, null, 7.6),
        Step(5, Kind.THIRD_WIDE, 56, 60, null, 7.9),
        Step(6, Kind.THIRD_WIDE, 57, 61, null, 8.6),
        Step(7, Kind.THIRD_WIDE, 58, 62, null, 8.8),
        Step(8, Kind.THIRD_WIDE, 59, 63, null, 9.3),
        Step(9, Kind.THIRD_WIDE, 60, 64, null, 9.8),
        Step(10, Kind.THIRD_WIDE, 61, 65, null, 10.5),   // C#4-F4: przedłużenie ciągu tercji ze schematu użytkownika
    )

    const val FIRST = 53      // F3
    const val LAST = 64       // E4

    private fun mult(b: Double, n: Int) = sqrt(1.0 + b * n * n)

    /** Dudnienia (Hz, ze znakiem: dodatnie = zgodnie z nazwą kroku) interwału dla podanych f0 i B. */
    fun beat(kind: Kind, fLow: Double, bLow: Double, fUp: Double, bUp: Double): Double = when (kind) {
        Kind.FOURTH_WIDE -> 3 * fUp * mult(bUp, 3) - 4 * fLow * mult(bLow, 4)
        Kind.FIFTH_NARROW -> 3 * fLow * mult(bLow, 3) - 2 * fUp * mult(bUp, 2)
        Kind.THIRD_WIDE -> 4 * fUp * mult(bUp, 4) - 5 * fLow * mult(bLow, 5)
    }

    /**
     * Wysokości f0 (Hz) dźwięków F3..E4 (MIDI 53..64) wg wykresu, przy A3 = [a4]/2.
     * [b] daje nieharmoniczność dźwięku o numerze MIDI.
     */
    fun compute(a4: Double, b: (Int) -> Double): DoubleArray {
        val f = DoubleArray(LAST - FIRST + 1)
        f[57 - FIRST] = a4 / 2.0
        for (s in STEPS) {
            val t = s.tune ?: continue
            val bl = b(s.lower); val bu = b(s.upper)
            val fl = f[s.lower - FIRST]; val fu = f[s.upper - FIRST]
            f[t - FIRST] = when (s.kind) {
                Kind.FOURTH_WIDE -> (4 * fl * mult(bl, 4) + s.beats) / (3 * mult(bu, 3))          // t == upper
                Kind.FIFTH_NARROW -> (2 * fu * mult(bu, 2) + s.beats) / (3 * mult(bl, 3))         // t == lower
                Kind.THIRD_WIDE -> error("tercje służą tylko do kontroli")
            }
        }
        return f
    }

    /** Wynik kontroli: rzeczywiste dudnienia danego interwału w wyliczonej temperacji. */
    fun measuredBeat(freqs: DoubleArray, s: Step, b: (Int) -> Double): Double =
        beat(s.kind, freqs[s.lower - FIRST], b(s.lower), freqs[s.upper - FIRST], b(s.upper))
}
