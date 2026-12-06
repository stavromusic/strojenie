package pl.strojenie.fortepianow.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.material3.Slider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.strojenie.fortepianow.data.Client
import pl.strojenie.fortepianow.data.Instrument
import pl.strojenie.fortepianow.data.Visit
import pl.strojenie.fortepianow.export.PdfExporter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Strony aplikacji. Główne okno strojenia jest zawsze pierwsze. */
enum class Page { MAIN, HARMONICS, CURVE, OCTAVES, RAISE, TONE, TEMPER, CLIENTS }

private fun formatDate(millis: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale("pl", "PL")).format(Date(millis))

/** Główny element aplikacji: nawigacja klienci -> instrumenty -> strojenie. */

@Composable
fun AppRoot(
    data: DataViewModel = viewModel(),
    tuning: TuningViewModel = viewModel()
) {
    val st by tuning.state.collectAsState()
    val active by data.active.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var page by remember { mutableStateOf(Page.MAIN) }
    val prefs = remember { context.getSharedPreferences("ustawienia", android.content.Context.MODE_PRIVATE) }
    var uiScale by remember { mutableStateOf(prefs.getFloat("skala_interfejsu", 1f).coerceIn(0.8f, 1.5f)) }
    var scaleDialog by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var needInstrument by remember { mutableStateOf(false) }
    var savingSession by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var pendingFile by remember { mutableStateOf<File?>(null) }

    // Aktywny instrument (także przywrócony po uruchomieniu) wczytuje swoje dane strojenia.
    LaunchedEffect(active?.instrument?.id) { active?.let { tuning.load(it.instrument) } }
    BackHandler(enabled = page != Page.MAIN) { page = Page.MAIN }

    fun saveActiveNow() {
        active?.let { data.saveInstrument(tuning.snapshot(it.instrument)) }
    }

    /** Karta strojenia z bieżących danych - także bez wybranego instrumentu. */
    fun buildCard(notes: String = ""): Triple<Client, Instrument, Visit> {
        val a = active
        val client = a?.client ?: Client(name = "(bez klienta)")
        val instrument = tuning.snapshot(a?.instrument ?: Instrument(clientId = 0L))
        val visit = Visit(
            instrumentId = instrument.id, dateMillis = System.currentTimeMillis(),
            finalA4 = st.a4, pitchRaise = st.raisePhase != RaisePhase.OFF, notes = notes
        )
        return Triple(client, instrument, visit)
    }

    fun sharePdf(card: Triple<Client, Instrument, Visit>) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { PdfExporter.export(context, card.first, card.second, card.third) }
                PdfExporter.share(context, file)
            } catch (e: Exception) {
                notice = "Nie udało się utworzyć karty PDF."
            }
        }
    }

    // Zapis karty w wybranym przez użytkownika miejscu na telefonie (systemowe okno wyboru pliku).
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        val file = pendingFile
        pendingFile = null
        if (uri != null && file != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { it.copyTo(out) }
                        }
                    }
                    notice = "Karta strojenia została zapisana w wybranym miejscu telefonu."
                } catch (e: Exception) {
                    notice = "Nie udało się zapisać pliku."
                }
            }
        }
    }

    // Android 9 i starsze: zapis do folderu "Pobrane" po zgodzie na dostęp do pamięci; bez zgody - okno wyboru pliku.
    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val file = pendingFile
        if (file != null) {
            if (granted) {
                pendingFile = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { PdfExporter.saveToDownloadsLegacy(file) }
                    notice = if (ok) "Karta zapisana w telefonie, w folderze Pobrane:\n${file.name}" else "Nie udało się zapisać pliku."
                }
            } else {
                createDocument.launch(file.name)
            }
        }
    }

    fun savePdfToPhone(card: Triple<Client, Instrument, Visit>) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { PdfExporter.export(context, card.first, card.second, card.third) }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    // Android 10+: zapis wprost do folderu "Pobrane" w telefonie.
                    val ok = withContext(Dispatchers.IO) { PdfExporter.saveToDownloads(context, file) }
                    notice = if (ok) "Karta zapisana w telefonie, w folderze Pobrane:\n${file.name}" else "Nie udało się zapisać pliku."
                } else {
                    val perm = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                    if (androidx.core.content.ContextCompat.checkSelfPermission(context, perm) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        val ok = withContext(Dispatchers.IO) { PdfExporter.saveToDownloadsLegacy(file) }
                        notice = if (ok) "Karta zapisana w telefonie, w folderze Pobrane:\n${file.name}" else "Nie udało się zapisać pliku."
                    } else {
                        pendingFile = file
                        writePermission.launch(perm)
                    }
                }
            } catch (e: Exception) {
                notice = "Nie udało się utworzyć karty PDF."
            }
        }
    }

    fun requestFinish() {
        if (active == null) needInstrument = true else finishing = true
    }

    val baseDensity = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(baseDensity.density * uiScale, baseDensity.fontScale)) {
    StrojenieTheme {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val land = maxWidth > maxHeight
                val savedToText = active?.let { a ->
                    "Zapis w instrumencie: " + listOf(a.client.name, a.instrument.make, a.instrument.model)
                        .filter { it.isNotBlank() }.joinToString(" ")
                } ?: "Zapis w sesji roboczej (bez instrumentu)"
                val menu: @Composable () -> Unit = {
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Klient i instrument") }, onClick = { menuOpen = false; page = Page.CLIENTS })
                        DropdownMenuItem(text = { Text("Zakończ wizytę") }, onClick = { menuOpen = false; requestFinish() })
                        DropdownMenuItem(text = { Text("Udostępnij kartę strojenia (PDF)") }, onClick = { menuOpen = false; sharePdf(buildCard()) })
                        DropdownMenuItem(text = { Text("Zapisz kartę PDF w telefonie") }, onClick = { menuOpen = false; savePdfToPhone(buildCard()) })
                        DropdownMenuItem(text = { Text("Obróć ekran (poziomo / pionowo)") }, onClick = { menuOpen = false; rotateScreen(context) })
                        DropdownMenuItem(text = { Text("Rozmiar interfejsu (${(uiScale * 100).toInt()}%)") }, onClick = { menuOpen = false; scaleDialog = true })
                        if (active != null) {
                            DropdownMenuItem(
                                text = { Text("Zamknij instrument (praca bez zapisu w bazie)") },
                                onClick = { menuOpen = false; saveActiveNow(); data.deactivate() }
                            )
                        }
                        DropdownMenuItem(text = { Text("Nowa sesja (wyczyść dane)") }, onClick = { menuOpen = false; confirmNew = true })
                    }
                }
                val pageContent: @Composable () -> Unit = {
                    Box(Modifier.fillMaxSize()) {
                        when (page) {
                            Page.MAIN -> TunerScreen(st, tuning, onOpenRaise = { page = Page.RAISE })
                            Page.HARMONICS -> HarmonicsScreen(
                                st, tuning,
                                savedTo = savedToText,
                                onDone = {
                                    if (active != null) saveActiveNow() else tuning.saveScratch()
                                    notice = "Krzywa nieharmoniczności zapisana: ${st.measuredMidis.size}/88 klawiszy." +
                                        (if (active == null) " Dane są w sesji roboczej – dodaj instrument w Menu, aby trwale przypisać je do klienta." else "")
                                    page = Page.MAIN
                                }
                            )
                            Page.CURVE -> CurveScreen(st, tuning)
                            Page.OCTAVES -> OctavesScreen(st, tuning)
                            Page.RAISE -> RaiseScreen(st, tuning)
                            Page.TONE -> ToneScreen(st, tuning)
                            Page.TEMPER -> TemperScreen(st, tuning)
                            Page.CLIENTS -> ClientsPage(
                                data = data,
                                onSaveSession = { savingSession = true },
                                onOpenInstrument = { client, instrument ->
                                    saveActiveNow()
                                    data.activate(client, instrument)
                                    page = Page.MAIN
                                }
                            )
                        }
                    }
                }
                CompositionLocalProvider(LocalLandscape provides land) {
                    if (land) {
                        Row(Modifier.fillMaxSize()) {
                            NavBar(land = true, page = page, onPage = { page = it }, onFinish = { requestFinish() }, onMenu = { menuOpen = true }, menu = menu)
                            Box(Modifier.weight(1f).fillMaxHeight()) { pageContent() }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            NavBar(land = false, page = page, onPage = { page = it }, onFinish = { requestFinish() }, onMenu = { menuOpen = true }, menu = menu)
                            InstrumentStrip(active) { page = Page.CLIENTS }
                            Box(Modifier.weight(1f).fillMaxWidth()) { pageContent() }
                        }
                    }
                }
            }
        }

        if (scaleDialog) {
            var draft by remember { mutableStateOf(uiScale) }
            fun apply(v: Float) {
                uiScale = (Math.round(v * 20) / 20f).coerceIn(0.8f, 1.5f)
                prefs.edit().putFloat("skala_interfejsu", uiScale).apply()
            }
            AlertDialog(
                onDismissRequest = { scaleDialog = false },
                title = { Text("Rozmiar interfejsu") },
                text = {
                    Column {
                        Text("${(draft * 100).toInt()}% (teksty, przyciski i wykresy w całej aplikacji)")
                        Slider(
                            value = draft,
                            onValueChange = { draft = it },
                            onValueChangeFinished = { apply(draft); draft = uiScale },
                            valueRange = 0.8f..1.5f
                        )
                        TextButton(onClick = { apply(1f); draft = 1f }) { Text("Przywróć 100%") }
                    }
                },
                confirmButton = { TextButton(onClick = { scaleDialog = false }) { Text("OK") } }
            )
        }

        if (finishing) {
            val a = active
            if (a != null) {
                FinishVisitDialog(
                    a4 = st.a4,
                    initialPitchRaise = st.raisePhase != RaisePhase.OFF,
                    onConfirm = { pitchRaise, notes, share, save ->
                        val updated = tuning.snapshot(a.instrument)
                        data.saveInstrument(updated)
                        data.addVisit(updated.id, st.a4, pitchRaise, notes)
                        finishing = false
                        if (share || save) {
                            val visit = Visit(
                                instrumentId = updated.id, dateMillis = System.currentTimeMillis(),
                                finalA4 = st.a4, pitchRaise = pitchRaise, notes = notes.trim()
                            )
                            val card = Triple(a.client, updated, visit)
                            if (save) savePdfToPhone(card)
                            if (share) sharePdf(card)
                        }
                    },
                    onDismiss = { finishing = false }
                )
            }
        }
        if (needInstrument) {
            AlertDialog(
                onDismissRequest = { needInstrument = false },
                title = { Text("Brak instrumentu") },
                text = {
                    Text(
                        "Wizytę zapisuje się dla instrumentu. Dodaj instrument z bieżącej sesji – " +
                            "zmierzone dane zostaną do niego przypisane."
                    )
                },
                confirmButton = { TextButton(onClick = { needInstrument = false; savingSession = true }) { Text("Dodaj instrument") } },
                dismissButton = { TextButton(onClick = { needInstrument = false }) { Text("Anuluj") } }
            )
        }
        if (savingSession) {
            TextFieldsDialog(
                title = "Zapisz sesję jako instrument",
                labels = listOf("Klient (imię i nazwisko / nazwa)", "Marka", "Model", "Numer seryjny"),
                onConfirm = { v ->
                    val name = v[0].trim()
                    val existing = data.clients.value.firstOrNull { it.name.equals(name, ignoreCase = true) }
                    data.createAndActivate(existing, name, v[1], v[2], v[3]) { tuning.snapshot(it) }
                    savingSession = false
                },
                onDismiss = { savingSession = false }
            )
        }
        if (confirmNew) {
            ConfirmDialog(
                text = "Wyczyścić pomiary, korekty i ustawienia bieżącej sesji? Zapisane instrumenty w bazie zostaną nienaruszone.",
                confirmLabel = "Wyczyść",
                onConfirm = {
                    saveActiveNow()
                    data.deactivate()
                    tuning.newSession()
                    confirmNew = false
                },
                onDismiss = { confirmNew = false }
            )
        }
        notice?.let { msg ->
            AlertDialog(
                onDismissRequest = { notice = null },
                text = { Text(msg) },
                confirmButton = { TextButton(onClick = { notice = null }) { Text("OK") } }
            )
        }
    }
    }
}

