package mx.velomini.data

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import mx.velomini.sensors.SensorType
import org.json.JSONArray
import org.json.JSONObject

data class SavedSensor(val address: String, val name: String, val types: Set<SensorType>)

object AppPrefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = PreferenceManager.getDefaultSharedPreferences(ctx)
    }

    val prefs: SharedPreferences get() = sp

    private fun int(key: String, def: Int) =
 sp.getString(key, null)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: def

    val wheelCircumferenceM get() = int("wheel_mm", 2105) / 1000.0
    val ftp get() = int("ftp", 200)
    /** "116,125,135,148,155,163" → límites de Z1..Z5c en ppm; 4 a 6 valores crecientes. */
    val hrZoneLimits: List<Int>?
        get() = sp.getString("hr_zones", null)
            ?.split(',', ' ', ';')?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.size in 4..6 && it.zipWithNext().all { (a, b) -> a < b } }

    val maxHr get() = int("max_hr", 190)
    val weightKg get() = int("weight", 70)
    val autoPause get() = sp.getBoolean("autopause", true)
    val autoPauseDelayS get() = sp.getString("autopause_delay", "6")?.toDoubleOrNull() ?: 6.0

    val volumeKeys get() = sp.getBoolean("volume_keys", true)
    /** Atenuar la pantalla al rodar tras 20 s sin tocarla (se ilumina con cada aviso). */
    val autoDim get() = sp.getBoolean("auto_dim", true)

    val demoMode get() = sp.getBoolean("demo", false)
    val darkMap get() = sp.getBoolean("dark_map", false)
    /** Con Wi-Fi, descargar solo el mapa de la zona donde estás. */
    val autoMap get() = sp.getBoolean("auto_map", true)

    /** Rodillo / interior: sin GPS, velocidad por sensor, rodillo inteligente o potencia. */
    var indoor: Boolean
        get() = profile.indoor
        set(v) { profile = if (v) RideProfile.INDOOR else RideProfile.ROAD }

    /** Tipo de actividad elegido al tocar Rodar (el último se recuerda). */
    var profile: RideProfile
        get() = RideProfile.of(sp.getString("profile", null))
            ?: if (sp.getBoolean("indoor", false)) RideProfile.INDOOR else RideProfile.ROAD
        set(v) = sp.edit().putString("profile", v.name).apply()



    // Apariencia
    val lightTheme get() = sp.getString("theme", "dark") == "light"
    val accentColor get() = sp.getString("accent", "#FF6D00") ?: "#FF6D00"
    val zoneColors get() = sp.getBoolean("zone_colors", true)
    val showMap get() = sp.getBoolean("show_map", true)
    val showMusic get() = sp.getBoolean("show_music", true)

    /** Cambia cuando algo de la apariencia cambia, para redibujar la pantalla principal. */
    val appearanceKey get() = listOf(lightTheme, accentColor, zoneColors, showMap, showMusic, darkMap).toString()

    /** Línea pequeña con la canción del teléfono principal mientras ruedas. */
    val showSongBar get() = sp.getBoolean("song_bar", true)

    // Control remoto de música por Bluetooth hacia el teléfono principal

    var musicRemote: Boolean
        get() = sp.getBoolean("music_remote", false)
        set(v) = sp.edit().putBoolean("music_remote", v).apply()
    var musicRemoteHost: String?
        get() = sp.getString("music_remote_host", null)
        set(v) = sp.edit().putString("music_remote_host", v).apply()

    /** Usar la ubicación del iPhone cuando la app VeloMini para iPhone la manda. */
    val phoneGps get() = sp.getBoolean("phone_gps", true)

    // Strava

    val stravaClientId get() = sp.getString("strava_client_id", "")?.trim().orEmpty()
    val stravaClientSecret get() = sp.getString("strava_client_secret", "")?.trim().orEmpty()
    val stravaAutoUpload get() = sp.getBoolean("strava_auto", true)

    var stravaAccessToken: String?
        get() = sp.getString("strava_access", null)
        set(v) = sp.edit().putString("strava_access", v).apply()
    var stravaRefreshToken: String?
        get() = sp.getString("strava_refresh", null)
        set(v) = sp.edit().putString("strava_refresh", v).apply()
    var stravaExpiresAt: Long
        get() = sp.getLong("strava_expires", 0L)
        set(v) = sp.edit().putLong("strava_expires", v).apply()
    var stravaAthlete: String?
        get() = sp.getString("strava_athlete", null)
        set(v) = sp.edit().putString("strava_athlete", v).apply()

    /** Como un Garmin recién sacado de la caja: poco y grande; el resto lo agrega el usuario. */
    val defaultPages: List<List<Metric>> = listOf(
        listOf(Metric.SPEED, Metric.DISTANCE, Metric.MOVING_TIME),
        listOf(Metric.HR, Metric.CADENCE, Metric.POWER_3S, Metric.AVG_SPEED),
    )


    /** Pantallas de datos configurables: lista de páginas, cada una con sus campos. */
    var pages: List<List<Metric>>
        get() = try {
            val arr = JSONArray(sp.getString("pages", null) ?: "[]")
            List(arr.length()) { i ->
                val page = arr.getJSONArray(i)
                List(page.length()) { j -> Metric.valueOf(page.getString(j)) }
            }.filter { it.isNotEmpty() }.ifEmpty { defaultPages }
        } catch (e: Exception) {
            defaultPages
        }
        set(value) {
            val arr = JSONArray(value.map { page -> JSONArray(page.map { it.name }) })
            sp.edit().putString("pages", arr.toString()).apply()
        }

    var sensors: List<SavedSensor>
        get() = try {
            val arr = JSONArray(sp.getString("sensors", "[]"))
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val types = o.getJSONArray("types")
                SavedSensor(
                    o.getString("address"), o.getString("name"),
                    List(types.length()) { SensorType.valueOf(types.getString(it)) }.toSet()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
        set(value) {
            val arr = JSONArray(value.map {
                JSONObject().put("address", it.address).put("name", it.name)
                    .put("types", JSONArray(it.types.map { t -> t.name }))
            })
            sp.edit().putString("sensors", arr.toString()).apply()
        }
}
