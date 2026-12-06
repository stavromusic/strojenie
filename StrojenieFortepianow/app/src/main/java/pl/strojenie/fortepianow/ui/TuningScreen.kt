package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.Quality
import java.util.Locale

/* Własna, ciemna paleta do pracy w słabo oświetlonych salach. */
internal val Bg = Color(0xFF0E1315)
internal val Panel = Color(0xFF182125)
internal val PanelHigh = Color(0xFF26343A)
internal val Accent = Color(0xFF4FD1C5)      // turkus
internal val Warm = Color(0xFFFFB454)        // bursztyn
internal val Bad = Color(0xFFFF6B6B)
internal val Good = Color(0xFF6EE7A0)
internal val TextMain = Color(0xFFE6EEF0)
internal val TextDim = Color(0xFF8FA3A8)

@Composable
fun StrojenieTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, background = Bg, surface = Panel,
            onPrimary = Color.Black, onBackground = TextMain, onSurface = TextMain
        ),
        content = content
    )
}

/** Liczba w formacie polskim (przecinek), opcjonalnie ze znakiem plus. */
internal fun fmt(value: Double, digits: Int = 1, plus: Boolean = false): String {
    val s = String.format(Locale("pl", "PL"), "%.${digits}f", value)
    return if (plus && value > 0) "+$s" else s
}

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            content()
        }
    }
}


/** Czy ekran jest poziomy (ustawiane w AppRoot). */
internal val LocalLandscape = compositionLocalOf { false }

/* ------------------------------------------------------------------------------------------
 * Główne okno strojenia: nuta, odczyt, stroboskop, skala centów, widmo i klawiatura.
 * Układ jest stały (bez przewijania) w pionie i w poziomie.
 * Dźwięk jest rozpoznawany automatycznie; dotknięcie klawisza blokuje wybraną nutę.
 * ---------------------------------------------------------------------------------------- */

@Composable
fun TunerScreen(st: TuningUiState, vm: TuningViewModel, onOpenRaise: () -> Unit) {
    val land = LocalLandscape.current
    var a4Dialog by remember { mutableStateOf(false) }
    val reading = st.reading
    val good = reading != null && reading.quality == Quality.GOOD
    val stale = reading?.stale == true
    val cents = if (good) reading?.cents else null
    val activeKey = if (good) st.midi else null

    Column(Modifier.fillMaxSize()) {
        if (land) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeRow(st, vm) { a4Dialog = true }
                if (st.offsetMode) OffsetRow(st, vm)
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Readout(st, good, cents, big = false)
                        Spacer(Modifier.weight(1f))
                        StrobeView(if (stale) null else cents, Modifier.fillMaxWidth().height(34.dp))
                        CentsRuler(cents, Modifier.fillMaxWidth().height(46.dp))
                    }
                    Column(Modifier.weight(1.4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SpectrumOrUnison(st, vm, Modifier.weight(1f).fillMaxWidth().alpha(if (stale) 0.6f else 1f))
                        StatusLine(st)
                    }
                }
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ModeRow(st, vm) { a4Dialog = true }
                if (st.offsetMode) OffsetRow(st, vm)
                Readout(st, good, cents, big = true)
                StrobeView(if (stale) null else cents, Modifier.fillMaxWidth().height(36.dp))
                CentsRuler(cents, Modifier.fillMaxWidth().height(46.dp))
                SpectrumOrUnison(st, vm, Modifier.weight(1f).fillMaxWidth().alpha(if (stale) 0.6f else 1f))
                StatusLine(st)
            }
        }
        PianoKeyboard(
            modifier = Modifier.fillMaxWidth().height(if (land) 56.dp else 84.dp),
            selected = st.lockedMidi,
            active = activeKey,
            onKey = { vm.selectKey(it) }
        )
    }
    if (a4Dialog) A4Dialog(st, vm, onOpenRaise = { a4Dialog = false; onOpenRaise() }, onDismiss = { a4Dialog = false })
}

