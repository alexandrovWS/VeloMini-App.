package mx.velomini.link

import android.location.Location
import android.os.SystemClock
import android.util.Log
import mx.velomini.data.AppPrefs
import mx.velomini.ride.GpsTracker
import mx.velomini.ride.RideMetrics
import mx.velomini.ride.RideStatus
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.UUID

/**
 * "VeloMini Link": la app VeloMini del iPhone le pasa al ciclo su ubicación por Bluetooth LE.
 * El GPS del iPhone (doble frecuencia) es mucho mejor que el de un teléfono barato, y mientras
 * llega el chip GPS de aquí se apaga (ahorra batería). Va en el mismo servidor GATT que el control
 * de música, así que no hay que vincular nada más.
 *
 * Ubicación (iPhone → ciclo, escribir sin respuesta, 20 bytes, little-endian):
 *    0 u8  banderas (1 altitud, 2 velocidad, 4 rumbo)
 *    1 i32 latitud ×1e7          5 i32 longitud ×1e7
 *    9 u16 precisión horizontal en dm
 *   11 u16 altitud: (m + 500) × 10
 *   13 u16 velocidad en cm/s
 *   15 u16 rumbo en centésimas de grado
 *   17 u8  precisión vertical en m
 *   18 u16 antigüedad del fix al enviarlo, en ms
 * Estado (ciclo → iPhone, leer y notificar, 12 bytes):
 *    0 u8 versión   1 u8 batería % (255 = no se sabe)   2 u8 estado (0 listo, 1 grabando, 2 pausa)
 *    3 u8 banderas (1 quiere ubicación, 2 quiere máxima precisión, 4 su propio GPS tiene señal)
 *    4 u32 tiempo en movimiento (s)   8 u32 distancia (m)
 * La app de iPhone usa las banderas para bajar la precisión (y su batería) cuando no se rueda.
 */
object PhoneLink {
    private fun uuid(n: Int) = UUID.fromString(String.format("7e1a%04x-5e1b-4c3a-9d2f-56656c6f4d69", n))

    val SERVICE: UUID = uuid(1)
    val LOCATION: UUID = uuid(2)
    val STATUS: UUID = uuid(3)
    const val PROVIDER = "iphone"
    const val VERSION = 1

    class Fix(
        val lat: Double, val lon: Double, val accuracyM: Float,
        val altitudeM: Double?, val speedMps: Float?, val bearingDeg: Float?,
        val verticalAccuracyM: Float, val ageMs: Int,
    )

    /** Decodifica la ubicación; null si el paquete no es válido. Sin Android, para probarlo en la computadora. */
    fun decode(v: ByteArray): Fix? {
        if (v.size < 20) return null
        val b = ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN)
        val flags = b.get(0).toInt() and 0xFF
        val lat = b.getInt(1) / 1e7
        val lon = b.getInt(5) / 1e7
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return null
        fun u16(i: Int) = b.getShort(i).toInt() and 0xFFFF
        return Fix(
            lat, lon, u16(9) / 10f,
            if (flags and 1 != 0) u16(11) / 10.0 - 500 else null,
            if (flags and 2 != 0) u16(13) / 100f else null,
            if (flags and 4 != 0) u16(15) / 100f else null,
            (b.get(17).toInt() and 0xFF).toFloat(), u16(18),
        )
    }

    fun encodeStatus(m: RideMetrics, wantsLocation: Boolean, best: Boolean): ByteArray {
        val b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        b.put(VERSION.toByte())
        b.put((m.batteryPct ?: 255).coerceIn(0, 255).toByte())
        b.put(when (m.status) { RideStatus.IDLE -> 0; RideStatus.RECORDING -> 1; else -> 2 }.toByte())
        val ownGps = m.gpsFix && !m.gpsFromPhone
        b.put(((if (wantsLocation) 1 else 0) or (if (best) 2 else 0) or (if (ownGps) 4 else 0)).toByte())
        b.putInt(m.movingTimeS.toLong().coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        b.putInt(m.distanceM.toLong().coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        return b.array()
    }

    // ---------- Estado en vivo ----------

    @Volatile var lastFixAt = 0L; private set
    @Volatile var fixes = 0; private set
    @Volatile var lastAccuracyM: Float? = null; private set
    @Volatile var lastStatus: ByteArray = ByteArray(12); private set

    /** Direcciones que ya mandaron ubicación (para no pedirles vincular como control de música). */
    private val clients = Collections.synchronizedSet(HashSet<String>())
    fun isClient(address: String) = address in clients

    /** Lo pone el servidor GATT: manda el estado a quien esté suscrito. */
    @Volatile internal var sender: ((ByteArray) -> Unit)? = null

    /** El iPhone mandó ubicación en los últimos [maxAgeMs]. */
    fun fresh(maxAgeMs: Long = 4000) = lastFixAt > 0 && SystemClock.elapsedRealtime() - lastFixAt < maxAgeMs

    internal fun onLocationWrite(address: String, v: ByteArray) {
        clients += address
        if (!AppPrefs.phoneGps) return
        val f = decode(v) ?: return
        lastFixAt = SystemClock.elapsedRealtime()
        fixes++
        lastAccuracyM = f.accuracyM
        if (fixes == 1 || fixes % 30 == 0) Log.i("VeloMiniLink", "posición del iPhone #$fixes ±${f.accuracyM} m")
        GpsTracker.current?.onPhoneLocation(f.toLocation())
    }

    private fun Fix.toLocation() = Location(PROVIDER).also { l ->
        l.latitude = lat
        l.longitude = lon
        l.accuracy = accuracyM
        altitudeM?.let { l.altitude = it }
        speedMps?.let { l.speed = it }
        bearingDeg?.let { l.bearing = it }
        l.time = System.currentTimeMillis() - ageMs
        l.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageMs * 1_000_000L
    }

    /** Cada 2 s desde el servicio: lo que el iPhone necesita saber para ajustar su GPS. */
    fun publish(m: RideMetrics, mode: GpsTracker.Mode) {
        val v = encodeStatus(m, wantsLocation = mode != GpsTracker.Mode.OFF && AppPrefs.phoneGps, best = mode == GpsTracker.Mode.RIDE)
        lastStatus = v
        sender?.invoke(v)
    }
}
