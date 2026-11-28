package mx.velomini.ride

import android.content.Context
import android.content.Intent
import mx.velomini.BuildConfig

import android.net.Uri
import mx.velomini.data.AppPrefs
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Subida directa a Strava con su API oficial (OAuth2 + /uploads).
 * El ciclista crea su propia "app" gratis en strava.com/settings/api y pega aquí
 * Client ID y Client Secret (dominio de callback: localhost).
 * Todas las llamadas son bloqueantes: usarlas desde un hilo de fondo.
 */
object Strava {
    const val REDIRECT = "velomini://localhost/strava"
    private const val API = "https://www.strava.com"

    /** Credenciales integradas en el APK (local.properties); los campos de Ajustes quedan solo como respaldo. */
    private val clientId get() = BuildConfig.STRAVA_CLIENT_ID.ifEmpty { AppPrefs.stravaClientId }
    private val clientSecret get() = BuildConfig.STRAVA_CLIENT_SECRET.ifEmpty { AppPrefs.stravaClientSecret }

    /** true si el APK ya trae las credenciales: el usuario solo toca "Enlazar con Strava". */
    val builtIn get() = BuildConfig.STRAVA_CLIENT_ID.isNotEmpty() && BuildConfig.STRAVA_CLIENT_SECRET.isNotEmpty()

    fun isConfigured() = clientId.isNotEmpty() && clientSecret.isNotEmpty()

