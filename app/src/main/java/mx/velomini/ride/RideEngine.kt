package mx.velomini.ride

import android.location.Location
import android.location.LocationManager

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

/** Punto grabado cada segundo. En rodillo no hay posición (lat/lon null). */
data class TrackPoint(
    val lat: Double?, val lon: Double?, val ele: Double?, val time: Long,
    val hr: Int?, val cad: Int?, val power: Int?,
    val distanceM: Double = 0.0, val speedMps: Double? = null,
)

enum class RideStatus { IDLE, RECORDING, PAUSED, AUTOPAUSED }

/** Foto inmutable de todos los datos que muestran las pantallas. */
data class RideMetrics(
    val status: RideStatus = RideStatus.IDLE,
    /** Modo rodillo: sin GPS, velocidad por sensor, rodillo inteligente o potencia. */
    val indoor: Boolean = false,
    /** La velocidad mostrada es virtual (calculada con la potencia). */
    val virtualSpeed: Boolean = false,
    val speedKmh: Double? = null,
    val avgSpeedKmh: Double? = null,
    val maxSpeedKmh: Double? = null,
    val distanceM: Double = 0.0,
    val movingTimeS: Double = 0.0,
    val elapsedTimeS: Double = 0.0,
    val hr: Int? = null,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    val cadence: Int? = null,
    val avgCadence: Int? = null,
    val power: Int? = null,
    val power3s: Int? = null,
    val avgPower: Int? = null,
    val maxPower: Int? = null,
    val normalizedPower: Int? = null,
    val workKj: Double = 0.0,
    val altitudeM: Double? = null,
    val ascentM: Double = 0.0,
    val gradePct: Double? = null,
    val lapNumber: Int = 1,
    val lapTimeS: Double = 0.0,
    val lapDistanceM: Double = 0.0,
    val lapAvgSpeedKmh: Double? = null,
    val lapAvgPower: Int? = null,
    val routeRemainingM: Double? = null,
    val offRouteM: Double? = null,
    /** Posición del chip GPS reciente (verde). */
    val gpsFix: Boolean = false,
    /** Solo posición aproximada por red/Wi-Fi mientras el GPS busca (amarillo). */
    val approxFix: Boolean = false,
    val gpsAccuracyM: Float? = null,
    val satellites: Int = 0,
    val satellitesInView: Int = 0,
    /** Fuerza de señal de los 4 mejores satélites (dB-Hz): <20 débil, >30 buena. */
    val signalDbHz: Float? = null,
    /** La posición mostrada está pegada a una calle del mapa. */
    val onRoad: Boolean = false,
    /** La posición viene del iPhone (app VeloMini para iPhone por Bluetooth). */
    val gpsFromPhone: Boolean = false,
    /** Segundos desde la última posición recibida, o null si nunca llegó ninguna. */
    val lastFixAgeS: Long? = null,
    val headingDeg: Float? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val hrLive: Boolean = false,
    val cadLive: Boolean = false,
    val powerLive: Boolean = false,
    val speedSensorLive: Boolean = false,
    val batteryPct: Int? = null,
)

/**
 * Núcleo del ciclocomputador. Recibe datos de sensores (BLE/ANT+/GPS) desde cualquier hilo
 * y una vez por segundo (tick) integra distancia, tiempos, promedios y publica [metrics].
 */
object RideEngine {
    private const val SENSOR_STALE_MS = 5000L
    private const val SPEED_STALE_MS = 3000L
    private const val GPS_STALE_MS = 4000L

    private val _metrics = MutableStateFlow(RideMetrics())
    val metrics: StateFlow<RideMetrics> = _metrics.asStateFlow()

    @Volatile var autoPause = true
    /** Segundos detenido antes de auto-pausar (Ajustes: 3, 6 o 10). */
    @Volatile var autoPauseDelayS = 6.0

