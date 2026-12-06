package pl.strojenie.fortepianow.export

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import pl.strojenie.fortepianow.data.Client
import pl.strojenie.fortepianow.data.Instrument
import pl.strojenie.fortepianow.data.Visit
import pl.strojenie.fortepianow.data.buildCurve
import pl.strojenie.fortepianow.engine.MapCodec
import pl.strojenie.fortepianow.engine.OctaveRuleSettings
import pl.strojenie.fortepianow.engine.Pitch
import pl.strojenie.fortepianow.engine.StretchCurve
import pl.strojenie.fortepianow.engine.Temperament
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Karta strojenia w PDF: dane klienta i instrumentu, parametry wizyty oraz tabela krzywej
 * strojenia dla wszystkich 88 klawiszy. Używa wbudowanego PdfDocument (bez dodatkowych bibliotek).
 *
 * export() wykonuje zapis pliku - wołaj go z wątku roboczego (Dispatchers.IO).
 */
object PdfExporter {

    private const val PAGE_W = 595          // A4 w punktach
    private const val PAGE_H = 842
    private const val MARGIN = 40f
    private const val ROW = 14f
    private const val BOTTOM = PAGE_H - 50f // miejsce na stopkę

    private val pl = Locale("pl", "PL")
    private fun f(v: Double, digits: Int, plus: Boolean = false): String {
        val s = String.format(pl, "%.${digits}f", v)
        return if (plus && v > 0) "+$s" else s
    }

