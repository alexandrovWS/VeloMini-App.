package mx.velomini.data

import android.graphics.Color
import mx.velomini.ride.RideMetrics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Todos los campos de datos que se pueden poner en una pantalla. */
enum class Metric(val label: String, val unit: String) {
    SPEED("Velocidad", "km/h"),
    AVG_SPEED("Vel. media", "km/h"),
    MAX_SPEED("Vel. máx", "km/h"),
    DISTANCE("Distancia", "km"),
    MOVING_TIME("Tiempo", ""),
    ELAPSED_TIME("Tiempo total", ""),
    CLOCK("Hora", ""),
    HR("Frec. cardiaca", "ppm"),
    AVG_HR("FC media", "ppm"),
    MAX_HR("FC máx", "ppm"),
    HR_ZONE("Zona FC", ""),
    HR_PCT("% FC máx", "%"),
    CADENCE("Cadencia", "rpm"),
    AVG_CADENCE("Cad. media", "rpm"),
    POWER("Potencia", "W"),
    POWER_3S("Potencia 3s", "W"),
    AVG_POWER("Pot. media", "W"),
    MAX_POWER("Pot. máx", "W"),
    NP("Pot. normalizada", "W"),
    POWER_ZONE("Zona potencia", ""),
    WKG("W/kg 3s", "W/kg"),
    INTENSITY("Factor intensidad", "IF"),
    WORK("Trabajo", "kJ"),
    CALORIES("Calorías", "kcal"),
    ALTITUDE("Altitud", "m"),
    ASCENT("Ascenso", "m"),
    GRADE("Pendiente", "%"),
    LAP_NUMBER("Vuelta", "#"),
    LAP_TIME("T. vuelta", ""),
    LAP_DISTANCE("Dist. vuelta", "km"),
    LAP_AVG_SPEED("Vel. vuelta", "km/h"),
    LAP_AVG_POWER("Pot. vuelta", "W"),
    ROUTE_REMAINING("A destino", "km"),
    OFF_ROUTE("Fuera de ruta", "m"),
    GPS_ACCURACY("Precisión GPS", "m"),
    SATELLITES("Satélites", ""),
    HEADING("Rumbo", ""),
    BATTERY("Batería", "%"),
    SONG("Canción", "");
}

