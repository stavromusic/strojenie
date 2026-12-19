package pl.strojenie.fortepianow.ui

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import java.util.Locale
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.Quality

private val PL = Locale("pl", "PL")
private val NAMES = arrayOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "B", "H")

fun noteLabel(midi: Int): String = NAMES[midi % 12] + (midi / 12 - 1)

@Composable
fun MainScreen(vm: TunerViewModel) {
    val st by vm.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    // Tryb Auto: noc od zachodu do wschodu słońca według lokalizacji i czasu telefonu (sprawdzane co minutę).
    val ctx = LocalContext.current
    val locPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }
    var sunNight by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(st.theme) {
        if (st.theme != ThemeMode.AUTO) return@LaunchedEffect
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            locPermission.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        while (true) {
            val (lat, lon) = SunTimes.location(ctx)
            sunNight = SunTimes.isNight(System.currentTimeMillis(), lat, lon)
            kotlinx.coroutines.delay(60_000L)
        }
    }
    val dark = when (st.theme) {
        ThemeMode.NIGHT -> true
        ThemeMode.DAY -> false
        ThemeMode.AUTO -> sunNight ?: systemDark
    }
    val pal = paletteFor(st.skin, dark)

    val view = LocalView.current
    SideEffect {
        val win = (view.context as? Activity)?.window
        if (win != null) {
            val c = WindowCompat.getInsetsController(win, view)
            c.isAppearanceLightStatusBars = !pal.dark
            c.isAppearanceLightNavigationBars = !pal.dark
        }
    }

    var menu by remember { mutableStateOf(false) }
    var screen by remember { mutableStateOf(0) }   // 0 = strojenie, 1 = nieharmoniczność
    // Stroboskop: pasma włączone/wyłączone (zostaje sama kreska) i powiększenie skali w poziomie.
    var strobeBands by remember { mutableStateOf(true) }
    var harmMode by remember { mutableIntStateOf(0) }          // 0: widmo, 1: harmoniczne (żółte), 2: dwa dźwięki (czerwone drugie)
    var baseA by remember { mutableStateOf<List<pl.strojenie.fortepianow.engine.Partial>>(emptyList()) }
    var baseMidi by remember { mutableIntStateOf(0) }
    val harmonics = harmMode > 0
    val keyGeom = remember { KeyGeom() }
    var strobeZoom by remember { mutableStateOf(1f) }

    CompositionLocalProvider(LocalPalette provides pal) {
        BoxWithConstraints(Modifier.fillMaxSize().background(pal.bg)) {
            val landscape = maxWidth > maxHeight
            val r = st.reading
            val good = r != null && r.quality == Quality.GOOD && r.f0 > 0.0
            val shownMidi = st.lockedMidi ?: st.midi
            val targetHz = if (shownMidi != 0) vm.targetFor(shownMidi) else 0.0
            val cents: Double? = if (good) r!!.cents else null
            val hzShown: Double = if (good) targetHz * Math.pow(2.0, r!!.cents / 1200.0) else targetHz
            val stale = good && r!!.stale
            // Pasma stroboskopu tylko dla żywego, ustalonego dźwięku; po analizie znikają (zostaje wskazówka).
            val live = good && st.strobeLive
            val harmA = if (harmMode == 2) baseA else st.harmonics
            val harmB = if (harmMode == 2 && st.harmonicsMidi != baseMidi) st.harmonics else emptyList()
            val harmonicsLeft: Float? = (harmA + harmB).filter { it.n == 1 }.minOfOrNull { it.freq }?.let { f1 ->
                KeyLayout.xOf(69.0 + 12.0 * Math.log(f1 / 440.0) / Math.log(2.0))?.let { (it - 1.5f).coerceAtLeast(0f) }
            }
            val hint: String? =
                if (st.micDenied) "Brak dostępu do mikrofonu.\nWłącz go w ustawieniach aplikacji." else null

            if (screen == 1) InharmonicityScreen(st, vm) { screen = 0 } else if (screen == 2) TemperamentScreen(st, vm) { screen = 0 } else if (screen == 3) InstrumentsScreen(st, vm) { screen = 0 } else Column(Modifier.fillMaxSize()) {
                // ----- Pasek górny -----
                Box(
                    Modifier.fillMaxWidth().background(pal.bar)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(if (landscape) 48.dp else 56.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        IconPill {
                            IconButton(if (st.lockedMidi != null) IconType.LOCK else IconType.LOCK_OPEN,
                                active = st.lockedMidi != null) {
                                if (st.lockedMidi != null) vm.unlock() else vm.lock()
                            }
                            IconButton(IconType.STROBE, active = !strobeBands) { strobeBands = !strobeBands }
                            IconButton(
                                IconType.HARMONICS, active = harmonics,
                                tintOverride = if (harmMode == 2) pal.red else null
                            ) {
                                harmMode = (harmMode + 1) % 3
                                if (harmMode == 2) { baseA = st.harmonics; baseMidi = st.harmonicsMidi }
                            }
                            IconButton(IconType.FREEZE, active = st.frozen) { vm.toggleFreeze() }
                            IconButton(IconType.SPEAKER, active = st.tone) { vm.toggleTone() }
                        }
                        Box(Modifier.width(8.dp))
                        IconPill {
                            IconButton(IconType.TEMPER, active = false) { screen = 2 }
                            IconButton(IconType.INHARM, active = false) { screen = 1 }
                            IconButton(IconType.MORE, active = false) { menu = true }
                        }
                    }
                }

                val side = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

                // ----- Nazwa dźwięku i częstotliwość -----
                Readout(
                    note = if (shownMidi != 0) noteLabel(shownMidi) else "–",
                    hz = hzShown, cents = if (good) r!!.cents else 0.0, hasHz = shownMidi != 0,
                    active = good, stale = stale, landscape = landscape,
                    modifier = side.fillMaxWidth()
                )

                // ----- Strobo -----
                StrobeView(
                    cents = cents, stale = stale, zoom = strobeZoom, onZoom = { strobeZoom = it }, bands = strobeBands && live,
                    modifier = Modifier.fillMaxWidth().height(if (landscape) (if (harmonics) 46.dp else 62.dp) else 84.dp)
                )
                Box(Modifier.fillMaxWidth().height(if (landscape) 4.dp else 28.dp), contentAlignment = Alignment.Center) {
                    // Częstotliwość docelowa wybranej nuty (przy zmierzonej wartości widać ją w nagłówku).
                    if (!landscape && shownMidi != 0) {
                        Text(
                            String.format(PL, "%.2f Hz", targetHz), color = pal.text, fontSize = 17.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // ----- Widmo -----
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (harmonics) {
                        HarmonicsView(
                            a = harmA, b = harmB, stale = stale, geom = keyGeom,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else Box(side.fillMaxSize().padding(horizontal = if (landscape) 6.dp else 0.dp)) {
                        SpectrumPanel(
                            slice = if (good) r!!.slice else null, unison = if (good) r!!.unison else null, noteKey = shownMidi,
                            stale = stale, hint = hint,
                            modifier = Modifier.fillMaxSize()
                        )
                        LevelMeter(
                            levelFlow = vm.level,
                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 3.dp, top = 6.dp, bottom = 6.dp)
                                .width(7.dp).fillMaxHeight()
                        )
                    }
                }

                // ----- Klawiatura -----
                Box(Modifier.fillMaxWidth().background(pal.keyGap)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
                    KeyboardView(
                        activeMidi = shownMidi, locked = st.lockedMidi != null, dimmed = stale,
                        fitAll = landscape,
                        scrollToLeft = if (harmonics && !landscape) harmonicsLeft else null,
                        onTapKey = { vm.tapKey(it) }, geom = keyGeom,
                        measureMidi = st.measureMidi, measureDone = st.measureDone,
                        modifier = Modifier.fillMaxWidth().height(if (landscape) KEYBOARD_HEIGHT_LANDSCAPE else KEYBOARD_HEIGHT_PORTRAIT)
                    )
                }
            }

            if (menu) SettingsDialog(st, vm, onInstruments = { menu = false; screen = 3 }) { menu = false }
        }
    }
}

@Composable
private fun Readout(
    note: String, hz: Double, cents: Double, hasHz: Boolean,
    active: Boolean, stale: Boolean, landscape: Boolean, modifier: Modifier
) {
    val pal = LocalPalette.current
    val noteColor = if (active) (if (stale) pal.accent.copy(alpha = 0.55f) else pal.accent) else pal.dim
    val line = if (hasHz) String.format(PL, "%.2f Hz %+.2f ¢", hz, cents) else "– Hz"
    val lineColor = if (active) pal.text else pal.dim
    if (landscape) {
        Row(modifier.height(54.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            Text(note, color = noteColor, fontSize = 38.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.width(16.dp))
            Text(line, color = lineColor, fontSize = 22.sp)
        }
    } else {
        Column(modifier.height(112.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(note, color = noteColor, fontSize = 56.sp, fontWeight = FontWeight.Bold)
            Text(line, color = lineColor, fontSize = 24.sp)
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Box(
        Modifier.height(40.dp).background(if (selected) pal.accent else pal.pill, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) pal.bar else pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, softWrap = false)
    }
}

@Composable
private fun SettingsDialog(st: TunerState, vm: TunerViewModel, onInstruments: () -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.94f).background(pal.bar, RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Wygląd", color = pal.dim, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in ThemeMode.values()) Chip(m.label, st.theme == m) { vm.setTheme(m) }
            }
            // Cztery skórki kolorystyczne: kółka w kolorze akcentu danej skórki.
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                for (sk in Skin.values()) {
                    val c = paletteFor(sk, pal.dark)
                    Box(
                        Modifier.size(40.dp)
                            .clickable { vm.setSkin(sk) }
                            .background(c.bg, CircleShape)
                            .border(if (st.skin == sk) 3.dp else 1.dp, if (st.skin == sk) pal.text else pal.line, CircleShape)
                            .padding(7.dp)
                            .background(c.accent, CircleShape)
                    )
                }
            }
            Text("Strój A4", color = pal.dim, fontSize = 14.sp)
            // Suwak częstotliwości A4 z krokiem 0,01 Hz i podgląd wartości w ramce pod nim.
            Box(
                Modifier.fillMaxWidth().height(52.dp).border(1.5.dp, pal.line, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(String.format(PL, "%.2f Hz", st.a4), color = pal.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = st.a4.toFloat().coerceIn(415f, 466f),
                onValueChange = { vm.setA4(Math.round(it * 100.0) / 100.0) },
                valueRange = 415f..466f,
                colors = SliderDefaults.colors(
                    thumbColor = pal.accent, activeTrackColor = pal.accent, inactiveTrackColor = pal.pill
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Chip("−1", false) { vm.setA4(st.a4 - 1.0) }
                Chip("−0,1", false) { vm.setA4(st.a4 - 0.1) }
                Chip("+0,1", false) { vm.setA4(st.a4 + 0.1) }
                Chip("+1", false) { vm.setA4(st.a4 + 1.0) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("440", st.a4 == 440.0) { vm.setA4(440.0) }
                Chip("442", st.a4 == 442.0) { vm.setA4(442.0) }
                Chip("415", st.a4 == 415.0) { vm.setA4(415.0) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Kalibruj 440 Hz", false) { vm.calibrate440() }
                Chip("Zeruj kalibrację", false) { vm.resetCalibration() }
            }
            // Wynik kalibracji (dane, nie opis): aktualna poprawka i komunikat po użyciu przycisku.
            Text(
                (if (st.calibMsg.isNotEmpty()) st.calibMsg + "   " else "") +
                    "Poprawka: " + String.format(PL, "%+.2f ¢", st.calibCents),
                color = pal.dim, fontSize = 14.sp
            )
            Chip("Instrumenty", false) { onInstruments() }
            Chip("Wyczyść pomiary B", false) { vm.clearB() }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { Chip("Gotowe", true, onClose) }
        }
    }
}
