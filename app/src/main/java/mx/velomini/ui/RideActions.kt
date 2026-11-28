package mx.velomini.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import mx.velomini.ride.RideData
import mx.velomini.ride.Strava
import java.io.File
import kotlin.concurrent.thread

/** Acciones sobre una actividad guardada, compartidas por la lista y el detalle. */
object RideActions {
    fun uploadToStrava(a: Activity, f: File) {
        if (!Strava.isConnected()) {
            if (Strava.isConfigured()) {
                Toast.makeText(a, "Enlaza tu cuenta y vuelve a tocar Subir", Toast.LENGTH_LONG).show()
                Strava.link(a)
            } else uploadViaWeb(a, f)
            return
        }
        Toast.makeText(a, "Subiendo a Strava…", Toast.LENGTH_SHORT).show()
        thread {
            val msg = Strava.upload(f)
            a.runOnUiThread { if (!a.isFinishing) AlertDialog.Builder(a).setTitle("Strava").setMessage(msg).setPositiveButton("OK", null).show() }
        }
    }

    fun uploadViaWeb(a: Activity, f: File) {
        if (Strava.uploadViaWeb(a, f)) {
            Toast.makeText(a, "Guardado en Descargas/VeloMini: elígelo en la página de Strava", Toast.LENGTH_LONG).show()
        } else share(a, f)
    }

    fun share(a: Activity, f: File) {
        val uri = FileProvider.getUriForFile(a, "${a.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (f.extension == "tcx") "application/vnd.garmin.tcx+xml" else "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        a.startActivity(Intent.createChooser(send, "Compartir actividad"))
    }

    fun confirmDelete(a: Activity, f: File, onDeleted: () -> Unit) {
        AlertDialog.Builder(a)
            .setMessage("¿Borrar esta actividad?")
            .setPositiveButton("Borrar") { _, _ ->
                f.delete()
                RideData.summaryFile(f).delete()
                onDeleted()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
