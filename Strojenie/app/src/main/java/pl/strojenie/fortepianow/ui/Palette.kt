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
)

val NightPalette = Palette(
    dark = true,
    bar = Color(0xFF000000),
    bg = Color(0xFF2B2E31),
    strip = Color(0xFF111314),
    panel = Color(0xFF232628),
    text = Color(0xFFF2F5F6),
    dim = Color(0xFF9AA3A7),
    accent = Color(0xFF4FD1C5),
    needle = Color(0xFFFFB020),
    line = Color(0xFF4A5054),
    pill = Color(0xFF1C1F21),
    keyGap = Color(0xFF111314),
)

val DayPalette = Palette(
    dark = false,
    bar = Color(0xFFF3F5F6),
    bg = Color(0xFFE3E7E9),
    strip = Color(0xFFF7F9FA),
    panel = Color(0xFFFCFCF4),
    text = Color(0xFF14181A),
    dim = Color(0xFF626C70),
    accent = Color(0xFF008C82),
    needle = Color(0xFFD97A00),
    line = Color(0xFFB4BCC0),
    pill = Color(0xFFDDE2E4),
    keyGap = Color(0xFF8C969A),
)

val LocalPalette = staticCompositionLocalOf { NightPalette }
