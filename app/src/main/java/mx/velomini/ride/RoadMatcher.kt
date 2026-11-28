package mx.velomini.ride

import org.mapsforge.core.model.Tile
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.reader.MapFile
import java.io.File
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * "Pegar al camino": filtra la posición del GPS (Kalman) y la coloca sobre la calle más probable
 * del mapa sin conexión (Mapsforge), usando distancia, dirección de avance y la calle en la que venías.
 * Es lo que hacen Garmin/Strava para que los giros salgan sobre la calle correcta.
 *
 * Sin dependencias de Android, para poder probarlo en la computadora con mapas reales.
 */
class RoadMatcher(private val mapFiles: () -> List<File>) {

    class Fix(
        val lat: Double, val lon: Double, val accuracyM: Double, val timeMs: Long,
        val speedMps: Double? = null, val bearingDeg: Double? = null,
    )

    /** [onRoad] = quedó sobre una calle; si no, es la posición filtrada. [offsetM] = cuánto se movió. */
    class Result(val lat: Double, val lon: Double, val onRoad: Boolean, val offsetM: Double, val headingDeg: Double?)

    // ---------------- Proyección local en metros ----------------
    private var lat0 = Double.NaN
    private var lon0 = 0.0
    private var kx = 0.0
    private val ky = 110_540.0

    private fun toX(lon: Double) = (lon - lon0) * kx
    private fun toY(lat: Double) = (lat - lat0) * ky
    private fun toLon(x: Double) = lon0 + x / kx
    private fun toLat(y: Double) = lat0 + y / ky

    private fun setOrigin(lat: Double, lon: Double) {
        lat0 = lat; lon0 = lon
        kx = 111_320.0 * cos(Math.toRadians(lat))
        tiles.clear()
        kf = null
    }

    // ---------------- Filtro de Kalman (velocidad constante, ejes independientes) ----------------
    private class Axis(var p: Double, var v: Double) {
        var p00 = 100.0; var p01 = 0.0; var p11 = 25.0

        fun predict(dt: Double, accel: Double) {
            p += v * dt
            val q = accel * accel
            val n00 = p00 + dt * (2 * p01 + dt * p11) + q * dt * dt * dt * dt / 4
            val n01 = p01 + dt * p11 + q * dt * dt * dt / 2
            val n11 = p11 + q * dt * dt
            p00 = n00; p01 = n01; p11 = n11
        }

        fun updatePos(z: Double, r: Double) {
            val s = p00 + r
            val k0 = p00 / s; val k1 = p01 / s
            val y = z - p
            p += k0 * y; v += k1 * y
            val n00 = (1 - k0) * p00; val n01 = (1 - k0) * p01; val n11 = p11 - k1 * p01
            p00 = n00; p01 = n01; p11 = n11
        }

        fun updateVel(z: Double, r: Double) {
            val s = p11 + r
            val k0 = p01 / s; val k1 = p11 / s
            val y = z - v
            p += k0 * y; v += k1 * y
            val n00 = p00 - k0 * p01; val n01 = (1 - k1) * p01; val n11 = (1 - k1) * p11
            p00 = n00; p01 = n01; p11 = n11
        }
    }

    private class Kf(val x: Axis, val y: Axis, var t: Long)
    private var kf: Kf? = null

    // ---------------- Calles del mapa ----------------
    /** Segmento de calle en metros locales; [way] identifica la calle para la continuidad. */
    private class Seg(val ax: Double, val ay: Double, val bx: Double, val by: Double, val way: Int)

