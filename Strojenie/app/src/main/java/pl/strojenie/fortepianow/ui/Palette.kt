package pl.strojenie.fortepianow.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class ThemeMode(val label: String) { NIGHT("Noc"), DAY("Dzień"), AUTO("Auto") }

/** Wszystkie kolory ekranu w jednym miejscu: tryb nocny i dzienny. */
class Palette(
    val dark: Boolean,
    val bar: Color,        // pasek górny
    val bg: Color,         // tło ekranu
    val strip: Color,      // tło paska strobo
    val panel: Color,      // tło wykresu widma
    val text: Color,       // tekst główny
    val dim: Color,        // tekst przygaszony
    val accent: Color,     // nazwa dźwięku, ikony, aktywny klawisz
    val needle: Color,     // wskazówka pomiaru i znacznik piku
    val line: Color,       // cienkie linie, ramki
    val pill: Color,       // tło grup ikon
    val keyGap: Color,     // tło między klawiszami
    val strobe: Color,     // jasne pasma stroboskopu (stonowane, by nie męczyły oczu)
    val red: Color,        // wskazówka stroboskopu, stała kreska i zaznaczenia w wykresach
)

/** Cztery skórki kolorystyczne; każda ma wariant dzienny i nocny. */
enum class Skin { TURKUS, BURSZTYN, LESNY, GRAFIT }


private val RED_DAY = Color(0xFFFF0000)
private val RED_NIGHT = Color(0xFFD9473B)     // w nocy przygaszona czerwień

fun paletteFor(skin: Skin, dark: Boolean): Palette = if (dark) when (skin) {
    Skin.TURKUS -> Palette(true, Color(0xFF0E1112), Color(0xFF23282A), Color(0xFF15191A), Color(0xFF1C2123),
        Color(0xFFD9DEDD), Color(0xFF8E9899), Color(0xFF3FA89E), Color(0xFFE0A23A), Color(0xFF3E4749),
        Color(0xFF181C1D), Color(0xFF111415), Color(0xFF1E6B66), RED_NIGHT)
    Skin.BURSZTYN -> Palette(true, Color(0xFF120E0B), Color(0xFF2A231D), Color(0xFF17120E), Color(0xFF211B16),
        Color(0xFFE2D8CC), Color(0xFF9A8D7E), Color(0xFFC48A3A), Color(0xFF7DB5A3), Color(0xFF4A3F34),
        Color(0xFF1B1511), Color(0xFF110D0A), Color(0xFF7A4F1E), RED_NIGHT)
    Skin.LESNY -> Palette(true, Color(0xFF0E120E), Color(0xFF222922), Color(0xFF141914), Color(0xFF1B211B),
        Color(0xFFD6DDD3), Color(0xFF8A9788), Color(0xFF6FA86A), Color(0xFFD2A24E), Color(0xFF3D4A3D),
        Color(0xFF171C17), Color(0xFF111511), Color(0xFF3A6A3A), RED_NIGHT)
    Skin.GRAFIT -> Palette(true, Color(0xFF101114), Color(0xFF25272C), Color(0xFF16171A), Color(0xFF1D1F23),
        Color(0xFFD8DADF), Color(0xFF8D919A), Color(0xFF8FA3C7), Color(0xFFC9A56A), Color(0xFF40434A),
        Color(0xFF1A1B1F), Color(0xFF121316), Color(0xFF3D4F78), RED_NIGHT)
} else when (skin) {
    Skin.TURKUS -> Palette(false, Color(0xFFF3F5F6), Color(0xFFE3E7E9), Color(0xFFF2F4F3), Color(0xFFFCFCF4),
        Color(0xFF14181A), Color(0xFF626C70), Color(0xFF1B8A80), Color(0xFFD97A00), Color(0xFFB4BCC0),
        Color(0xFFDDE2E4), Color(0xFF8C969A), Color(0xFF8CCBC4), RED_DAY)
    Skin.BURSZTYN -> Palette(false, Color(0xFFF3EEE6), Color(0xFFE6DFD3), Color(0xFFF6F1E8), Color(0xFFFCFCF4),
        Color(0xFF2A2118), Color(0xFF6E6355), Color(0xFFA86B14), Color(0xFF2F7F6E), Color(0xFFC2B7A6),
        Color(0xFFDDD4C4), Color(0xFF9A8E7C), Color(0xFFE0B66E), RED_DAY)
    Skin.LESNY -> Palette(false, Color(0xFFEEF2EB), Color(0xFFDFE5DA), Color(0xFFF3F6F0), Color(0xFFFCFCF4),
        Color(0xFF1D2419), Color(0xFF5F6B5A), Color(0xFF3F7F3A), Color(0xFFB5711A), Color(0xFFB3BDAE),
        Color(0xFFD6DDD0), Color(0xFF8A9786), Color(0xFFA9D3A3), RED_DAY)
    Skin.GRAFIT -> Palette(false, Color(0xFFEEF0F3), Color(0xFFDFE2E7), Color(0xFFF3F4F6), Color(0xFFFCFCF4),
        Color(0xFF1A1D22), Color(0xFF5E6572), Color(0xFF3E5C94), Color(0xFFA56A1E), Color(0xFFB1B6C0),
        Color(0xFFD6DAE0), Color(0xFF8B919D), Color(0xFFAFC0E3), RED_DAY)
}

val NightPalette = paletteFor(Skin.TURKUS, true)
val DayPalette = paletteFor(Skin.TURKUS, false)

val LocalPalette = staticCompositionLocalOf { NightPalette }