    /** Modo rodillo (Ajustes o menú). Se fija al iniciar la actividad. */
    @Volatile var indoor = false
    /** Ciclista + bici, para la velocidad virtual. */
    @Volatile var systemMassKg = 79.0
    /** Si la actividad en curso/última se grabó en rodillo (para guardarla como TCX). */
    var rideIndoor = false; private set
    private var usingVirtual = false
    @Volatile var batteryPct: Int? = null

    // Entradas en vivo
    private var hr: Int? = null; private var hrAt = 0L
    private var cad: Int? = null; private var cadAt = 0L
    private var power: Int? = null; private var powerAt = 0L
    private var wheelSpeed: Double? = null; private var wheelAt = 0L
    private var loc: Location? = null; private var locAt = 0L
    private var smoothAlt: Double? = null
    private var satellites = 0
    private var satellitesInView = 0
    private var powerSensorSeen = false

    // Ruta a seguir
    var route: List<LatLon> = emptyList(); private set
    private var routeCum = DoubleArray(0)
    private var routeIdx = 0
    private var routeRemaining: Double? = null
    private var offRoute: Double? = null

    // Acumuladores de la actividad
    private var status = RideStatus.IDLE
    private var lastTick = 0L
    private var elapsed = 0.0
    private var moving = 0.0
    private var distance = 0.0
    private var maxSpeed = 0.0
    private var hrSum = 0.0; private var hrTime = 0.0; private var hrMax = 0
    private var cadSum = 0.0; private var cadTime = 0.0
    private var pwrSum = 0.0; private var pwrTime = 0.0; private var pwrMax = 0
    private var workJ = 0.0
    private val npWindow = ArrayDeque<Int>()
    private var np4Sum = 0.0; private var np4N = 0
    private val p3 = ArrayDeque<Int>()
    private var ascent = 0.0
    private var altRef: Double? = null
    private val gradeBuf = ArrayDeque<Pair<Double, Double>>()
    private var lowSpeedSecs = 0.0
    private var lapNo = 1
    private var lapStartMoving = 0.0
    private var lapStartDist = 0.0
    private var lapPwrSum = 0.0; private var lapPwrTime = 0.0
    private val track = ArrayList<TrackPoint>()

    private fun now() = SystemClock.elapsedRealtime()

    // ---------- Entradas ----------

    @Synchronized fun onHeartRate(bpm: Int) {
        if (bpm in 25..250) { hr = bpm; hrAt = now() }
    }

    @Synchronized fun onCadence(rpm: Int) {
        if (rpm in 0..250) { cad = rpm; cadAt = now() }
    }

    @Synchronized fun onPower(watts: Int) {
        if (watts in 0..3000) { power = watts; powerAt = now(); powerSensorSeen = true }
    }

    @Synchronized fun onWheelSpeed(mps: Double) {
        if (mps in 0.0..30.0) { wheelSpeed = mps; wheelAt = now() }
    }

    /** Desde cuándo el acelerómetro dice que el equipo no se mueve (0 = se está moviendo). */
    private var stillSince = 0L

    /** Posiciones recientes para detectar el "temblor" del GPS en el mismo lugar. */
    private val recent = ArrayDeque<Location>()

    @Synchronized fun onStill(still: Boolean) {
        stillSince = if (still) (if (stillSince == 0L) now() else stillSince) else 0L
    }

    /**
     * ¿La posición solo tiembla alrededor del mismo punto? (en casa, bajo techo o detenido).
     * Compara cuánto se movió de verdad en ~10 s contra lo impreciso que es el GPS.
     */
    private fun jittering(t: Long): Boolean {
        val first = recent.firstOrNull() ?: return false
        val last = recent.last()
        if (t - locAt > GPS_STALE_MS) return false
        val spanS = (last.elapsedRealtimeNanos - first.elapsedRealtimeNanos) / 1e9
        if (spanS < 8) return false
        val net = first.distanceTo(last)
        val acc = recent.map { if (it.hasAccuracy()) it.accuracy else 20f }.sorted()[recent.size / 2]
        return net < maxOf(10f, acc)
    }

