package mx.velomini.ride

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import mx.velomini.App
import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.data.OfflineMaps

import mx.velomini.link.PhoneLink
import mx.velomini.music.BtRemote

import mx.velomini.sensors.SensorHub
import mx.velomini.ui.MainActivity

/**
 * Servicio en primer plano: mantiene vivos GPS y sensores con la pantalla apagada
 * y hace el "tick" de 1 s del motor de la actividad.
 */
class RideService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var gps: GpsTracker
    private var demo: DemoFeeder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ticks = 0L
    private var hiddenSince = 0L

    /**
     * Ahorro de batería: GPS a máxima precisión solo grabando en exterior; con la app en pantalla
     * un ritmo bajo para tener posición lista; en rodillo o en segundo plano (tras 1 min), apagado.
     */
    private fun updatePowerMode() {
        val m = RideEngine.metrics.value
        val now = android.os.SystemClock.elapsedRealtime()
        if (App.uiVisible) hiddenSince = 0 else if (hiddenSince == 0L) hiddenSince = now
        val wanted = when {
            m.status != RideStatus.IDLE -> if (RideEngine.rideIndoor) GpsTracker.Mode.OFF else GpsTracker.Mode.RIDE
            AppPrefs.indoor && App.uiVisible -> GpsTracker.Mode.OFF
            App.uiVisible || now - hiddenSince < 60_000 -> GpsTracker.Mode.READY
            else -> GpsTracker.Mode.OFF
        }
        gps.setMode(wanted)
        // Autocorrección: si ya había posiciones y se trabaron más de 20 s grabando, pedir de nuevo
        if (wanted == GpsTracker.Mode.RIDE && gps.updates > 0) {
            val age = m.lastFixAgeS ?: 0
            if (age > 20 && now - lastGpsRestart > 60_000) {
                lastGpsRestart = now
                gps.restart()
            }
        }
    }
    private var lastGpsRestart = 0L


    private var lastStatus: RideStatus? = null

    private val tick = object : Runnable {
        override fun run() {
            if (AppPrefs.demoMode) {
                (demo ?: DemoFeeder().also { demo = it }).tick()
            } else demo = null
            RideEngine.autoPause = AppPrefs.autoPause
            RideEngine.snapToRoad = AppPrefs.prefs.getBoolean("snap_road", true)

            RideEngine.autoPauseDelayS = AppPrefs.autoPauseDelayS
            RideEngine.indoor = AppPrefs.indoor
            RideEngine.systemMassKg = AppPrefs.weightKg + 9.0 // + bici

            if (ticks % 30 == 0L) RideEngine.batteryPct = readBattery()
            gps.checkPhone()
            if (ticks % 2 == 0L) PhoneLink.publish(RideEngine.metrics.value, gps.mode)
            if (ticks % 10 == 5L) checkOfflineMap()

            RideEngine.tick()
            Coach.tick(this@RideService, RideEngine.metrics.value)

            onStatus(RideEngine.metrics.value.status)
            updatePowerMode()
            ticks++
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        goForeground()
        gps = GpsTracker(this)
        GpsTracker.current = gps
        RideEngine.roadMatcher = RoadMatcher { OfflineMaps.files(this) }

        updatePowerMode()
        SensorHub.connectSaved()
        // El mismo Bluetooth sirve para la música y para recibir el GPS del iPhone
        if (AppPrefs.musicRemote || AppPrefs.phoneGps) BtRemote.start()
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Cada startForegroundService() debe ir seguido de startForeground()
        goForeground()
        SensorHub.connectSaved()
        return START_STICKY
    }

    private fun goForeground() {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(lastStatus ?: RideStatus.IDLE), type)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        gps.stop()
        RideEngine.roadMatcher?.close()
        RideEngine.roadMatcher = null
        SensorHub.disconnectAll()
        BtRemote.stop()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun onStatus(status: RideStatus) {
        if (status == lastStatus) return
        lastStatus = status
        getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification(status))
        val recording = status != RideStatus.IDLE
        if (recording && wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velomini:ride").apply { acquire(12 * 3600_000L) }
        } else if (!recording) {
            wakeLock?.takeIf { it.isHeld }?.release()
            wakeLock = null
        }
    }

    private fun buildNotification(status: RideStatus) =
        NotificationCompat.Builder(this, App.CHANNEL_RIDE)
            .setSmallIcon(R.drawable.ic_bike)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                when (status) {
                    RideStatus.IDLE -> "Sensores y GPS activos"
                    RideStatus.RECORDING -> "Grabando actividad"
                    RideStatus.PAUSED -> "Actividad en pausa"
                    RideStatus.AUTOPAUSED -> "Auto-pausa"
                }
            )
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()

    /** Instala descargas terminadas y, con Wi-Fi, baja el mapa de la zona donde estás. */
    private fun checkOfflineMap() {
        OfflineMaps.pollPending(this)
        if (AppPrefs.demoMode || ticks % 60 != 5L) return
        val m = RideEngine.metrics.value
        val lat = m.lat ?: return
        val lon = m.lon ?: return
        OfflineMaps.autoCheck(this, lat, lon)?.let { r ->
            android.widget.Toast.makeText(this, "Descargando por Wi-Fi el mapa de tu zona: ${r.name} (${r.sizeMb} MB)", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun readBattery(): Int? {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) level * 100 / scale else null
    }

    companion object {
        private const val NOTIF_ID = 1

        fun canStart(ctx: Context) = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        fun start(ctx: Context) {
            if (canStart(ctx)) ContextCompat.startForegroundService(ctx, Intent(ctx, RideService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, RideService::class.java))
        }
    }
}