    fun export(context: Context, client: Client, instrument: Instrument, visit: Visit): File {
        val curve = instrument.buildCurve(Temperament.ALL)
        val measured = MapCodec.decode(instrument.measuredB)
        val overrides = MapCodec.decode(instrument.overrides)

        val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20f; typeface = Typeface.DEFAULT_BOLD }
        val bodyP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f }
        val boldP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; typeface = Typeface.DEFAULT_BOLD }
        val smallP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f }
        val smallBoldP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; typeface = Typeface.DEFAULT_BOLD }
        val grayP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.GRAY }
        val linePaint = Paint().apply { strokeWidth = 0.5f; color = Color.GRAY }

        val doc = PdfDocument()
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = 0f

        val colX = floatArrayOf(MARGIN, MARGIN + 45, MARGIN + 95, MARGIN + 195, MARGIN + 315, MARGIN + 415)

        fun drawFooter() {
            canvas?.drawText("Strona $pageNo", PAGE_W - MARGIN - 40, PAGE_H - 28f, grayP)
            canvas?.drawText("Strojenie fortepianów", MARGIN, PAGE_H - 28f, grayP)
        }

        fun drawTableHeader() {
            val c = canvas ?: return
            val heads = listOf("Klawisz", "Nuta", "Cel [Hz]", "Rozciągnięcie [ct]", "Korekta [ct]", "B (zmierzone)")
            heads.forEachIndexed { i, h -> c.drawText(h, colX[i], y, smallBoldP) }
            y += 4f
            c.drawLine(MARGIN, y, PAGE_W - MARGIN, y, linePaint)
            y += ROW - 2f
        }

        fun newPage(withTableHeader: Boolean) {
            page?.let { drawFooter(); doc.finishPage(it) }
            pageNo++
            val p = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
            page = p; canvas = p.canvas
            y = MARGIN + 10f
            if (withTableHeader) drawTableHeader()
        }

        /** Zawija tekst do szerokości strony. */
        fun wrap(text: String, paint: Paint): List<String> {
            val maxW = PAGE_W - 2 * MARGIN
            val out = ArrayList<String>()
            for (para in text.split('\n')) {
                var rest = para
                if (rest.isEmpty()) { out += ""; continue }
                while (rest.isNotEmpty()) {
                    val n = paint.breakText(rest, true, maxW, null).coerceAtLeast(1)
                    if (n >= rest.length) { out += rest; break }
                    val cut = rest.lastIndexOf(' ', n - 1).let { if (it <= 0) n else it }
                    out += rest.substring(0, cut).trimEnd()
                    rest = rest.substring(cut).trimStart()
                }
            }
            return out
        }

        fun line(text: String, paint: Paint = bodyP, advance: Float = 16f) {
            canvas?.drawText(text, MARGIN, y, paint)
            y += advance
        }

        /* ---------- Strona 1: nagłówek ---------- */
        newPage(withTableHeader = false)
        canvas?.drawText("Karta strojenia", MARGIN, y + 10f, titleP)
        y += 36f

        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", pl).format(Date(visit.dateMillis))
        line("Klient: ${client.name}", boldP)
        listOf(client.phone, client.address).filter { it.isNotBlank() }.joinToString(" • ")
            .takeIf { it.isNotBlank() }?.let { line(it) }
        y += 4f
        val instrName = listOf(instrument.make, instrument.model).filter { it.isNotBlank() }.joinToString(" ")
        line("Instrument: ${instrName.ifBlank { instrument.kind }}" +
            if (instrument.serial.isNotBlank()) ", nr seryjny ${instrument.serial}" else "", boldP)
        y += 4f
        line("Data wizyty: $date")
        line("Wysokość odniesienia A4: ${f(visit.finalA4, 1)} Hz")
        line("Temperacja: ${instrument.temperament}")
        line("Zgrywanie oktaw (bas / niski środek / środek / góra): ${OctaveRuleSettings.parse(instrument.octaveRules).describe()}")
        line("Podniesienie stroju: ${if (visit.pitchRaise) "tak" else "nie"}")
        line("Zmierzone klawisze (nieharmoniczność B): ${measured.size} z 88")
        if (visit.notes.isNotBlank()) {
            y += 4f
            line("Notatki:", boldP)
            wrap(visit.notes, bodyP).forEach { line(it, bodyP, 14f) }
        }
        y += 10f
        canvas?.drawText("Krzywa strojenia (cel dla struny podstawowej, A4 = ${f(visit.finalA4, 1)} Hz)", MARGIN, y, boldP)
        y += 16f
        drawTableHeader()

        /* ---------- Tabela krzywej ---------- */
        for (midi in StretchCurve.FIRST..StretchCurve.LAST) {
            if (y > BOTTOM) newPage(withTableHeader = true)
            val c = canvas ?: break
            val key = midi - 20
            c.drawText(key.toString(), colX[0], y, smallP)
            c.drawText(Pitch.noteName(midi), colX[1], y, smallP)
            c.drawText(f(curve.targetHz(midi), 3), colX[2], y, smallP)
            c.drawText(f(curve.stretchCents(midi), 1, plus = true), colX[3], y, smallP)
            c.drawText(overrides[midi]?.let { f(it, 1, plus = true) } ?: "—", colX[4], y, smallP)
            c.drawText(measured[midi]?.let { String.format(pl, "%.2e", it) } ?: "—", colX[5], y, smallP)
            y += ROW
        }

        page?.let { drawFooter(); doc.finishPage(it) }

        val dir = File(context.cacheDir, "pdf").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(visit.dateMillis))
        val safeName = client.name.replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').ifBlank { "klient" }
        val file = File(dir, "karta_strojenia_${safeName}_$stamp.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    /** Otwiera systemowe okno udostępniania (e-mail, komunikator, zapis na dysk...). */
    /**
     * Zapisuje kartę w folderze "Pobrane" telefonu (Android 10+), bez udziału chmury i bez okna wyboru.
     * Zwraca false, gdy zapis się nie udał albo system jest starszy (wtedy użyj okna wyboru pliku).
     */
    fun saveToDownloads(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: return false
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Android 9 i starsze: zapis do publicznego folderu "Pobrane" (wymaga uprawnienia do zapisu). */
    @Suppress("DEPRECATION")
    fun saveToDownloadsLegacy(file: File): Boolean = try {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        file.copyTo(File(dir, file.name), overwrite = true)
        true
    } catch (e: Exception) {
        false
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Karta strojenia")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Udostępnij kartę strojenia").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
