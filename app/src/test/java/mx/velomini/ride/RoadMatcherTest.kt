package mx.velomini.ride

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mapsforge.core.model.Tile
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.reader.MapFile
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Prueba con calles reales (mapa de CDMX): un GPS simulado con ruido de teléfono barato
 * recorre dos calles con un giro, y se mide qué tan cerca queda la posición ajustada del camino real.
 *   ./gradlew testLigeroDebugUnitTest -Dvelomini.testMap=/ruta/cdmx.map
 */
class RoadMatcherTest {
    private val mapPath = System.getProperty("velomini.testMap") ?: "/Volumes/MiUSB/AndroidDev/testdata/cdmx.map"

    private class P(val lat: Double, val lon: Double)

    private fun dist(a: P, b: P): Double {
        val kx = 111_320.0 * cos(Math.toRadians(a.lat))
        return hypot((b.lon - a.lon) * kx, (b.lat - a.lat) * 110_540.0)
    }

    /** Distancia de un punto a una polilínea, en metros. */
    private fun distToPath(p: P, path: List<P>): Double {
        val kx = 111_320.0 * cos(Math.toRadians(p.lat)); val ky = 110_540.0
        var best = Double.MAX_VALUE
        for (i in 1 until path.size) {
            val ax = (path[i - 1].lon - p.lon) * kx; val ay = (path[i - 1].lat - p.lat) * ky
            val bx = (path[i].lon - p.lon) * kx; val by = (path[i].lat - p.lat) * ky
            val ex = bx - ax; val ey = by - ay
            val l2 = ex * ex + ey * ey
            val t = if (l2 < 1e-9) 0.0 else ((-ax * ex - ay * ey) / l2).coerceIn(0.0, 1.0)
            best = minOf(best, hypot(ax + t * ex, ay + t * ey))
        }
        return best
    }

    /** Dos calles reales conectadas en una esquina, con un giro de 60-120°. */
    private fun findTurnRoute(path: String, lat: Double, lon: Double): List<P> {
        val mf = MapFile(File(path))
        val z: Byte = 16
        val tx = MercatorProjection.longitudeToTileX(lon, z); val ty = MercatorProjection.latitudeToTileY(lat, z)
        val lines = ArrayList<List<P>>()
        for (dx in -1..1) for (dy in -1..1) {
            mf.readMapData(Tile(tx + dx, ty + dy, z, 256)).ways
                .filter { w -> w.tags.any { it.key == "highway" && it.value in setOf("primary", "secondary", "tertiary", "residential") } }
                .forEach { w -> w.latLongs.forEach { l -> lines += l.map { P(it.latitude, it.longitude) } } }
        }
        mf.close()
        fun len(l: List<P>) = (1 until l.size).sumOf { dist(l[it - 1], l[it]) }
        fun dir(a: P, b: P) = Math.toDegrees(atan2((b.lon - a.lon) * cos(Math.toRadians(a.lat)), b.lat - a.lat))
        val long = lines.filter { it.size >= 2 && len(it) > 150 }
        for (a in long) for (b in long) {
            if (a === b) continue
            if (dist(a.last(), b.first()) > 0.5) continue
            val turn = abs(((dir(b[0], b[1]) - dir(a[a.size - 2], a.last()) + 540) % 360) - 180)
            if (turn in 60.0..120.0) return a + b.drop(1)
        }
        error("no se encontró un giro en el mapa de prueba")
    }

    /** Muestrea el camino a velocidad constante (1 punto por segundo). */
    private fun walk(path: List<P>, speed: Double): List<P> {
        val out = ArrayList<P>()
        var carry = 0.0
        for (i in 1 until path.size) {
            val a = path[i - 1]; val b = path[i]
            val d = dist(a, b)
            var s = carry
            while (s < d) {
                val t = s / d
                out += P(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
                s += speed
            }
            carry = s - d
        }
        return out
    }

    /** Corre el recorrido simulado y devuelve (error crudo, error ajustado, peor ajustado, % sobre calle). */
    private fun simulate(path: String, lat: Double, lon: Double, noise: Double, label: String): DoubleArray {
        val route = findTurnRoute(path, lat, lon)
        val truth = walk(route, 7.0) // ~25 km/h
        val rnd = Random(42)
        val matcher = RoadMatcher { listOf(File(path)) }
        var biasX = 0.0; var biasY = 0.0
        var rawErr = 0.0; var snapErr = 0.0; var worst = 0.0; var onRoad = 0
        for ((i, p) in truth.withIndex()) {
            // Ruido de GPS barato: aleatorio + desvío que se acumula lentamente (como bajo edificios)
            biasX = 0.9 * biasX + rnd.nextDouble(-1.5, 1.5); biasY = 0.9 * biasY + rnd.nextDouble(-1.5, 1.5)
            val nx = biasX + rnd.nextDouble(-noise, noise); val ny = biasY + rnd.nextDouble(-noise, noise)
            val kx = 111_320.0 * cos(Math.toRadians(p.lat))
            val noisy = P(p.lat + ny / 110_540.0, p.lon + nx / kx)
            val next = truth.getOrNull(i + 1) ?: p
            val bearing = (Math.toDegrees(atan2((next.lon - p.lon) * kx, (next.lat - p.lat) * 110_540.0)) + 360) % 360
            val r = matcher.update(RoadMatcher.Fix(noisy.lat, noisy.lon, noise + 2, i * 1000L, 7.0 + rnd.nextDouble(-0.5, 0.5), bearing + rnd.nextDouble(-10.0, 10.0)))
            if (i < 3) continue // el filtro necesita un par de lecturas
            // Error TOTAL contra la posición real (incluye ir atrasado/adelantado sobre la calle)
            val e = dist(P(r.lat, r.lon), p)
            rawErr += dist(noisy, p); snapErr += e
            worst = maxOf(worst, distToPath(P(r.lat, r.lon), route))
            if (r.onRoad) onRoad++
        }
        val n = truth.size - 3
        println(String.format("%s · %d puntos · GPS crudo: %.1f m · ajustado: %.1f m · peor fuera de la calle: %.1f m · sobre calle: %d%%",
            label, n, rawErr / n, snapErr / n, worst, onRoad * 100 / n))
        return doubleArrayOf(rawErr / n, snapErr / n, worst, onRoad * 100.0 / n)
    }

    @Test
    fun cdmxStreetsWithTurn() {
        assumeTrue(File(mapPath).exists())
        val r = simulate(mapPath, 19.4326, -99.1332, 10.0, "CDMX centro (±10 m)")
        assertTrue("debe mejorar mucho al GPS crudo", r[1] < r[0] * 0.6)
        assertTrue("debe ir sobre la calle casi siempre", r[3] > 90)
    }

    @Test
    fun sanFelipeGuanajuatoStreetsWithTurn() {
        val mx = "/Volumes/MiUSB/AndroidDev/testdata/mexico.map"
        assumeTrue(File(mx).exists())
        val r = simulate(mx, 21.4786, -101.2156, 10.0, "San Felipe, Gto. (±10 m)")
        assertTrue("debe mejorar mucho al GPS crudo", r[1] < r[0] * 0.6)
        assertTrue("debe ir sobre la calle casi siempre", r[3] > 90)
    }
}