    private var signalDbHz: Float? = null

    @Synchronized fun onSatellites(used: Int, inView: Int = used, cn0: Float? = null) {
        satellites = used
        satellitesInView = inView
        signalDbHz = cn0
    }

    /** Última posición guardada por el sistema: centra el mapa, pero no cuenta como señal actual. */
    @Synchronized fun onLastKnownLocation(l: Location) {
        if (loc == null) loc = l
    }

    /** "Pegar al camino" (lo pone el servicio con los mapas sin conexión). */
    @Volatile var roadMatcher: RoadMatcher? = null
    @Volatile var snapToRoad = true

    /** Posición que se muestra y se graba: ajustada a la calle, o filtrada, o la cruda. */
    private var shown: RoadMatcher.Result? = null

    @Synchronized fun onLocation(l: Location) {
        loc = l
        locAt = now()
        recent.addLast(l)
        while (recent.size > 2 && (l.elapsedRealtimeNanos - recent.first().elapsedRealtimeNanos) / 1e9 > 12) recent.removeFirst()
        if (l.hasAltitude()) smoothAlt = smoothAlt?.let { it + 0.25 * (l.altitude - it) } ?: l.altitude
        // Solo posiciones precisas se ajustan (la de red de ±800 m no sirve para eso)
        val precise = l.provider == LocationManager.GPS_PROVIDER || l.provider == "demo" || (l.hasAccuracy() && l.accuracy <= 30f)
        val m = roadMatcher
        shown = if (snapToRoad && precise && m != null) runCatching {
            m.update(
                RoadMatcher.Fix(
                    l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy.toDouble() else 10.0,
                    l.elapsedRealtimeNanos / 1_000_000,
                    if (l.hasSpeed()) l.speed.toDouble() else null, if (l.hasBearing()) l.bearing.toDouble() else null,
                )
            )
        }.getOrNull() else null
        updateRouteProgress(shownLat(l), shownLon(l))
    }

    private fun shownLat(l: Location) = shown?.lat ?: l.latitude
    private fun shownLon(l: Location) = shown?.lon ?: l.longitude

    // ---------- Control ----------

    @Synchronized fun start() {
        reset()
        rideIndoor = indoor
        status = RideStatus.RECORDING
        lastTick = now()
        publish()
    }

    @Synchronized fun pause() {
        if (status == RideStatus.RECORDING || status == RideStatus.AUTOPAUSED) status = RideStatus.PAUSED
        publish()
    }

    @Synchronized fun resume() {
        if (status == RideStatus.PAUSED) { status = RideStatus.RECORDING; lowSpeedSecs = 0.0 }
        publish()
    }

    @Synchronized fun lap(): Int {
        if (status == RideStatus.IDLE) return lapNo
        lapNo++
        lapStartMoving = moving
        lapStartDist = distance
        lapPwrSum = 0.0
        lapPwrTime = 0.0
        publish()
        return lapNo
    }

    /** Termina la actividad y devuelve el track para guardarlo. */
    @Synchronized fun stop(): List<TrackPoint> {
        status = RideStatus.IDLE
        publish()
        return ArrayList(track)
    }

    @Synchronized fun trackSize() = track.size

    @Synchronized fun trackFrom(index: Int): List<TrackPoint> =
        if (index >= track.size) emptyList() else ArrayList(track.subList(index, track.size))

    @Synchronized fun setRoute(points: List<LatLon>) {
        route = points
        routeCum = DoubleArray(points.size)
        for (i in 1 until points.size) routeCum[i] = routeCum[i - 1] + dist(points[i - 1], points[i])
        routeIdx = 0
        routeRemaining = null
        offRoute = null
        loc?.let { updateRouteProgress(shownLat(it), shownLon(it)) }
        publish()
    }

