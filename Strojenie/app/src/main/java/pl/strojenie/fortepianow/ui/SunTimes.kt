package pl.strojenie.fortepianow.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/** Wschód i zachód słońca (algorytm NOAA) do automatycznego przełączania dzień/noc. */
object SunTimes {
    /** Położenie: ostatnia znana lokalizacja telefonu (jeśli jest zgoda), inaczej przybliżenie ze strefy czasowej. */
    fun location(ctx: Context): Pair<Double, Double> {
        val prefs = ctx.getSharedPreferences("ustawienia", Context.MODE_PRIVATE)
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            runCatching {
                val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val best = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                    .maxByOrNull { it.time }
                if (best != null) {
                    prefs.edit().putFloat("szer", best.latitude.toFloat()).putFloat("dl", best.longitude.toFloat()).apply()
                }
            }
        }
        if (prefs.contains("szer") && prefs.contains("dl")) {
            return prefs.getFloat("szer", 52f).toDouble() to prefs.getFloat("dl", 21f).toDouble()
        }
        // Bez lokalizacji: szerokość środkowej Europy, długość z różnicy względem UTC strefy czasowej.
        return 52.0 to TimeZone.getDefault().rawOffset / 3_600_000.0 * 15.0
    }

    /** Czy o [nowMillis] jest noc (słońce pod horyzontem) w punkcie [lat], [lon]. */
    fun isNight(nowMillis: Long, lat: Double, lon: Double): Boolean {
        val dayMs = 86_400_000L
        val baseDay = floor(nowMillis.toDouble() / dayMs).toLong()
        for (d in -1L..1L) {
            val (rise, set) = riseSet(baseDay + d, lat, lon) ?: return polarNight(baseDay, lat)
            val start = (baseDay + d) * dayMs + (rise * 60_000.0).toLong()
            var end = (baseDay + d) * dayMs + (set * 60_000.0).toLong()
            if (end <= start) end += dayMs
            if (nowMillis in start until end) return false
        }
        return true
    }

    private fun polarNight(dayIndex: Long, lat: Double): Boolean {
        // Dzień polarny latem półkuli, noc polarna zimą.
        val doy = java.time.LocalDate.ofEpochDay(dayIndex).dayOfYear
        val summerNorth = doy in 80..265
        return if (lat >= 0) !summerNorth else summerNorth
    }

    /** Minuty od północy UTC danego dnia (liczonego jako numer doby od 1970): wschód i zachód; null, gdy dzień/noc polarny. */
    private fun riseSet(dayIndex: Long, lat: Double, lon: Double): Pair<Double, Double>? {
        val doy = java.time.LocalDate.ofEpochDay(dayIndex).dayOfYear.toDouble()
        val g = 2.0 * PI / 365.0 * (doy - 1.0 + (12 - 12) / 24.0)
        val eq = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
            0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val latR = lat * PI / 180.0
        val c = cos(90.833 * PI / 180.0) / (cos(latR) * cos(decl)) - tan(latR) * tan(decl)
        if (c > 1.0 || c < -1.0) return null
        val ha = acos(c) * 180.0 / PI
        val rise = 720.0 - 4.0 * (lon + ha) - eq
        val set = 720.0 - 4.0 * (lon - ha) - eq
        return rise to set
    }
}