object MetricFormat {
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)

    private val HR_COLORS = intArrayOf(
        Color.parseColor("#9E9E9E"), Color.parseColor("#2196F3"), Color.parseColor("#4CAF50"),
        Color.parseColor("#FFC107"), Color.parseColor("#F44336")
    )
    private val POWER_COLORS = intArrayOf(
        Color.parseColor("#9E9E9E"), Color.parseColor("#2196F3"), Color.parseColor("#4CAF50"),
        Color.parseColor("#FFC107"), Color.parseColor("#FF9800"), Color.parseColor("#F44336"),
        Color.parseColor("#AB47BC")
    )

    /** Con 7 zonas (Z1-Z4, Z5a-Z5c) se usan los 7 colores; con 5, los clásicos. */
    fun hrZoneColor(zone: Int) = if (hrZoneCount() == 7) powerZoneColor(zone)
        else HR_COLORS[(zone - 1).coerceIn(0, HR_COLORS.size - 1)]
    fun powerZoneColor(zone: Int) = POWER_COLORS[(zone - 1).coerceIn(0, POWER_COLORS.size - 1)]

    /**
     * Límites superiores de las zonas del ciclista en ppm (Ajustes), p. ej. 4 valores = 5 zonas,
     * 6 valores = 7 zonas al estilo TrainingPeaks (Z1, Z2, Z3, Z4, Z5a, Z5b, Z5c). null = por % de FC máx.
     */
    fun hrLimits(): List<Int>? = AppPrefs.hrZoneLimits

    fun hrZoneCount() = hrLimits()?.let { it.size + 1 } ?: 5

    fun hrZoneLabel(zone: Int) = if (hrZoneCount() == 7 && zone >= 5) "Z5" + "abc"[(zone - 5).coerceIn(0, 2)] else "Z$zone"

    /** Zona de FC: con las zonas del ciclista si las configuró; si no, por % de FC máxima. */
    fun hrZone(bpm: Int): Int {
        hrLimits()?.let { l -> return (l.indexOfFirst { bpm <= it }.takeIf { it >= 0 } ?: l.size) + 1 }
        val pct = bpm * 100.0 / AppPrefs.maxHr
        return when {
            pct < 60 -> 1
            pct < 70 -> 2
            pct < 80 -> 3
            pct < 90 -> 4
            else -> 5
        }
    }

    /** Zonas de potencia de Coggan 1..7 por % de FTP. */
    fun powerZone(watts: Int): Int {
        val pct = watts * 100.0 / AppPrefs.ftp
        return when {
            pct < 56 -> 1
            pct < 76 -> 2
            pct < 91 -> 3
            pct < 106 -> 4
            pct < 121 -> 5
            pct < 151 -> 6
            else -> 7
        }
    }

    fun value(metric: Metric, m: RideMetrics): String = when (metric) {
        Metric.SPEED -> m.speedKmh.f1()
        Metric.AVG_SPEED -> m.avgSpeedKmh.f1()
        Metric.MAX_SPEED -> m.maxSpeedKmh.f1()
        Metric.DISTANCE -> km(m.distanceM)
        Metric.MOVING_TIME -> time(m.movingTimeS)
        Metric.ELAPSED_TIME -> time(m.elapsedTimeS)
        Metric.CLOCK -> clockFmt.format(Date())
        Metric.HR -> m.hr.i()
        Metric.AVG_HR -> m.avgHr.i()
        Metric.MAX_HR -> m.maxHr.i()
        Metric.HR_ZONE -> m.hr?.let { hrZoneLabel(hrZone(it)) } ?: DASH

        Metric.HR_PCT -> m.hr?.let { (it * 100 / AppPrefs.maxHr).toString() } ?: DASH
        Metric.CADENCE -> m.cadence.i()
        Metric.AVG_CADENCE -> m.avgCadence.i()
        Metric.POWER -> m.power.i()
        Metric.POWER_3S -> m.power3s.i()
        Metric.AVG_POWER -> m.avgPower.i()
        Metric.MAX_POWER -> m.maxPower.i()
        Metric.NP -> m.normalizedPower.i()
        Metric.POWER_ZONE -> m.power3s?.let { "Z${powerZone(it)}" } ?: DASH
        Metric.WKG -> m.power3s?.let { String.format(Locale.US, "%.1f", it.toDouble() / AppPrefs.weightKg) } ?: DASH
        Metric.INTENSITY -> m.normalizedPower?.let { String.format(Locale.US, "%.2f", it.toDouble() / AppPrefs.ftp) } ?: DASH
        Metric.WORK -> String.format(Locale.US, "%.0f", m.workKj)
        // Eficiencia humana ~24 %: 1 kJ mecánico ≈ 1 kcal metabólica
        Metric.CALORIES -> String.format(Locale.US, "%.0f", m.workKj)
        Metric.ALTITUDE -> m.altitudeM?.let { String.format(Locale.US, "%.0f", it) } ?: DASH
        Metric.ASCENT -> String.format(Locale.US, "%.0f", m.ascentM)
        Metric.GRADE -> m.gradePct.f1()
        Metric.LAP_NUMBER -> m.lapNumber.toString()
        Metric.LAP_TIME -> time(m.lapTimeS)
        Metric.LAP_DISTANCE -> km(m.lapDistanceM)
        Metric.LAP_AVG_SPEED -> m.lapAvgSpeedKmh.f1()
        Metric.LAP_AVG_POWER -> m.lapAvgPower.i()
        Metric.ROUTE_REMAINING -> m.routeRemainingM?.let { String.format(Locale.US, "%.1f", it / 1000) } ?: DASH
        Metric.OFF_ROUTE -> m.offRouteM?.let { String.format(Locale.US, "%.0f", it) } ?: DASH
        Metric.GPS_ACCURACY -> m.gpsAccuracyM?.let { String.format(Locale.US, "%.0f", it) } ?: DASH
        Metric.SATELLITES -> m.satellites.toString()
        Metric.HEADING -> m.headingDeg?.let { compass(it) } ?: DASH
        Metric.BATTERY -> m.batteryPct.i()
        Metric.SONG -> mx.velomini.music.BtRemote.track.value?.title ?: DASH

    }

    /** Color de zona para pintar el campo (estilo Karoo/Garmin) o null. */
    fun color(metric: Metric, m: RideMetrics): Int? = when (metric) {
        Metric.HR, Metric.HR_ZONE, Metric.HR_PCT -> m.hr?.let { HR_COLORS[hrZone(it) - 1] }
        Metric.POWER, Metric.POWER_3S, Metric.POWER_ZONE, Metric.WKG -> m.power3s?.let { POWER_COLORS[powerZone(it) - 1] }
        Metric.OFF_ROUTE -> m.offRouteM?.let { if (it > 50) Color.parseColor("#F44336") else null }
        else -> null
    }

    fun time(seconds: Double): String {
        val s = seconds.toLong()
        val h = s / 3600
        val min = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, min, sec)
        else String.format(Locale.US, "%d:%02d", min, sec)
    }

    private fun km(meters: Double): String {
        val k = meters / 1000
        return String.format(Locale.US, if (k < 100) "%.2f" else "%.1f", k)
    }

    private fun compass(deg: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        return dirs[(((deg % 360) + 360) % 360 / 45f + 0.5f).toInt() % 8]
    }

    private const val DASH = "--"
    private fun Double?.f1() = this?.let { String.format(Locale.US, "%.1f", it) } ?: DASH
    private fun Int?.i() = this?.toString() ?: DASH
}