/**
 * Pasek zakładek: w pionie u góry, w poziomie po lewej stronie (jak w innych tunerach).
 * Wszystkie ikony są zawsze widoczne - bez przewijania.
 */
@Composable
private fun NavBar(
    land: Boolean,
    page: Page,
    onPage: (Page) -> Unit,
    onFinish: () -> Unit,
    onMenu: () -> Unit,
    menu: @Composable () -> Unit
) {
    val go = { target: Page -> onPage(if (page == target) Page.MAIN else target) }
    val tabs = listOf(
        Triple(IconType.TUNER, "Strój", Page.MAIN),
        Triple(IconType.HARMONIC, "Nieharm.", Page.HARMONICS),
        Triple(IconType.CURVE, "Krzywa", Page.CURVE),
        Triple(IconType.OCTAVE, "Oktawy", Page.OCTAVES),
        Triple(IconType.RAISE, "Podnieś", Page.RAISE),
        Triple(IconType.TONE, "Ton", Page.TONE),
        Triple(IconType.TEMPER, "Temper.", Page.TEMPER)
    )
    if (land) {
        Column(Modifier.fillMaxHeight().width(64.dp).background(Panel)) {
            for ((type, label, target) in tabs) {
                NavTab(type, label, page == target, Modifier.weight(1f).fillMaxWidth(), compact = true) {
                    if (target == Page.MAIN) onPage(Page.MAIN) else go(target)
                }
            }
            NavTab(IconType.CHECK, "Zakończ", false, Modifier.weight(1f).fillMaxWidth(), compact = true, onClick = onFinish)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                NavTab(IconType.MORE, "Menu", page == Page.CLIENTS, Modifier.fillMaxSize(), compact = true, onClick = onMenu)
                menu()
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().background(Panel)) {
            for ((type, label, target) in tabs) {
                NavTab(type, label, page == target, Modifier.weight(1f)) {
                    if (target == Page.MAIN) onPage(Page.MAIN) else go(target)
                }
            }
            NavTab(IconType.CHECK, "Zakończ", false, Modifier.weight(1f), onClick = onFinish)
            Box(Modifier.weight(1f)) {
                NavTab(IconType.MORE, "Menu", page == Page.CLIENTS, Modifier.fillMaxWidth(), onClick = onMenu)
                menu()
            }
        }
    }
}