@Composable
private fun ModeRow(st: TuningUiState, vm: TuningViewModel, onA4: () -> Unit) {
    val locked = st.lockedMidi != null
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = locked,
            onClick = { if (locked) vm.unlockKey() else vm.selectKey(st.midi) },
            label = { Text(if (locked) "Blok. ${st.noteName} ✕" else "Auto", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        )
        FilterChip(
            selected = st.mode == TuningMode.UNISON,
            onClick = { vm.setMode(if (st.mode == TuningMode.UNISON) TuningMode.SINGLE else TuningMode.UNISON) },
            label = { Text("Unison", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        )
        FilterChip(
            selected = st.offsetMode,
            onClick = { if (st.offsetMode) vm.stopOffset(false) else vm.startOffset() },
            label = { Text("Offset", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        )
        FilterChip(
            selected = kotlin.math.abs(st.a4 - 440.0) > 0.05,
            onClick = onA4,
            label = { Text("A4 ${fmt(st.a4, 1)}", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        )
    }
}

/** Pasek automatycznego offsetu: bieżąca mediana, liczba klawiszy i przyciski. */
@Composable
private fun OffsetRow(st: TuningUiState, vm: TuningViewModel) {
    Row(
        Modifier.fillMaxWidth().background(PanelHigh, MaterialTheme.shapes.small).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val off = st.offsetCents
        Text(
            when {
                st.offsetApplied -> "Offset ${fmt(off ?: 0.0, 1, true)} ct zastosowany • A4 = ${fmt(st.a4, 2)} Hz"
                off == null -> "Offset: zagraj kilka klawiszy (${st.offsetKeys}/$OFFSET_AUTO_KEYS)"
                else -> "Offset ${fmt(off, 1, true)} ct • klawiszy ${st.offsetKeys}/$OFFSET_AUTO_KEYS"
            },
            color = if (st.offsetApplied) Good else Warm, fontSize = 12.sp, maxLines = 2,
            modifier = Modifier.weight(1f)
        )
        if (!st.offsetApplied) {
            androidx.compose.material3.TextButton(
                onClick = { vm.applyOffset() }, enabled = st.offsetCents != null,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
            ) { Text("Zastosuj", fontSize = 12.sp) }
        }
        androidx.compose.material3.TextButton(
            onClick = { vm.stopOffset(true) },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
        ) { Text(if (st.offsetApplied) "Cofnij" else "Anuluj", fontSize = 12.sp) }
    }
}

/** Okno ustawiania A4 (wyżej / niżej) z dostępem do podniesienia stroju. */
@Composable
private fun A4Dialog(st: TuningUiState, vm: TuningViewModel, onOpenRaise: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wysokość A4: ${fmt(st.a4, 1)} Hz") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((label, delta) in listOf("−1" to -1.0, "−0,1" to -0.1, "+0,1" to 0.1, "+1" to 1.0)) {
                        OutlinedButton(
                            onClick = { vm.setA4(Math.round((st.a4 + delta) * 10) / 10.0) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(label, fontSize = 13.sp, maxLines = 1) }
                    }
                }
                androidx.compose.material3.Slider(
                    value = st.a4.toFloat(),
                    onValueChange = { vm.setA4(Math.round(it * 10) / 10.0) },
                    valueRange = 415f..466f
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (preset in listOf(415.0, 435.0, 440.0, 442.0, 443.0)) {
                        FilterChip(
                            selected = kotlin.math.abs(st.a4 - preset) < 0.05,
                            onClick = { vm.setA4(preset) },
                            label = { Text(fmt(preset, 0), fontSize = 11.sp, maxLines = 1, softWrap = false) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                OutlinedButton(onClick = onOpenRaise, modifier = Modifier.fillMaxWidth()) {
                    Text("Podniesienie stroju…", maxLines = 1)
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("OK") } }
    )
}

@Composable
private fun Readout(st: TuningUiState, good: Boolean, cents: Double?, big: Boolean) {
    val reading = st.reading
    val noteSize = if (big) 60.sp else 46.sp
    val centsSize = if (big) 36.sp else 28.sp
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                st.noteName,
                color = if (good) TextMain else TextDim,
                fontSize = noteSize, fontWeight = FontWeight.Bold, maxLines = 1
            )
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (good && reading != null) "${fmt(reading.f0, 2)} Hz" else "— Hz",
                    color = TextMain, fontSize = if (big) 20.sp else 16.sp, maxLines = 1
                )
                Text(
                    if (cents != null) "${fmt(cents, 1, true)} ct" else "— ct",
                    color = centsColor(cents), fontSize = centsSize, fontWeight = FontWeight.SemiBold, maxLines = 1
                )
            }
        }
        Text(
            "cel ${fmt(st.targetHz, 2)} Hz • rozciągnięcie ${fmt(st.stretchCents, 1, true)} ct",
            color = TextDim, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 1
        )
        // Odległość od wzorca: dla A4 od razu widać, jak daleko instrument jest od A = 440 Hz.
        val vs = st.vsEqualCents
        Text(
            if (vs != null) "względem A4 = ${fmt(st.a4, 1)} Hz (strój równomierny): ${fmt(vs, 1, true)} ct" else " ",
            color = if (vs != null) centsColor(vs) else TextDim,
            fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1
        )
    }
}

@Composable
private fun SpectrumOrUnison(st: TuningUiState, vm: TuningViewModel, modifier: Modifier) {
    if (st.mode == TuningMode.UNISON) {
        Box(modifier.background(Panel, MaterialTheme.shapes.medium).padding(8.dp)) {
            UnisonPanel(st, onPartial = { vm.setPartial(it) })
        }
    } else {
        val slice = st.reading?.takeIf { it.quality == Quality.GOOD }?.slice
        SpectrumView(slice, modifier)
    }
}

@Composable
private fun StatusLine(st: TuningUiState) {
    Text(
        st.message,
        color = if (st.reading?.quality == Quality.CLIPPING) Bad else Warm,
        fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 2,
        modifier = Modifier.fillMaxWidth().heightIn(min = 16.dp)
    )
}

/** Panel unisonu: częstotliwość dudnień i rozdzielone składowe względem celu (bez przewijania). */
@Composable
private fun UnisonPanel(st: TuningUiState, onPartial: (Int) -> Unit) {
    val r = st.unison
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { onPartial(st.partial - 1) }) { Text("−") }
            Text("Alikwot ${st.partial} • ${fmt(st.unisonPartialHz, 2)} Hz", color = TextMain, fontSize = 15.sp, maxLines = 1)
            OutlinedButton(onClick = { onPartial(st.partial + 1) }) { Text("+") }
        }
        val big = when {
            r == null -> "—"
            !r.beating -> "zgrane"
            r.beatHz < 0.4 -> "< 0,4 Hz"
            else -> "${fmt(r.beatHz, 2)} Hz"
        }
        Text(
            big,
            color = when { r == null -> TextDim; !r.beating -> Good; else -> Warm },
            fontSize = 40.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
        )
        Text(
            when {
                r == null -> " "
                !r.beating -> "brak wyraźnych dudnień"
                r.beatReliable -> "dudnień na sekundę"
                else -> "dudnienia – wartość przybliżona"
            },
            color = TextDim, fontSize = 13.sp, maxLines = 1
        )
        if (r != null && r.lines.isNotEmpty()) {
            Text(
                r.lines.withIndex().joinToString("   ") { (i, l) -> "${i + 1}: ${fmt(r.lineCents(l), 1, true)} ct" } +
                    "  (składowe względem celu, ${fmt(r.segmentSeconds, 1)} s)",
                color = TextMain, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2
            )
        }
    }
}
