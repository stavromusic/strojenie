package pl.strojenie.fortepianow.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PL = Locale("pl", "PL")

/**
 * Instrumenty zapisane w telefonie: nazwa + "Zapisz" zapisuje bieżące pomiary B, zastosowaną krzywą
 * i ustawienia; dotknięcie "Wczytaj" przywraca je. Instrument o tej samej nazwie jest nadpisywany.
 */
@Composable
fun InstrumentsScreen(st: TunerState, vm: TunerViewModel, onBack: () -> Unit) {
    val pal = LocalPalette.current
    BackHandler(onBack = onBack)

    var items by remember { mutableStateOf(vm.listInstruments()) }
    var name by remember { mutableStateOf(st.instrumentName) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf<Instrument?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val inst = pendingExport
        if (uri != null && inst != null) vm.exportInstrument(inst, uri)
        pendingExport = null
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && vm.importInstrument(uri)) items = vm.listInstruments()
    }
    val fmt = remember { SimpleDateFormat("d.MM.yyyy HH:mm", PL) }

    Column(Modifier.fillMaxSize().background(pal.bg)) {
        Box(
            Modifier.fillMaxWidth().background(pal.bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(IconType.BACK, active = false, onClick = onBack)
                Text("Instrumenty", color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp).weight(1f))
                IconButton(IconType.IMPORT, active = false) { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
            }
        }

        // Nazwa i zapis bieżącego instrumentu.
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.weight(1f).height(48.dp).border(1.5.dp, pal.line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    textStyle = TextStyle(color = pal.text, fontSize = 18.sp),
                    cursorBrush = SolidColor(pal.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                Modifier.height(48.dp).background(if (name.isBlank()) pal.pill else pal.accent, RoundedCornerShape(24.dp))
                    .then(if (name.isBlank()) Modifier else Modifier.clickable {
                        if (vm.saveInstrument(name)) items = vm.listInstruments()
                    })
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Zapisz", color = if (name.isBlank()) pal.dim else pal.bar, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
        }

        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { inst ->
                val current = inst.name.equals(st.instrumentName, ignoreCase = true)
                Row(
                    Modifier.fillMaxWidth().background(pal.pill, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(inst.name, color = if (current) pal.accent else pal.text, fontSize = 19.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            String.format(PL, "A4 %.2f Hz · %d B · %s", inst.a4, inst.measuredB.size, fmt.format(Date(inst.savedAt))) +
                                if (inst.appliedB.isNotEmpty()) " · krzywa" else "",
                            color = pal.dim, fontSize = 14.sp, maxLines = 1
                        )
                    }
                    if (pendingDelete == inst.id) {
                        Box(
                            Modifier.height(40.dp).background(pal.red, RoundedCornerShape(20.dp))
                                .clickable { vm.deleteInstrument(inst.id); pendingDelete = null; items = vm.listInstruments() }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("Usuń", color = pal.bar, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
                    } else {
                        Box(
                            Modifier.height(40.dp).background(pal.accent, RoundedCornerShape(20.dp))
                                .clickable { vm.loadInstrument(inst); name = inst.name; onBack() }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("Wczytaj", color = pal.bar, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
                        IconButton(IconType.EXPORT, active = false) {
                            pendingExport = inst
                            exportLauncher.launch(inst.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_") + ".json")
                        }
                        IconButton(IconType.TRASH, active = false) { pendingDelete = inst.id }
                    }
                }
            }
        }
    }
}
