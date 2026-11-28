package mx.velomini.ride

import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Un punto leído de una actividad guardada, con distancia y velocidad ya calculadas. */
class RidePoint(
    val time: Long, val lat: Double?, val lon: Double?, val ele: Double?,
    val hr: Int?, val cad: Int?, val power: Int?,
    var distanceM: Double, var speedMps: Double?,
)

/** Actividad guardada (GPX o TCX) lista para el detalle: puntos + estadísticas. */
class RideData(val file: File, val points: List<RidePoint>, val summary: Summary) {
    class Summary(
        val start: Long, val distanceM: Double, val movingS: Double, val elapsedS: Double,
        val avgKmh: Double?, val maxKmh: Double?, val ascentM: Double?,
        val avgHr: Int?, val maxHr: Int?, val avgCad: Int?, val avgPower: Int?, val maxPower: Int?,
        val np: Int?, val workKj: Double?, val indoor: Boolean,
        /** Nombre de [mx.velomini.data.RideProfile] (Ruta, Montaña…), si se conoce. */
        val profile: String? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("start", start); put("distanceM", distanceM); put("movingS", movingS); put("elapsedS", elapsedS)
            avgKmh?.let { put("avgKmh", it) }; maxKmh?.let { put("maxKmh", it) }; ascentM?.let { put("ascentM", it) }
            avgHr?.let { put("avgHr", it) }; maxHr?.let { put("maxHr", it) }; avgCad?.let { put("avgCad", it) }
            avgPower?.let { put("avgPower", it) }; maxPower?.let { put("maxPower", it) }; np?.let { put("np", it) }
            workKj?.let { put("workKj", it) }; put("indoor", indoor)
            profile?.let { put("profile", it) }
        }

