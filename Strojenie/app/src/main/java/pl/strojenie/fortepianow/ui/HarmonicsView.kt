package pl.strojenie.fortepianow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import kotlin.math.log10
import kotlin.math.ln
import kotlin.math.max
import pl.strojenie.fortepianow.engine.Partial

private const val HARM_COUNT = 10
private const val HARM_RANGE_DB = 45.0

/**
 * Harmoniczne (do 10) jako pionowe słupki stojące nad klawiszami, na których leżą ich częstotliwości
 * (z uwzględnieniem nieharmoniczności). Wysokość słupka to poziom względem najsilniejszej harmonicznej
 * w skali dB. Położenie poziome pochodzi z klawiatury [geom], więc słupki zawsze pasują do klawiszy.
 */
@Composable
fun HarmonicsView(
    partials: List<Partial>,
    stale: Boolean,
    geom: KeyGeom,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    Canvas(modifier.clipToBounds()) {
        drawRect(pal.panel)
        val h = size.height
        val w = geom.whiteW
        val scroll = geom.left * w
        // Poziome linie pomocnicze co 15 dB.
        for (i in 1..2) {
            val y = (h * i / 3f).toInt() + 0.5f
            drawLine(pal.line.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f)
        }
        val list = partials.filter { it.n in 1..HARM_COUNT }
        if (list.isEmpty()) return@Canvas
        val maxA = list.maxOf { it.amplitude }
        if (maxA <= 0.0) return@Canvas
        val barW = max(3.dp.toPx(), w * 0.35f).coerceAtMost(8.dp.toPx())
        val color = Color(0xFFE2B93B).copy(alpha = if (stale) 0.5f else 1f)
        val top = 4.dp.toPx()
        for (p in list) {
            val midiF = 69.0 + 12.0 * ln(p.freq / 440.0) / ln(2.0)
            val kx = KeyLayout.xOf(midiF) ?: continue
            val db = 20.0 * log10(p.amplitude / maxA)
            val frac = (1.0 + db / HARM_RANGE_DB).coerceIn(0.04, 1.0).toFloat()
            val x = (kx * w - scroll).toInt() + 0.5f
            if (x < -barW || x > size.width + barW) continue
            drawLine(color, Offset(x, h), Offset(x, h - (h - top) * frac), barW, StrokeCap.Round)
        }
    }
}