    /**
     * Plan B sin enlazar: copia la actividad a Descargas/VeloMini y abre strava.com/upload,
     * donde solo hay que elegir el archivo. Devuelve false si no se pudo copiar (Android < 10).
     */
    fun uploadViaWeb(ctx: Context, file: File): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(android.provider.MediaStore.Downloads.MIME_TYPE, if (file.extension == "tcx") "application/vnd.garmin.tcx+xml" else "application/gpx+xml")
            put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/VeloMini")
        }
        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.strava.com/upload/select")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: android.content.ActivityNotFoundException) {
            false // sin navegador: el archivo ya quedó en Descargas/VeloMini
        }

    }

    fun isConnected() = AppPrefs.stravaRefreshToken != null

    fun authorizeIntent(): Intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse(
            "$API/oauth/mobile/authorize?client_id=${clientId}" +
                "&redirect_uri=${enc(REDIRECT)}&response_type=code&approval_prompt=auto&scope=activity:write,read"
        )
    )

    /**
     * Navegadores con motor propio y moderno. El navegador de fábrica de Android 8.x usa un
     * WebView de 2020 donde el botón "Log In" de Strava ya no funciona.
     */
    private val MODERN_BROWSERS = listOf(
        "org.mozilla.firefox", "org.mozilla.fenix", "com.android.chrome", "com.brave.browser",
        "com.microsoft.emmx", "com.opera.browser", "com.sec.android.app.sbrowser", "com.kiwibrowser.browser",
    )

    fun modernBrowser(ctx: Context): String? = MODERN_BROWSERS.firstOrNull { pkg ->
        try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }
    }

    /** "Enlazar con Strava": abre la autorización en un navegador moderno o ofrece instalar Firefox. */
    fun link(activity: android.app.Activity) {
        val browser = modernBrowser(activity)
        if (browser != null) {
            activity.startActivity(authorizeIntent().setPackage(browser))
            return
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle("Falta un navegador moderno")
            .setMessage(
                "El navegador de fábrica de este equipo es de 2020 y Strava ya no deja iniciar sesión en él.\n\n" +
                    "Instala Firefox (gratis, una sola vez). Después toca \"Enlazar con Strava\" otra vez y ya podrás autorizar aquí mismo."
            )
            .setPositiveButton("Instalar Firefox") { _, _ ->
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=org.mozilla.firefox")))
                } catch (e: android.content.ActivityNotFoundException) {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=org.mozilla.firefox")))
                }
            }
            .setNeutralButton("Intentar igual") { _, _ -> activity.startActivity(authorizeIntent()) }
            .setNegativeButton("Cancelar", null)
            .show()
    }


    /** Canjea el código de autorización; devuelve el nombre del atleta. */
    fun exchangeCode(code: String): String {
        val json = postForm(
            "$API/oauth/token",
            mapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "code" to code,
                "grant_type" to "authorization_code",
            )
        )
        saveTokens(json)
        val athlete = json.optJSONObject("athlete")
        val name = listOfNotNull(athlete?.optString("firstname"), athlete?.optString("lastname"))
            .filter { it.isNotBlank() }.joinToString(" ").ifEmpty { "atleta" }
        AppPrefs.stravaAthlete = name
        return name
    }

    fun disconnect() {
        AppPrefs.stravaAccessToken = null
        AppPrefs.stravaRefreshToken = null
        AppPrefs.stravaExpiresAt = 0
        AppPrefs.stravaAthlete = null
    }

    /** Sube un GPX y espera unos segundos a que Strava lo procese. Devuelve un mensaje para el usuario. */
    fun upload(file: File): String = try {
        val token = validToken()
        val boundary = "----VeloMini${System.currentTimeMillis()}"
        val conn = (URL("$API/api/v3/uploads").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 60000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        DataOutputStream(conn.outputStream).use { out ->
            fun field(name: String, value: String) {
                out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n")
                out.write(value.toByteArray())
                out.writeBytes("\r\n")
            }
            val tcx = file.extension == "tcx"
            field("data_type", if (tcx) "tcx" else "gpx")
            field("external_id", file.name)
            field("name", if (tcx) "Rodillo VeloMini" else "Rodada VeloMini")
            if (tcx) field("trainer", "1")
            out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n")
            out.writeBytes("Content-Type: ${if (tcx) "application/vnd.garmin.tcx+xml" else "application/gpx+xml"}\r\n\r\n")

            file.inputStream().use { it.copyTo(out) }
            out.writeBytes("\r\n--$boundary--\r\n")
        }
        val res = readJson(conn)
        var status = res.optString("status")
        val id = res.optLong("id")
        // Strava procesa en segundo plano: preguntamos unas veces
        repeat(6) {
            if (id == 0L) return@repeat
            Thread.sleep(2500)
            val st = get("$API/api/v3/uploads/$id", token)
            if (!st.isNull("error")) return "error: ${st.optString("error")}"
            status = st.optString("status")
            if (!st.isNull("activity_id")) {
                val id = st.optLong("activity_id")
                val type = runCatching { applyProfile(token, id, file) }.getOrNull()
                return "¡Subida a Strava!" + (type?.let { " Como $it." } ?: "")
            }
        }
        "enviada ($status)"
    } catch (e: Exception) {
        "no se pudo subir (${e.message})"
    }

    /**
     * Pone el deporte y nombre según el tipo de actividad (Montaña, Gravel, E-bike, Rodillo…),
     * porque el GPX/TCX solo dice "ciclismo". Devuelve el nombre del tipo aplicado.
     */
    private fun applyProfile(token: String, id: Long, file: File): String? {
        val s = RideData.quickSummary(file) ?: return null
        val p = mx.velomini.data.RideProfile.of(s.profile) ?: return null
        val conn = (URL("$API/api/v3/activities/$id").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        val params = mapOf(
            "sport_type" to p.stravaSport,
            "name" to p.title,
            "trainer" to p.indoor.toString(),
            "commute" to p.commute.toString(),
        )
        conn.outputStream.use { it.write(params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }.toByteArray()) }
        readJson(conn)
        return p.label
    }

    // ---------- Internos ----------


    private fun validToken(): String {
        val access = AppPrefs.stravaAccessToken
        if (access != null && AppPrefs.stravaExpiresAt > System.currentTimeMillis() / 1000 + 120) return access
        val refresh = AppPrefs.stravaRefreshToken ?: error("conecta tu cuenta de Strava")
        val json = postForm(
            "$API/oauth/token",
            mapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "refresh_token" to refresh,
                "grant_type" to "refresh_token",
            )
        )
        saveTokens(json)
        return AppPrefs.stravaAccessToken!!
    }

    private fun saveTokens(json: JSONObject) {
        AppPrefs.stravaAccessToken = json.getString("access_token")
        AppPrefs.stravaRefreshToken = json.getString("refresh_token")
        AppPrefs.stravaExpiresAt = json.getLong("expires_at")
    }

    private fun postForm(url: String, params: Map<String, String>): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        conn.outputStream.use { it.write(params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }.toByteArray()) }
        return readJson(conn)
    }

    private fun get(url: String, token: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $token")
        }
        return readJson(conn)
    }

    private fun readJson(conn: HttpURLConnection): JSONObject {
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val msg = try { JSONObject(body).optString("message", body) } catch (e: Exception) { body }
            error("HTTP $code $msg".take(160))
        }
        return JSONObject(body)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
