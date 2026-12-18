package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import pl.strojenie.fortepianow.engine.MicLevel

/** Skala wskaźnika: od -80 dBFS (dół) do -10 dBFS (góra). */
private const val DB_MIN = -80f
private const val DB_MAX = -10f

private fun pos(db: Float) = ((db - DB_MIN) / (DB_MAX - DB_MIN)).coerceIn(0f, 1f)

/**
 * Wąski pionowy wskaźnik poziomu mikrofonu przy prawej krawędzi widma (bez napisów):
 * słupek = bieżący sygnał, kreska szara = szum mikrofonu, kreska czerwona = próg, od którego
 * uderzenie jest uznawane za dźwięk. Słupek sięgający powyżej czerwonej kreski oznacza, że nuta jest słyszana.
 */
@Composable
fun LevelMeter(levelFlow: StateFlow<MicLevel>, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    // Stan czytany dopiero przy rysowaniu: odświeżanie ~20 razy na sekundę przerysowuje tylko ten pasek,
    // a nie cały ekran (wcześniej przebudowywało się wszystko i aplikacja się zacinała).
    val state = levelFlow.collectAsState()
    Canvas(modifier) {
        val level = state.value
        val w = size.width
        val h = size.height
        val r = CornerRadius(w / 2f, w / 2f)
        drawRoundRect(pal.line.copy(alpha = 0.35f), Offset.Zero, Size(w, h), r)
        val sig = pos(level.signalDb)
        if (sig > 0f) {
            val over = level.signalDb >= level.gateDb
            val c: Color = if (over) pal.accent else pal.dim
            drawRoundRect(c.copy(alpha = 0.9f), Offset(0f, h * (1f - sig)), Size(w, h * sig), r)
        }
        val yf = h * (1f - pos(level.floorDb))
        drawLine(pal.text.copy(alpha = 0.55f), Offset(-2f, yf), Offset(w + 2f, yf), strokeWidth = 2f)
        val yg = h * (1f - pos(level.gateDb))
        drawLine(pal.red, Offset(-3f, yg), Offset(w + 3f, yg), strokeWidth = 3f)
    }
}
