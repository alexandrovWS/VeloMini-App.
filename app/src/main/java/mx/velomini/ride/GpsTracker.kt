package mx.velomini.ride

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import mx.velomini.data.AppPrefs
import kotlin.math.sqrt

/**
 * Ubicación. Si el teléfono tiene Google Play Services usa la ubicación fusionada de Google
 * (GPS + Wi-Fi + red), la misma que Google Maps: precisa incluso bajo techo. Si no, el chip GPS
 * directo y la ubicación por red como respaldo mientras el GPS encuentra satélites.
 * Además vigila el acelerómetro para saber si el equipo está quieto (velocidad 0 sin "fantasmas").
 */
class GpsTracker(private val ctx: Context) {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private var lastGps: Location? = null
    private var lastGpsAt = 0L
    private val useFused = try {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx) == ConnectionResult.SUCCESS
    } catch (e: Exception) {
        false
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            val cn0 = ArrayList<Float>()
            for (i in 0 until status.satelliteCount) {
                if (status.usedInFix(i)) used++
                cn0 += status.getCn0DbHz(i)
            }
            // Fuerza de la señal: promedio de los 4 mejores satélites (al aire libre >25-30 dB-Hz)
            val top = cn0.sortedDescending().take(4)
            RideEngine.onSatellites(used, status.satelliteCount, if (top.isEmpty()) null else top.average().toFloat())
        }
    }

    // ---------- Google (fusionada) ----------

    private val fused by lazy { LocationServices.getFusedLocationProviderClient(ctx) }
    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (usingPhone) return
            result.lastLocation?.let {
                lastGpsAt = SystemClock.elapsedRealtime()
                deliver(it)
            }
        }
    }

    // ---------- Respaldo sin Google ----------

    private val gpsListener = object : Listener() {
        override fun onLocationChanged(location: Location) {
            if (usingPhone) return
            lastGpsAt = SystemClock.elapsedRealtime()
            deliver(location)
        }
    }

    private val networkListener = object : Listener() {
        override fun onLocationChanged(location: Location) {
            // Solo si el GPS no ha dado posición en los últimos 5 s
            if (!usingPhone && SystemClock.elapsedRealtime() - lastGpsAt > 5000) deliver(location)
        }
    }

    private fun deliver(location: Location) {
        if (AppPrefs.demoMode) return
        updates++
        // Algunos chips no reportan velocidad: se calcula con la posición anterior, solo si ambas son precisas
        val prev = lastGps
        if (!location.hasSpeed() && prev != null && location.accuracy <= 15 && prev.accuracy <= 15) {
            val dt = (location.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1e9
            if (dt in 0.5..5.0) location.speed = (prev.distanceTo(location) / dt).toFloat()
        }
        lastGps = location
        RideEngine.onLocation(location)
    }

    // ---------- ¿Está quieto? (acelerómetro) ----------

    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private val window = ArrayDeque<Float>()
    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
            window.addLast(g)
            while (window.size > 20) window.removeFirst() // ~2 s a 10 Hz
            if (window.size == 20) {
                val mean = window.average()
                val variance = window.sumOf { (it - mean) * (it - mean) } / window.size
                // En la bici siempre hay vibración; sobre una mesa o detenido, casi nada
                RideEngine.onStill(variance < 0.02)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /**
     * Modos de energía. El GPS es de lo que más gasta después de la pantalla:
     * RIDE = máxima precisión cada 1 s (grabando) · READY = cada 4 s para tener posición lista
     * en las pantallas · OFF = apagado (app en segundo plano sin grabar).
     */
    enum class Mode { RIDE, READY, OFF }

    var mode: Mode = Mode.OFF
        private set
    private var gnssOn = false

    /** Posiciones recibidas en esta sesión (para el diagnóstico). */
    @Volatile var updates = 0
        private set

    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("MissingPermission")
    fun setMode(m: Mode) {
        if (m == mode) return
        sensors?.unregisterListener(accelListener)
        window.clear()
        RideEngine.onStill(false)
        mode = m
        if (m == Mode.OFF) {
            stopInternal()
            usingPhone = false
            return
        }
        // Con el iPhone mandando ubicación el chip de aquí se queda apagado
        if (!usingPhone) requestInternal(m)
        // El acelerómetro (para saber si estás quieto) solo hace falta grabando
        if (m == Mode.RIDE) {
            sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensors.registerListener(accelListener, it, 100_000) // 10 Hz
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestInternal(m: Mode) {
        // Ojo: NO quitar la petición anterior antes de pedir la nueva. Pedir con el mismo callback
        // la reemplaza; quitar y pedir al mismo tiempo podía dejar la ubicación de Google sin
        // actualizaciones al empezar a grabar (la ubicación "no se movía").
        // Pide al GPS cargar hora y datos de órbitas: acelera el primer fix sin A-GPS
        runCatching { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null) }
        runCatching { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", null) }
        val interval = if (m == Mode.RIDE) 1000L else 3000L

        try {
            if (useFused) {
                // Siempre con el chip GPS encendido: en "listo" va más lento, pero así ya busca
                // satélites mientras esperas para iniciar (con "balanceado" el chip ni se prendía)
                val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, interval)
                    .setMinUpdateIntervalMillis(interval).build()
                fused.requestLocationUpdates(req, fusedCallback, Looper.getMainLooper())
            } else if (LocationManager.GPS_PROVIDER in lm.allProviders) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, interval, 0f, gpsListener, Looper.getMainLooper())
            }
            // Respaldo por red (barato): posición aproximada mientras el GPS encuentra satélites
            if (LocationManager.NETWORK_PROVIDER in lm.allProviders) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, interval * 2, 0f, networkListener, Looper.getMainLooper())
            }
            if (!gnssOn) {
                @Suppress("DEPRECATION")
                lm.registerGnssStatusCallback(gnssCallback, Handler(Looper.getMainLooper()))
                gnssOn = true
            }
            // Arranca con la última posición conocida para centrar el mapa al instante
            lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
                ?.let { if (!AppPrefs.demoMode) RideEngine.onLastKnownLocation(it) }
        } catch (e: SecurityException) {
        } catch (e: IllegalArgumentException) {
        }
    }

    private fun stopInternal() {
        removeLocation()
        if (gnssOn) { lm.unregisterGnssStatusCallback(gnssCallback); gnssOn = false }
    }

    // ---------- GPS del iPhone (VeloMini Link) ----------

    /** true mientras el iPhone manda ubicación: el chip GPS de aquí se apaga para ahorrar batería. */
    @Volatile var usingPhone = false
        private set
    private var lastPhoneAt = 0L

    /** Llega desde el Bluetooth (otro hilo). */
    fun onPhoneLocation(l: Location) {
        main.post {
            if (mode == Mode.OFF) return@post
            lastPhoneAt = SystemClock.elapsedRealtime()
            if (!usingPhone) {
                usingPhone = true
                stopInternal()
                RideEngine.onSatellites(0, 0, null)
            }
            deliver(l)
        }
    }

    /** Cada segundo: si el iPhone dejó de mandar (lejos, app cerrada), vuelve el GPS propio. */
    fun checkPhone() {
        if (usingPhone && SystemClock.elapsedRealtime() - lastPhoneAt > 6000) {
            usingPhone = false
            if (mode != Mode.OFF) requestInternal(mode)
        }
    }

    private fun removeLocation() {
        if (useFused) fused.removeLocationUpdates(fusedCallback)
        lm.removeUpdates(gpsListener)
        lm.removeUpdates(networkListener)
    }

    fun stop() = setMode(Mode.OFF)

    /** Si las posiciones se trabaron después de haber funcionado, se vuelve a pedir desde cero. */
    fun restart() {
        val m = mode
        if (m == Mode.OFF) return
        setMode(Mode.OFF)
        main.postDelayed({ setMode(m) }, 1500)
    }


    /** En Android < 11 estos métodos son abstractos: hay que implementarlos o truena. */
    private abstract class Listener : LocationListener {
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    companion object {
        /** El rastreador activo del servicio (para el diagnóstico). */
        @Volatile var current: GpsTracker? = null

        /** A-GPS del sistema (MediaTek): 1 activado, 0 apagado, -1 desconocido. */
        fun agps(ctx: Context) = android.provider.Settings.Global.getInt(ctx.contentResolver, "assisted_gps_enabled", -1)


        /** Ubicación del sistema encendida (Ajustes › Ubicación). */
        fun locationEnabled(ctx: Context): Boolean {
            val lm = ctx.getSystemService(LocationManager::class.java)
            return if (android.os.Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
            else lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }

        fun gpsEnabled(ctx: Context) = try {
            ctx.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (e: Exception) {
            false
        }
    }
}