    private val tiles = object : LinkedHashMap<Long, List<Seg>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Seg>>?) = size > 9
    }
    private var readers: List<Pair<File, MapFile>> = emptyList()
    private var wayCounter = 0

    private fun openReaders(): List<MapFile> {
        val files = mapFiles()
        if (readers.map { it.first } != files) {
            readers.forEach { runCatching { it.second.close() } }
            readers = files.mapNotNull { f -> runCatching { f to MapFile(f) }.getOrNull() }
            tiles.clear()
        }
        return readers.map { it.second }
    }

    private fun isRoad(tags: List<org.mapsforge.core.model.Tag>): Boolean {
        val h = tags.firstOrNull { it.key == "highway" }?.value ?: return false
        return h !in NOT_ROADS
    }

    private fun loadTile(tx: Int, ty: Int): List<Seg> {
        val key = (tx.toLong() shl 32) or (ty.toLong() and 0xffffffffL)
        tiles[key]?.let { return it }
        val out = ArrayList<Seg>()
        for (mf in openReaders()) {
            val res = runCatching { mf.readMapData(Tile(tx, ty, ZOOM, 256)) }.getOrNull() ?: continue
            for (w in res.ways ?: emptyList()) {
                if (!isRoad(w.tags)) continue
                val id = ++wayCounter
                for (line in w.latLongs) {
                    for (i in 1 until line.size) {
                        val a = line[i - 1]; val b = line[i]
                        out += Seg(toX(a.longitude), toY(a.latitude), toX(b.longitude), toY(b.latitude), id)
                    }
                }
            }
        }
        tiles[key] = out
        return out
    }

    /** Calles de la tesela donde estás y de las vecinas si estás cerca de una orilla. */
    private fun segmentsNear(lat: Double, lon: Double): List<Seg> {
        val z = ZOOM
        val tx = MercatorProjection.longitudeToTileX(lon, z)
        val ty = MercatorProjection.latitudeToTileY(lat, z)
        val result = ArrayList<Seg>(loadTile(tx, ty))
        // Fracción dentro de la tesela, para cargar la vecina si estás a <15 % de la orilla
        val n = 1 shl z.toInt()
        val fx = (lon + 180) / 360 * n - tx
        val latR = Math.toRadians(lat)
        val fy = (1 - Math.log(Math.tan(latR) + 1 / cos(latR)) / Math.PI) / 2 * n - ty
        val dx = if (fx < 0.15) -1 else if (fx > 0.85) 1 else 0
        val dy = if (fy < 0.15) -1 else if (fy > 0.85) 1 else 0
        if (dx != 0) result += loadTile(tx + dx, ty)
        if (dy != 0) result += loadTile(tx, ty + dy)
        if (dx != 0 && dy != 0) result += loadTile(tx + dx, ty + dy)
        return result
    }

    // ---------------- Ajuste ----------------
    private var prevWay = -1
    private var last: Result? = null

    fun reset() {
        kf = null
        prevWay = -1
        last = null
    }

    fun update(f: Fix): Result {
        if (lat0.isNaN() || abs(f.lat - lat0) > 0.2 || abs(f.lon - lon0) > 0.2) setOrigin(f.lat, f.lon)
        val zx = toX(f.lon); val zy = toY(f.lat)
        val r = max(3.0, f.accuracyM).let { it * it }

        // 1) Filtro de Kalman
        val k = kf
        if (k == null || f.timeMs - k.t > 15_000) {
            kf = Kf(Axis(zx, 0.0), Axis(zy, 0.0), f.timeMs)
        } else {
            val dt = ((f.timeMs - k.t) / 1000.0).coerceIn(0.05, 5.0)
            k.x.predict(dt, ACCEL); k.y.predict(dt, ACCEL)
            k.x.updatePos(zx, r); k.y.updatePos(zy, r)
            // La velocidad Doppler del GPS es buena: afina la dirección
            if (f.speedMps != null && f.bearingDeg != null && f.speedMps > 1.0) {
                val b = Math.toRadians(f.bearingDeg)
                k.x.updateVel(f.speedMps * kotlin.math.sin(b), 0.6)
                k.y.updateVel(f.speedMps * cos(b), 0.6)
            }
            k.t = f.timeMs
        }
        val kk = kf!!
        val px = kk.x.p; val py = kk.y.p
        val vx = kk.x.v; val vy = kk.y.v
        val speed = hypot(vx, vy)

        // Parado: no saltar de calle con el temblor del GPS
        val prev = last
        if (speed < 0.6 && prev != null && prev.onRoad) return prev

        // 2) Candidatos: calles cercanas, puntuadas por distancia + dirección + continuidad
        val segs = runCatching { segmentsNear(toLat(py), toLon(px)) }.getOrDefault(emptyList())
        val radius = max(20.0, 1.5 * sqrt(r))
        var best: Seg? = null; var bestScore = Double.MAX_VALUE; var bestQx = 0.0; var bestQy = 0.0; var bestD = 0.0
        var prevBest: Seg? = null; var prevScore = Double.MAX_VALUE; var prevQx = 0.0; var prevQy = 0.0; var prevD = 0.0
        for (s in segs) {
            // descarte rápido por caja
            if (px < minOf(s.ax, s.bx) - radius || px > maxOf(s.ax, s.bx) + radius ||
                py < minOf(s.ay, s.by) - radius || py > maxOf(s.ay, s.by) + radius) continue
            val ex = s.bx - s.ax; val ey = s.by - s.ay
            val len2 = ex * ex + ey * ey
            val t = if (len2 < 1e-6) 0.0 else (((px - s.ax) * ex + (py - s.ay) * ey) / len2).coerceIn(0.0, 1.0)
            val qx = s.ax + t * ex; val qy = s.ay + t * ey
            val d = hypot(px - qx, py - qy)
            if (d > radius) continue
            var score = d
            if (speed > 1.5 && len2 > 1.0) {
                val cosA = abs((vx * ex + vy * ey) / (speed * sqrt(len2))).coerceIn(0.0, 1.0)
                score += Math.toDegrees(acos(cosA)) / 90.0 * HEADING_WEIGHT
            }
            if (s.way == prevWay) score -= CONTINUITY_BONUS
            if (score < bestScore) { bestScore = score; best = s; bestQx = qx; bestQy = qy; bestD = d }
            if (s.way == prevWay && score < prevScore) { prevScore = score; prevBest = s; prevQx = qx; prevQy = qy; prevD = d }
        }
        // Histéresis: cambiar de calle solo si la nueva es claramente mejor
        if (best != null && prevBest != null && best.way != prevWay && bestScore > prevScore - SWITCH_MARGIN) {
            best = prevBest; bestQx = prevQx; bestQy = prevQy; bestD = prevD
        }

        val heading = if (speed > 1.0) (Math.toDegrees(atan2(vx, vy)) + 360) % 360 else null
        val res = if (best != null) {
            prevWay = best.way
            Result(toLat(bestQy), toLon(bestQx), true, hypot(zx - bestQx, zy - bestQy), heading)
        } else {
            prevWay = -1
            Result(toLat(py), toLon(px), false, hypot(zx - px, zy - py), heading)
        }
        last = res
        return res
    }

    fun close() {
        readers.forEach { runCatching { it.second.close() } }
        readers = emptyList()
        tiles.clear()
    }

    companion object {
        private const val ZOOM: Byte = 16
        private const val ACCEL = 2.5            // m/s² esperados (bici/auto en ciudad)
        private const val HEADING_WEIGHT = 18.0  // metros de castigo por ir a 90° de la calle
        private const val CONTINUITY_BONUS = 4.0 // metros de ventaja a la calle en la que venías
        private const val SWITCH_MARGIN = 3.0
        private val NOT_ROADS = setOf(
            "steps", "corridor", "elevator", "proposed", "construction", "platform", "bus_stop",
            "street_lamp", "crossing", "traffic_signals", "turning_circle", "milestone", "speed_camera",
        )
    }
}
