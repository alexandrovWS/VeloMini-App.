package mx.velomini.ride

import android.location.Location
import android.os.SystemClock
import mx.velomini.data.AppPrefs

import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Modo demo: simula un pulsómetro, potenciómetro, cadencia y GPS dando vueltas por CDMX. */
class DemoFeeder {
    private var t = 0.0
    private var lat = 19.4326
    private var lon = -99.1332
    private var heading = 0.0

    fun tick() {
        t += 1
        val speed = 7.5 + 2.0 * sin(t / 40) + Random.nextDouble(-0.3, 0.3)
        // En rodillo se simula un potenciómetro sin sensor de velocidad: velocidad virtual
        val indoor = AppPrefs.indoor
        if (!indoor) RideEngine.onWheelSpeed(speed)
        RideEngine.onHeartRate((138 + 18 * sin(t / 60) + Random.nextInt(-2, 3)).toInt())
        RideEngine.onCadence((88 + 6 * sin(t / 23) + Random.nextInt(-2, 3)).toInt())
        RideEngine.onPower((215 + 70 * sin(t / 30) + Random.nextInt(-25, 26)).toInt().coerceAtLeast(0))
        RideEngine.onSatellites(11)

        if (indoor) return
        heading += speed / 900.0
        lat += speed * cos(heading) / 111_320.0
        lon += speed * sin(heading) / (111_320.0 * cos(Math.toRadians(lat)))
        RideEngine.onLocation(Location("demo").also {
            it.latitude = lat
            it.longitude = lon
            it.altitude = 2240 + 25 * sin(t / 90)
            it.speed = speed.toFloat()
            it.bearing = Math.toDegrees(heading).toFloat() % 360
            it.accuracy = 4f
            it.time = System.currentTimeMillis()
            it.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
    }
}