@Composable
private fun InstrumentStrip(active: ActiveInstrument?, onClick: () -> Unit) {
    val text = if (active == null) {
        "Sesja bez instrumentu – dotknij, by dodać klienta i instrument"
    } else {
        val title = listOf(active.instrument.make, active.instrument.model).filter { it.isNotBlank() }.joinToString(" ")
        listOf(active.client.name, title).filter { it.isNotBlank() }.joinToString(" • ")
    }
    Text(
        text,
        color = TextDim, fontSize = 12.sp, maxLines = 1,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp)
    )
}

/** Klienci -> instrumenty klienta. Wybranie instrumentu otwiera go w głównym oknie. */
@Composable
private fun ClientsPage(
    data: DataViewModel,
    onSaveSession: () -> Unit,
    onOpenInstrument: (Client, Instrument) -> Unit
) {
    var client by remember { mutableStateOf<Client?>(null) }
    val current = client
    if (current == null) {
        ClientsScreen(data, onOpen = { client = it }, onSaveSession = onSaveSession)
    } else {
        BackHandler { client = null }
        InstrumentsScreen(
            data = data, client = current,
            onBack = { client = null },
            onOpen = { onOpenInstrument(current, it) }
        )
    }
}

@Composable
private fun ClientsScreen(data: DataViewModel, onOpen: (Client) -> Unit, onSaveSession: () -> Unit) {
    val clients by data.clients.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Client?>(null) }
    var editing by remember { mutableStateOf<Client?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Klienci", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Button(onClick = onSaveSession, modifier = Modifier.fillMaxWidth()) { Text("Zapisz bieżącą sesję jako instrument") }
        Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Dodaj klienta") }

        if (clients.isEmpty()) {
            Text("Brak klientów. Dodaj pierwszego klienta, aby zacząć.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(clients, key = { it.id }) { c ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(c) }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            val sub = listOf(c.phone, c.address).filter { it.isNotBlank() }.joinToString(" • ")
                            if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                        TextButton(onClick = { editing = c }) { Text("Edytuj") }
                        TextButton(onClick = { deleting = c }) { Text("Usuń") }
                    }
                }
            }
        }
    }

    if (adding) {
        TextFieldsDialog(
            title = "Nowy klient",
            labels = listOf("Imię i nazwisko / nazwa", "Telefon", "Adres", "Notatki"),
            onConfirm = { v -> data.addClient(v[0], v[1], v[2], v[3]); adding = false },
            onDismiss = { adding = false }
        )
    }
    editing?.let { c ->
        TextFieldsDialog(
            title = "Edycja klienta",
            labels = listOf("Imię i nazwisko / nazwa", "Telefon", "Adres", "Notatki"),
            initial = listOf(c.name, c.phone, c.address, c.notes),
            onConfirm = { v ->
                data.updateClient(c.copy(name = v[0].trim(), phone = v[1].trim(), address = v[2].trim(), notes = v[3].trim()))
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
    deleting?.let { c ->
        ConfirmDialog(
            text = "Usunąć klienta „${c.name}” razem z jego instrumentami i historią strojeń? Tej operacji nie można cofnąć.",
            onConfirm = { data.deleteClient(c); deleting = null },
            onDismiss = { deleting = null }
        )
    }
}

/* ---------- Instrumenty klienta ---------- */

@Composable
private fun InstrumentsScreen(
    data: DataViewModel, client: Client, onBack: () -> Unit, onOpen: (Instrument) -> Unit
) {
    val instruments by data.instrumentsFor(client.id).collectAsState(initial = emptyList())
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Instrument?>(null) }
    var editing by remember { mutableStateOf<Instrument?>(null) }
    var historyOf by remember { mutableStateOf<Instrument?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("← Klienci") }
        Text(client.name, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (client.notes.isNotBlank()) {
            Text(client.notes, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Dodaj instrument") }

        if (instruments.isEmpty()) {
            Text("Ten klient nie ma jeszcze instrumentów.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(instruments, key = { it.id }) { i ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(i) }) {
                    Column(Modifier.padding(14.dp)) {
                        val title = listOf(i.make, i.model).filter { it.isNotBlank() }.joinToString(" ")
                        Text(title.ifBlank { "Instrument" }, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        val sub = buildList {
                            if (i.serial.isNotBlank()) add("nr ${i.serial}")
                            add("A4 = ${String.format(Locale("pl", "PL"), "%.1f", i.a4)} Hz")
                            add(i.temperament)
                        }.joinToString(" • ")
                        Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        Row {
                            TextButton(onClick = { historyOf = i }) { Text("Historia") }
                            TextButton(onClick = { editing = i }) { Text("Edytuj") }
                            TextButton(onClick = { deleting = i }) { Text("Usuń") }
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        TextFieldsDialog(
            title = "Nowy instrument",
            labels = listOf("Marka", "Model", "Numer seryjny"),
            onConfirm = { v -> data.addInstrument(client.id, v[0], v[1], v[2]); adding = false },
            onDismiss = { adding = false }
        )
    }
    editing?.let { i ->
        TextFieldsDialog(
            title = "Edycja instrumentu",
            labels = listOf("Marka", "Model", "Numer seryjny", "Notatki"),
            initial = listOf(i.make, i.model, i.serial, i.notes),
            onConfirm = { v ->
                data.saveInstrument(i.copy(make = v[0].trim(), model = v[1].trim(), serial = v[2].trim(), notes = v[3].trim()))
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
    historyOf?.let { i -> HistoryDialog(data = data, instrument = i, onDismiss = { historyOf = null }) }
    deleting?.let { i ->
        ConfirmDialog(
            text = "Usunąć instrument razem z zapisaną krzywą i historią strojeń? Tej operacji nie można cofnąć.",
            onConfirm = { data.deleteInstrument(i); deleting = null },
            onDismiss = { deleting = null }
        )
    }
}

/* ---------- Strojenie wybranego instrumentu ---------- */

@Composable
private fun FinishVisitDialog(
    a4: Double, initialPitchRaise: Boolean,
    onConfirm: (Boolean, String, Boolean, Boolean) -> Unit, onDismiss: () -> Unit
) {
    var pitchRaise by remember { mutableStateOf(initialPitchRaise) }
    var savePdf by remember { mutableStateOf(true) }
    var sharePdfCard by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Zakończ wizytę") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Zapisane zostaną: data, A4 = ${String.format(Locale("pl", "PL"), "%.1f", a4)} Hz oraz krzywa strojenia instrumentu.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = pitchRaise, onCheckedChange = { pitchRaise = it })
                    Text("Podniesienie stroju")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = savePdf, onCheckedChange = { savePdf = it })
                    Text("Zapisz kartę strojenia (PDF) w telefonie")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = sharePdfCard, onCheckedChange = { sharePdfCard = it })
                    Text("Udostępnij kartę (e-mail, komunikator…)")
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notatki") })
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(pitchRaise, notes, sharePdfCard, savePdf) }) { Text("Zapisz wizytę") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

/* ---------- Okna dialogowe ---------- */

/** Okno z polami tekstowymi; pierwsze pole jest wymagane. */

@Composable
private fun TextFieldsDialog(
    title: String, labels: List<String>,
    onConfirm: (List<String>) -> Unit, onDismiss: () -> Unit,
    initial: List<String> = emptyList()
) {
    val values = remember { mutableStateListOf<String>().apply { repeat(labels.size) { add(initial.getOrElse(it) { "" }) } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { idx, label ->
                    OutlinedTextField(
                        value = values[idx], onValueChange = { values[idx] = it },
                        label = { Text(label) }, singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = values[0].isNotBlank(), onClick = { onConfirm(values.toList()) }) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

/** Historia strojeń instrumentu: data, A4, podniesienie stroju, notatki. */
@Composable
private fun HistoryDialog(data: DataViewModel, instrument: Instrument, onDismiss: () -> Unit) {
    val visits by data.visitsFor(instrument.id).collectAsState(initial = emptyList())
    var deleting by remember { mutableStateOf<Visit?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Historia strojeń") },
        text = {
            if (visits.isEmpty()) {
                Text("Brak zapisanych wizyt. Wizyta zapisuje się przyciskiem „Zakończ wizytę”.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(visits, key = { it.id }) { v ->
                        Column {
                            Text(
                                formatDate(v.dateMillis) +
                                    "  •  A4 = ${String.format(Locale("pl", "PL"), "%.1f", v.finalA4)} Hz" +
                                    if (v.pitchRaise) "  •  podniesienie stroju" else "",
                                fontWeight = FontWeight.SemiBold
                            )
                            if (v.notes.isNotBlank()) Text(v.notes, fontSize = 13.sp)
                            TextButton(onClick = { deleting = v }) { Text("Usuń wpis") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } }
    )
    deleting?.let { v ->
        ConfirmDialog(
            text = "Usunąć ten wpis z historii?",
            onConfirm = { data.deleteVisit(v); deleting = null },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
internal fun ConfirmDialog(
    text: String, onConfirm: () -> Unit, onDismiss: () -> Unit, confirmLabel: String = "Usuń"
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Potwierdzenie") },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