    // ---------- Tick de 1 s ----------

    @Synchronized fun tick() {
        val t = now()
        val dt = if (lastTick == 0L) 1.0 else ((t - lastTick) / 1000.0).coerceIn(0.0, 5.0)
        lastTick = t

        val h = if (t - hrAt < SENSOR_STALE_MS) hr else null
        val c = if (t - cadAt < SENSOR_STALE_MS) cad else null
        val p = if (t - powerAt < SENSOR_STALE_MS) power else null
        val speed = currentSpeed(t)

        if (p != null) {
            p3.addLast(p)
            while (p3.size > 3) p3.removeFirst()
        } else p3.clear()

        if (status != RideStatus.IDLE) {
            elapsed += dt
            if (autoPause && status != RideStatus.PAUSED) {
                // En rodillo sin sensor de velocidad: si se pedalea, no autopausar.
                // Sin ninguna fuente de velocidad (GPS sin señal) NO se decide nada: antes pausaba
                // a los 3 s solo porque no había dato.
                val v = speed ?: if ((c ?: 0) > 0 || (p ?: 0) > 0) 2.0 else null
                if (v != null) {
                    if (status == RideStatus.RECORDING) {
                        if (v < 1.0) {
                            lowSpeedSecs += dt
                            if (lowSpeedSecs >= autoPauseDelayS) status = RideStatus.AUTOPAUSED
                        } else lowSpeedSecs = 0.0
                    } else if (v > 1.5) {
                        status = RideStatus.RECORDING
                        lowSpeedSecs = 0.0
                    }
                }
            } else if (!autoPause && status == RideStatus.AUTOPAUSED) {
                status = RideStatus.RECORDING
            }
            if (status == RideStatus.RECORDING) accumulate(dt, t, speed, h, c, p)
        }
        publish(t, speed, h, c, p)
    }

    private fun currentSpeed(t: Long): Double? {
        usingVirtual = false
        if (t - wheelAt < SPEED_STALE_MS) return wheelSpeed
        if (indoor) {
            // Bajo techo el GPS "brinca": se ignora. Sin sensor de velocidad, velocidad virtual por potencia
            if (t - powerAt < SENSOR_STALE_MS) {
                usingVirtual = true
                return virtualSpeed(power ?: 0)
            }
            return null
        }
        val l = loc
        // Los chips baratos reportan 30-50 m de precisión al principio: aun así su velocidad (Doppler) es buena
        if (l != null && t - locAt < GPS_STALE_MS && l.hasSpeed() && (!l.hasAccuracy() || l.accuracy < 60)) {
            // Parado, el GPS marca 1-2 km/h de ruido: abajo de ~3 km/h se considera 0
            if (l.speed < 0.8f) return 0.0
            // A poca velocidad, si el equipo está quieto o la posición solo tiembla, es ruido: 0.
            // (Arriba de ~9 km/h se confía en el GPS para no cortar una rodada real.)
            if (l.speed < 2.5f && ((stillSince > 0 && t - stillSince > 3000) || jittering(t))) return 0.0
            return l.speed.toDouble()
        }
        return null
    }

