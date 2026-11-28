package mx.velomini.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Mapas vectoriales Mapsforge (.map) para rodar sin señal. Se bajan una vez con Wi-Fi
 * y el mapa los dibuja en el teléfono, a cualquier zoom, sin usar datos.
 * Datos © colaboradores de OpenStreetMap (ODbL).
 */
object OfflineMaps {
    /** [box] = latMin, lonMin, latMax, lonMax de lo que cubre el mapa. */
    class Region(val id: String, val name: String, val url: String, val sizeMb: Int, val zipped: Boolean, val box: DoubleArray) {
        fun contains(lat: Double, lon: Double) = lat in box[0]..box[2] && lon in box[1]..box[3]
    }

    val REGIONS = listOf(
        Region("cdmx", "Ciudad de México y alrededores", "https://download.bbbike.org/osm/bbbike/MexicoCity/MexicoCity.osm.mapsforge-osm.zip", 9, true,
            doubleArrayOf(19.3095, -99.2708, 19.5329, -98.9714)),
        Region("mexico", "México completo", "https://download.mapsforge.org/maps/v5/north-america/mexico.map", 720, false,
            doubleArrayOf(14.3, -118.6, 32.8, -86.5)),
    )

    /** El mapa más pequeño que cubre ese punto (o null si no hay uno para esa zona). */
    fun regionFor(lat: Double, lon: Double) = REGIONS.filter { it.contains(lat, lon) }.minByOrNull { it.sizeMb }

    /** Área que cubre un .map, leída de su encabezado (sin abrir todo el archivo). */
    fun bounds(f: File): DoubleArray? = try {
        java.io.RandomAccessFile(f, "r").use { r ->
            val b = ByteArray(60)
            r.readFully(b)
            if (String(b, 0, 20, Charsets.US_ASCII) != "mapsforge binary OSM") null
            else java.nio.ByteBuffer.wrap(b, 44, 16).let { bb -> DoubleArray(4) { bb.int / 1e6 } }
        }
    } catch (e: Exception) {
        null
    }

    fun covers(ctx: Context, lat: Double, lon: Double) =
        files(ctx).any { f -> bounds(f)?.let { lat in it[0]..it[2] && lon in it[1]..it[3] } == true }

    fun downloading() = REGIONS.any { AppPrefs.prefs.contains("map_dl_${it.id}") } || installing != null

    /** Termina de instalar descargas que acabaron mientras la pantalla de Mapas estaba cerrada. */
    fun pollPending(ctx: Context) {
        for (r in REGIONS) if (AppPrefs.prefs.contains("map_dl_${r.id}")) progress(ctx, r)
    }

    /**
     * Descarga automática: con Wi-Fi (red no medida) y sin mapa que cubra dónde estás,
     * baja el mapa más pequeño de tu zona. Devuelve la región que empezó a bajar, o null.
     */
    fun autoCheck(ctx: Context, lat: Double, lon: Double): Region? {
        if (!AppPrefs.autoMap || downloading() || covers(ctx, lat, lon)) return null
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        if (cm.activeNetwork == null || cm.isActiveNetworkMetered) return null
        val r = regionFor(lat, lon) ?: return null
        if (installed(ctx, r) || freeMb(ctx) < r.sizeMb * 1.2) return null
        start(ctx, r, wifiOnly = true)
        return r
    }


    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "maps").apply { mkdirs() }

    fun files(ctx: Context): List<File> = dir(ctx).listFiles { f -> f.extension == "map" && f.length() > 0 }?.sortedBy { it.name }.orEmpty()

    fun installed(ctx: Context, r: Region) = File(dir(ctx), "${r.id}.map").exists()

    fun freeMb(ctx: Context) = StatFs(dir(ctx).path).availableBytes / (1024 * 1024)

    // ---------- Descargas (DownloadManager: aguanta archivos grandes, reintenta y avisa) ----------

    private fun dm(ctx: Context) = ctx.getSystemService(DownloadManager::class.java)

    fun start(ctx: Context, r: Region, wifiOnly: Boolean): Long {
        val tmp = "${r.id}.${if (r.zipped) "zip" else "part"}"
        File(ctx.getExternalFilesDir("maps_tmp"), tmp).delete()
        val req = DownloadManager.Request(Uri.parse(r.url))
            .setTitle("Mapa: ${r.name}")
            .setDescription("VeloMini · mapa sin conexión")
            .setDestinationInExternalFilesDir(ctx, "maps_tmp", tmp)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedNetworkTypes(
                if (wifiOnly) DownloadManager.Request.NETWORK_WIFI
                else DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE
            )
        val id = dm(ctx).enqueue(req)
        AppPrefs.prefs.edit().putLong("map_dl_${r.id}", id).apply()
        return id
    }

    fun cancel(ctx: Context, r: Region) {
        val id = AppPrefs.prefs.getLong("map_dl_${r.id}", -1)
        if (id >= 0) dm(ctx).remove(id)
        AppPrefs.prefs.edit().remove("map_dl_${r.id}").apply()
    }

    sealed class Progress {
        object None : Progress()
        data class Running(val pct: Int, val doneMb: Long) : Progress()
        object Installing : Progress()
        data class Failed(val reason: String) : Progress()
    }

    /** Estado de la descarga; si ya terminó, la instala (descomprime/mueve) y la quita de la lista. */
    fun progress(ctx: Context, r: Region): Progress {
        val id = AppPrefs.prefs.getLong("map_dl_${r.id}", -1)
        if (id < 0) return Progress.None
        dm(ctx).query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) {
                AppPrefs.prefs.edit().remove("map_dl_${r.id}").apply()
                return Progress.None
            }
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    AppPrefs.prefs.edit().remove("map_dl_${r.id}").apply()
                    installing = r.id
                    Thread { install(ctx, r) }.start()

                    Progress.Installing
                }
                DownloadManager.STATUS_FAILED -> {
                    AppPrefs.prefs.edit().remove("map_dl_${r.id}").apply()
                    dm(ctx).remove(id)
                    Progress.Failed("La descarga falló; revisa el Wi-Fi y vuelve a intentar")
                }
                DownloadManager.STATUS_PAUSED -> Progress.Running(pct(done, total), done / 1048576)
                else -> Progress.Running(pct(done, total), done / 1048576)
            }
        }
    }

    private fun pct(done: Long, total: Long) = if (total > 0) (done * 100 / total).toInt() else 0

    @Volatile var installing: String? = null
        private set

    private fun install(ctx: Context, r: Region) {
        installing = r.id
        try {
            val tmpDir = ctx.getExternalFilesDir("maps_tmp")
            val target = File(dir(ctx), "${r.id}.map")
            if (r.zipped) {
                val zip = File(tmpDir, "${r.id}.zip")
                ZipInputStream(zip.inputStream().buffered()).use { zin ->
                    var e = zin.nextEntry
                    while (e != null) {
                        if (e.name.endsWith(".map")) {
                            val part = File(dir(ctx), "${r.id}.map.part")
                            part.outputStream().use { zin.copyTo(it) }
                            part.renameTo(target)
                            break
                        }
                        e = zin.nextEntry
                    }
                }
                zip.delete()
            } else {
                File(tmpDir, "${r.id}.part").renameTo(target)
            }
        } finally {
            installing = null
        }
    }

    /** Copia un .map elegido por el usuario (OpenAndroMaps, BBBike extract, etc.). */
    fun import(ctx: Context, uri: Uri): File {
        var name = "importado.map"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        if (!name.endsWith(".map")) error("Elige un archivo .map de Mapsforge")
        val target = File(dir(ctx), name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        ctx.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }
}
