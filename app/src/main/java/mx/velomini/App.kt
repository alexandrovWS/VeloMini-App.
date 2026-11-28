package mx.velomini

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import mx.velomini.data.AppPrefs
import mx.velomini.music.BtRemote
import mx.velomini.sensors.AntPlusHub

import mx.velomini.sensors.SensorHub

import org.osmdroid.config.Configuration
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        installCrashReporter()
        // ¿Hay alguna pantalla de la app visible? (para apagar GPS y demás en segundo plano)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) { started++ }
            override fun onActivityStopped(a: android.app.Activity) { started = (started - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        AppPrefs.init(this)
        SensorHub.init(this)
        AntPlusHub.init(this)
        BtRemote.init(this)
        mx.velomini.ride.Coach.restore()


        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(getExternalFilesDir(null) ?: filesDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
            // Limita la caché de mapas para no llenar los 16 GB del teléfono
            tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 250L * 1024 * 1024
            // Teléfono de 1 GB: menos hilos y menos teselas en memoria
            tileDownloadThreads = 2
            tileFileSystemThreads = 2
            cacheMapTileCount = 6

        }

        // Motor de dibujo de mapas sin conexión
        org.osmdroid.mapsforge.MapsForgeTileSource.createInstance(this)

        getSystemService(NotificationManager::class.java).createNotificationChannel(

            NotificationChannel(CHANNEL_RIDE, "Actividad", NotificationManager.IMPORTANCE_LOW)
        )
    }

    /** Guarda el error si la app se cierra, para mostrarlo y poder enviarlo la próxima vez que abra. */
    private fun installCrashReporter() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(filesDir, CRASH_FILE).writeText(
                    "VeloMini ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} " +
                        "(API ${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n\n" +
                        android.util.Log.getStackTraceString(error)
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val CRASH_FILE = "ultimo_error.txt"
        private var started = 0
        val uiVisible get() = started > 0


        const val CHANNEL_RIDE = "ride"
    }
}
