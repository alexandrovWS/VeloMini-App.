package mx.velomini.ride

import android.content.Context
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object Gpx {
    fun ridesDir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "rides").apply { mkdirs() }

    /** Escribe la actividad en GPX con FC, cadencia y potencia (compatible con Strava). */
    fun write(ctx: Context, points: List<TrackPoint>): File {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val start = points.firstOrNull()?.time ?: System.currentTimeMillis()
        val name = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(start))
        val file = File(ridesDir(ctx), "velomini_$name.gpx")
        file.bufferedWriter().use { w ->
            w.write("""<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="VeloMini" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
<metadata><time>${iso.format(Date(start))}</time></metadata>
<trk><name>VeloMini $name</name><type>cycling</type><trkseg>
""")
            for (p in points) {
                if (p.lat == null || p.lon == null) continue
                w.write(String.format(Locale.US, "<trkpt lat=\"%.7f\" lon=\"%.7f\">", p.lat, p.lon))
                p.ele?.let { w.write(String.format(Locale.US, "<ele>%.1f</ele>", it)) }
                w.write("<time>${iso.format(Date(p.time))}</time>")
                if (p.hr != null || p.cad != null || p.power != null) {
                    w.write("<extensions>")
                    p.power?.let { w.write("<power>$it</power>") }
                    if (p.hr != null || p.cad != null) {
                        w.write("<gpxtpx:TrackPointExtension>")
                        p.hr?.let { w.write("<gpxtpx:hr>$it</gpxtpx:hr>") }
                        p.cad?.let { w.write("<gpxtpx:cad>$it</gpxtpx:cad>") }
                        w.write("</gpxtpx:TrackPointExtension>")
                    }
                    w.write("</extensions>")
                }
                w.write("</trkpt>\n")
            }
            w.write("</trkseg></trk>\n</gpx>\n")
        }
        return file
    }

    /**
     * Rodillo / interior: TCX sin posición, con distancia, velocidad, FC, cadencia y potencia.
     * Es lo que Strava espera para entrenamientos en interior (GPX exige coordenadas).
     */
    fun writeTcx(ctx: Context, points: List<TrackPoint>, summary: RideMetrics): File {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val start = points.firstOrNull()?.time ?: System.currentTimeMillis()
        val name = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(start))
        val file = File(ridesDir(ctx), "velomini_rodillo_$name.tcx")
        fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
        file.bufferedWriter().use { w ->
            w.write("""<?xml version="1.0" encoding="UTF-8"?>
<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2">
<Activities><Activity Sport="Biking"><Id>${iso.format(Date(start))}</Id>
<Lap StartTime="${iso.format(Date(start))}">
<TotalTimeSeconds>${f1(summary.movingTimeS)}</TotalTimeSeconds>
<DistanceMeters>${f1(summary.distanceM)}</DistanceMeters>
<Calories>${summary.workKj.toInt()}</Calories>
""")
            summary.avgHr?.let { w.write("<AverageHeartRateBpm><Value>$it</Value></AverageHeartRateBpm>\n") }
            summary.maxHr?.let { w.write("<MaximumHeartRateBpm><Value>$it</Value></MaximumHeartRateBpm>\n") }
            w.write("<Intensity>Active</Intensity>\n")
            summary.avgCadence?.let { w.write("<Cadence>$it</Cadence>\n") }
            w.write("<TriggerMethod>Manual</TriggerMethod>\n<Track>\n")
            for (p in points) {
                w.write("<Trackpoint><Time>${iso.format(Date(p.time))}</Time>")
                if (p.lat != null && p.lon != null) {
                    w.write(String.format(Locale.US, "<Position><LatitudeDegrees>%.7f</LatitudeDegrees><LongitudeDegrees>%.7f</LongitudeDegrees></Position>", p.lat, p.lon))
                }
                w.write("<DistanceMeters>${f1(p.distanceM)}</DistanceMeters>")
                p.hr?.let { w.write("<HeartRateBpm><Value>$it</Value></HeartRateBpm>") }
                p.cad?.let { w.write("<Cadence>${it.coerceAtMost(254)}</Cadence>") }
                if (p.speedMps != null || p.power != null) {
                    w.write("<Extensions><ns3:TPX>")
                    p.speedMps?.let { w.write(String.format(Locale.US, "<ns3:Speed>%.2f</ns3:Speed>", it)) }
                    p.power?.let { w.write("<ns3:Watts>$it</ns3:Watts>") }
                    w.write("</ns3:TPX></Extensions>")
                }
                w.write("</Trackpoint>\n")
            }
            w.write("</Track>\n</Lap>\n<Creator xsi:type=\"Device_t\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><Name>VeloMini</Name><UnitId>0</UnitId><ProductID>0</ProductID><Version><VersionMajor>0</VersionMajor><VersionMinor>3</VersionMinor></Version></Creator>\n</Activity></Activities>\n</TrainingCenterDatabase>\n")
        }
        return file
    }

    /** Lee una ruta GPX (trkpt o rtept) para seguirla en el mapa. */

    fun readRoute(input: InputStream): List<LatLon> {
        val out = ArrayList<LatLon>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(input, null)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && (parser.name == "trkpt" || parser.name == "rtept")) {
                val lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                val lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                if (lat != null && lon != null) out.add(LatLon(lat, lon))
            }
        }
        return out
    }
}