    private fun accumulate(dt: Double, t: Long, speed: Double?, h: Int?, c: Int?, p: Int?) {
        moving += dt
        val v = speed ?: 0.0
        distance += v * dt
        if (v > maxSpeed) maxSpeed = v

        if (h != null) { hrSum += h * dt; hrTime += dt; hrMax = max(hrMax, h) }
        if (c != null && c > 0) { cadSum += c * dt; cadTime += dt }

        val pw = p ?: if (powerSensorSeen) 0 else null
        if (pw != null) {
            pwrSum += pw * dt; pwrTime += dt
            pwrMax = max(pwrMax, pw)
            workJ += pw * dt
            lapPwrSum += pw * dt; lapPwrTime += dt
            npWindow.addLast(pw)
            while (npWindow.size > 30) npWindow.removeFirst()
            if (npWindow.size == 30) { np4Sum += npWindow.average().pow(4); np4N++ }
        }

        if (rideIndoor) {
            track.add(TrackPoint(null, null, null, System.currentTimeMillis(), h, c, pw, distance, speed))
            return
        }

        smoothAlt?.let { a ->
            val r = altRef
            when {
                r == null -> altRef = a
                a > r + 2 -> { ascent += a - r; altRef = a }
                a < r - 2 -> altRef = a
            }
            gradeBuf.addLast(distance to a)
            while (gradeBuf.size > 2 && distance - gradeBuf.first().first > 80) gradeBuf.removeFirst()
        }

        val l = loc
        // Solo puntos precisos (GPS): la posición por red brinca cientos de metros
        if (l != null && t - locAt < GPS_STALE_MS && l.hasAccuracy() && l.accuracy < 50) {
            track.add(
                TrackPoint(
                    shownLat(l), shownLon(l), if (l.hasAltitude()) l.altitude else null,
                    System.currentTimeMillis(), h, c, pw, distance, speed
                )
            )
        }
    }

    /**
     * Velocidad en plano a partir de la potencia (como Zwift): resuelve
     * P·η = Crr·m·g·v + ½·ρ·CdA·v³ con Newton. ρ≈1.0 (altitud de CDMX).
     */
    private fun virtualSpeed(watts: Int): Double {
        if (watts <= 0) return 0.0
        val crr = 0.005; val cda = 0.32; val rho = 1.0; val eta = 0.97
        val roll = crr * systemMassKg * 9.81
        val target = watts * eta
        var v = 8.0
        repeat(12) {
            val f = roll * v + 0.5 * rho * cda * v * v * v - target
            val df = roll + 1.5 * rho * cda * v * v
            v = (v - f / df).coerceIn(0.0, 25.0)
        }
        return v
    }

    private fun publish() = publish(now(), null, null, null, null, keepLive = true)