        companion object {
            private fun JSONObject.d(k: String) = if (has(k)) getDouble(k) else null
            private fun JSONObject.i(k: String) = if (has(k)) getInt(k) else null

            fun fromJson(o: JSONObject) = Summary(
                o.getLong("start"), o.getDouble("distanceM"), o.getDouble("movingS"), o.getDouble("elapsedS"),
                o.d("avgKmh"), o.d("maxKmh"), o.d("ascentM"), o.i("avgHr"), o.i("maxHr"), o.i("avgCad"),
                o.i("avgPower"), o.i("maxPower"), o.i("np"), o.d("workKj"), o.optBoolean("indoor"),
                if (o.has("profile")) o.getString("profile") else null,
            )

            /** Resumen exacto de la actividad recién terminada (lo que mostró el ciclocomputador). */
            fun fromMetrics(m: RideMetrics, start: Long, indoor: Boolean, profile: String?) = Summary(
                start, m.distanceM, m.movingTimeS, m.elapsedTimeS, m.avgSpeedKmh, m.maxSpeedKmh,
                if (indoor) null else m.ascentM, m.avgHr, m.maxHr, m.avgCadence, m.avgPower, m.maxPower,
                m.normalizedPower, m.workKj.takeIf { it > 0 }, indoor, profile,
            )

        }
    }

    companion object {
        /** Archivo con el resumen exacto, junto a la actividad. */
        fun summaryFile(f: File) = File(f.parentFile, f.nameWithoutExtension + ".json")

        fun saveSummary(f: File, s: Summary) = summaryFile(f).writeText(s.toJson().toString())

        /** Resumen rápido para la lista (sin leer todo el archivo si hay .json). */
        fun quickSummary(f: File): Summary? = runCatching {
            Summary.fromJson(JSONObject(summaryFile(f).readText()))
        }.getOrNull()

        fun load(f: File): RideData {
            val pts = if (f.extension == "tcx") parseTcx(f) else parseGpx(f)
            derive(pts)
            val s = quickSummary(f) ?: compute(pts, f.extension == "tcx")
            return RideData(f, pts, s)
        }

        private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        private fun time(s: String) = runCatching { iso.parse(s.take(19))!!.time }.getOrDefault(0L)

        private fun parser(f: File): XmlPullParser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setInput(f.inputStream().buffered(), null)
        }

        /** Nombre sin prefijo de namespace ("gpxtpx:hr" → "hr"). */
        private fun XmlPullParser.local() = name.substringAfter(':')

        private fun parseGpx(f: File): MutableList<RidePoint> {
            val out = ArrayList<RidePoint>()
            val p = parser(f)
            var lat: Double? = null; var lon: Double? = null; var ele: Double? = null; var t = 0L
            var hr: Int? = null; var cad: Int? = null; var pw: Int? = null
            var tag = ""
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> {
                        tag = p.local()
                        if (tag == "trkpt") {
                            lat = p.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            lon = p.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            ele = null; t = 0; hr = null; cad = null; pw = null
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val v = p.text.trim()
                        if (v.isNotEmpty()) when (tag) {
                            "ele" -> ele = v.toDoubleOrNull()
                            "time" -> t = time(v)
                            "hr" -> hr = v.toIntOrNull()
                            "cad" -> cad = v.toIntOrNull()
                            "power" -> pw = v.toIntOrNull()
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (p.local() == "trkpt") out += RidePoint(t, lat, lon, ele, hr, cad, pw, 0.0, null)
                        tag = ""
                    }
                }
            }
            return out
        }

        private fun parseTcx(f: File): MutableList<RidePoint> {
            val out = ArrayList<RidePoint>()
            val p = parser(f)
            var inPoint = false
            var lat: Double? = null; var lon: Double? = null; var ele: Double? = null; var t = 0L
            var hr: Int? = null; var cad: Int? = null; var pw: Int? = null; var dist = 0.0; var spd: Double? = null
            val stack = ArrayList<String>()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> {
                        stack += p.local()
                        if (p.local() == "Trackpoint") {
                            inPoint = true
                            lat = null; lon = null; ele = null; t = 0; hr = null; cad = null; pw = null; spd = null
                        }
                    }
                    XmlPullParser.TEXT -> if (inPoint) {
                        val v = p.text.trim()
                        if (v.isNotEmpty()) when (stack.lastOrNull()) {
                            "Time" -> t = time(v)
                            "LatitudeDegrees" -> lat = v.toDoubleOrNull()
                            "LongitudeDegrees" -> lon = v.toDoubleOrNull()
                            "AltitudeMeters" -> ele = v.toDoubleOrNull()
                            "DistanceMeters" -> dist = v.toDoubleOrNull() ?: dist
                            "Value" -> if (stack.getOrNull(stack.size - 2) == "HeartRateBpm") hr = v.toIntOrNull()
                            "Cadence" -> cad = v.toIntOrNull()
                            "Speed" -> spd = v.toDoubleOrNull()
                            "Watts" -> pw = v.toIntOrNull()
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (p.local() == "Trackpoint") {
                            out += RidePoint(t, lat, lon, ele, hr, cad, pw, dist, spd)
                            inPoint = false
                        }
                        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                    }
                }
            }
            return out
        }

        /** GPX no trae distancia ni velocidad: se calculan con las posiciones (suavizadas). */
        private fun derive(pts: List<RidePoint>) {
            if (pts.isEmpty() || pts.any { it.speedMps != null }) return
            for (i in 1 until pts.size) {
                val a = pts[i - 1]; val b = pts[i]
                val d = if (a.lat != null && a.lon != null && b.lat != null && b.lon != null) dist(a.lat, a.lon, b.lat, b.lon) else 0.0
                b.distanceM = a.distanceM + d
            }
            // Velocidad en ventana de ±3 puntos para quitar el ruido del GPS
            for (i in pts.indices) {
                val a = pts[max(0, i - 3)]; val b = pts[minOf(pts.size - 1, i + 3)]
                val dt = (b.time - a.time) / 1000.0
                pts[i].speedMps = if (dt > 0) (b.distanceM - a.distanceM) / dt else null
            }
        }

        private fun compute(pts: List<RidePoint>, indoor: Boolean): Summary {
            val start = pts.firstOrNull()?.time ?: 0L
            val end = pts.lastOrNull()?.time ?: start
            var moving = 0.0
            var maxV = 0.0
            var ascent = 0.0
            var ref: Double? = null
            for (i in 1 until pts.size) {
                val dt = (pts[i].time - pts[i - 1].time) / 1000.0
                val v = pts[i].speedMps ?: 0.0
                if (dt in 0.0..10.0 && v > 0.8) moving += dt
                maxV = max(maxV, v)
                pts[i].ele?.let { e ->
                    val r = ref
                    when { r == null -> ref = e; e > r + 2 -> { ascent += e - r; ref = e }; e < r - 2 -> ref = e }
                }
            }
            val dist = pts.lastOrNull()?.distanceM ?: 0.0
            val hrs = pts.mapNotNull { it.hr }
            val cads = pts.mapNotNull { it.cad }.filter { it > 0 }
            val pws = pts.mapNotNull { it.power }
            val np = if (pws.size >= 30) pws.windowed(30, 1) { w -> w.average().pow(4) }.average().pow(0.25).toInt() else null
            return Summary(
                start, dist, moving, (end - start) / 1000.0,
                if (moving > 0) dist / moving * 3.6 else null, if (maxV > 0) maxV * 3.6 else null,
                if (indoor || pts.none { it.ele != null }) null else ascent,
                hrs.takeIf { it.isNotEmpty() }?.average()?.toInt(), hrs.maxOrNull(),
                cads.takeIf { it.isNotEmpty() }?.average()?.toInt(),
                pws.takeIf { it.isNotEmpty() }?.average()?.toInt(), pws.maxOrNull(), np,
                pws.takeIf { it.isNotEmpty() }?.sum()?.div(1000.0), indoor,
            )
        }

        private fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val x = Math.toRadians(lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2))
            val y = Math.toRadians(lat2 - lat1)
            return sqrt(x * x + y * y) * 6_371_000.0
        }
    }
}