    private fun publish(t: Long, speed: Double?, h: Int?, c: Int?, p: Int?, keepLive: Boolean = false) {
        val prev = _metrics.value
        val l = loc
        val fresh = l != null && locAt > 0 && t - locAt < GPS_STALE_MS
        // Precisa: chip GPS, demo, o ubicación fusionada de Google con buena precisión (como Maps)
        val gpsOk = fresh && (l!!.provider == LocationManager.GPS_PROVIDER || l.provider == "demo" ||
            (l.hasAccuracy() && l.accuracy <= 25f))
        val grade = if (gradeBuf.size >= 2) {
            val dd = gradeBuf.last().first - gradeBuf.first().first
            if (dd >= 25) (gradeBuf.last().second - gradeBuf.first().second) / dd * 100 else null
        } else null
        val lapMoving = moving - lapStartMoving
        val lapDist = distance - lapStartDist

        _metrics.value = RideMetrics(
            status = status,
            indoor = indoor,
            virtualSpeed = usingVirtual,
            speedKmh = if (keepLive) prev.speedKmh else speed?.times(3.6),
            avgSpeedKmh = if (moving > 0) distance / moving * 3.6 else null,
            maxSpeedKmh = if (moving > 0) maxSpeed * 3.6 else null,
            distanceM = distance,
            movingTimeS = moving,
            elapsedTimeS = elapsed,
            hr = if (keepLive) prev.hr else h,
            avgHr = if (hrTime > 0) (hrSum / hrTime).toInt() else null,
            maxHr = if (hrMax > 0) hrMax else null,
            cadence = if (keepLive) prev.cadence else c,
            avgCadence = if (cadTime > 0) (cadSum / cadTime).toInt() else null,
            power = if (keepLive) prev.power else p,
            power3s = if (keepLive) prev.power3s else if (p3.isEmpty()) null else p3.average().toInt(),
            avgPower = if (pwrTime > 0) (pwrSum / pwrTime).toInt() else null,
            maxPower = if (pwrTime > 0) pwrMax else null,
            normalizedPower = if (np4N > 0) (np4Sum / np4N).pow(0.25).toInt() else null,
            workKj = workJ / 1000,
            altitudeM = smoothAlt,
            ascentM = ascent,
            gradePct = grade,
            lapNumber = lapNo,
            lapTimeS = lapMoving,
            lapDistanceM = lapDist,
            lapAvgSpeedKmh = if (lapMoving > 0) lapDist / lapMoving * 3.6 else null,
            lapAvgPower = if (lapPwrTime > 0) (lapPwrSum / lapPwrTime).toInt() else null,
            routeRemainingM = routeRemaining,
            offRouteM = offRoute,
            gpsFix = gpsOk,
            approxFix = fresh && !gpsOk,
            gpsAccuracyM = if (fresh && l!!.hasAccuracy()) l.accuracy else null,
            satellites = satellites,
            satellitesInView = satellitesInView,
            signalDbHz = signalDbHz,
            lastFixAgeS = if (locAt > 0) (t - locAt) / 1000 else null,
            headingDeg = shown?.headingDeg?.toFloat()
                ?: if (gpsOk && l!!.hasBearing() && (l.speed > 1f)) l.bearing else prev.headingDeg,
            lat = l?.let { shownLat(it) },
            lon = l?.let { shownLon(it) },
            onRoad = shown?.onRoad == true,
            gpsFromPhone = fresh && l!!.provider == mx.velomini.link.PhoneLink.PROVIDER,
            hrLive = if (keepLive) prev.hrLive else h != null,
            cadLive = if (keepLive) prev.cadLive else c != null,
            powerLive = if (keepLive) prev.powerLive else p != null,
            speedSensorLive = t - wheelAt < SPEED_STALE_MS,
            batteryPct = batteryPct,
        )
    }

    private fun reset() {
        roadMatcher?.reset()

        elapsed = 0.0; moving = 0.0; distance = 0.0; maxSpeed = 0.0
        hrSum = 0.0; hrTime = 0.0; hrMax = 0
        cadSum = 0.0; cadTime = 0.0
        pwrSum = 0.0; pwrTime = 0.0; pwrMax = 0
        workJ = 0.0
        npWindow.clear(); np4Sum = 0.0; np4N = 0
        ascent = 0.0; altRef = null
        gradeBuf.clear()
        lowSpeedSecs = 0.0
        lapNo = 1; lapStartMoving = 0.0; lapStartDist = 0.0; lapPwrSum = 0.0; lapPwrTime = 0.0
        track.clear()
    }

    // ---------- Navegación por ruta ----------

    private fun updateRouteProgress(lat: Double, lon: Double) {
        if (route.size < 2) { routeRemaining = null; offRoute = null; return }
        val here = LatLon(lat, lon)
        var best = routeIdx
        var bestD = Double.MAX_VALUE
        fun search(from: Int, to: Int) {
            for (i in from..to) {
                val d = dist(here, route[i])
                if (d < bestD) { bestD = d; best = i }
            }
        }
        search(max(0, routeIdx - 50), min(route.size - 1, routeIdx + 300))
        if (bestD > 200) search(0, route.size - 1)
        routeIdx = best
        offRoute = bestD
        routeRemaining = routeCum.last() - routeCum[best]
    }

    /** Distancia aproximada (equirectangular) en metros; suficiente a escala de ciclismo. */
    private fun dist(a: LatLon, b: LatLon): Double {
        val r = 6371000.0
        val x = Math.toRadians(b.lon - a.lon) * cos(Math.toRadians((a.lat + b.lat) / 2))
        val y = Math.toRadians(b.lat - a.lat)
        return sqrt(x * x + y * y) * r
    }
}
