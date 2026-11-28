package mx.velomini.ui

import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mx.velomini.R
import mx.velomini.data.OfflineMaps
import kotlin.concurrent.thread

/** Descargar, importar y borrar mapas para rodar sin señal. */
class OfflineMapsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout

    private val importMap = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        Toast.makeText(this, "Copiando mapa…", Toast.LENGTH_SHORT).show()
        thread {
            val msg = try {
                "Mapa importado: ${OfflineMaps.import(this, uri).name}"
            } catch (e: Exception) {
                "No se pudo importar: ${e.message}"
            }
            runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); render() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        content = findViewById(R.id.content)
        // Mientras haya descargas, refresca el progreso cada segundo
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    render()
                    delay(1000)
                }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun render() {
        content.removeAllViews()
        text(
            "Se descargan una sola vez (mejor con Wi-Fi). En ruta el mapa se dibuja en el teléfono: " +
                "funciona sin señal y no gasta datos. Libre: ${OfflineMaps.freeMb(this)} MB.", dim = true
        )

        // Tu zona según la última posición (GPS o aproximada)
        val m = mx.velomini.ride.RideEngine.metrics.value
        val zone = if (m.lat != null && m.lon != null) {
            val lat = m.lat; val lon = m.lon
            when {
                OfflineMaps.covers(this, lat, lon) -> "✔ Ya tienes el mapa de tu zona: puedes rodar sin señal."
                OfflineMaps.downloading() -> "⬇ Descargando el mapa de tu zona…"
                else -> OfflineMaps.regionFor(lat, lon)?.let { r ->
                    "Tu zona: ${r.name} (${r.sizeMb} MB). " +
                        if (mx.velomini.data.AppPrefs.autoMap) "Se descargará solo cuando estés con Wi-Fi." else "Tócalo abajo para descargarlo."
                } ?: "No hay mapa automático para tu zona: importa un archivo .map."
            }
        } else "Esperando tu ubicación para saber qué mapa descargar…"
        header("Tu zona")
        text(zone)

        header("En el teléfono")

        val files = OfflineMaps.files(this)
        if (files.isEmpty()) text("Ninguno todavía: el mapa usa internet.", dim = true)
        for (f in files) {
            row(f.nameWithoutExtension, "${f.length() / 1048576} MB · toca para borrar") {
                AlertDialog.Builder(this).setMessage("¿Borrar el mapa ${f.nameWithoutExtension}?")
                    .setPositiveButton("Borrar") { _, _ -> f.delete(); render() }
                    .setNegativeButton("Cancelar", null).show()
            }
        }

        header("Descargar")
        for (r in OfflineMaps.REGIONS) {
            val installed = OfflineMaps.installed(this, r)
            val status = when {
                OfflineMaps.installing == r.id -> "Instalando…"
                installed -> "✔ Descargado"
                else -> when (val p = OfflineMaps.progress(this, r)) {
                    is OfflineMaps.Progress.Running -> "Descargando ${p.pct}% (${p.doneMb} de ${r.sizeMb} MB) · toca para cancelar"
                    OfflineMaps.Progress.Installing -> "Instalando…"
                    is OfflineMaps.Progress.Failed -> "⚠ ${p.reason}"
                    OfflineMaps.Progress.None -> "${r.sizeMb} MB · toca para descargar"
                }
            }
            row(r.name, status) {
                when {
                    installed || OfflineMaps.installing == r.id -> Unit
                    OfflineMaps.progress(this, r) is OfflineMaps.Progress.Running -> {
                        OfflineMaps.cancel(this, r); render()
                    }
                    else -> confirmDownload(r)
                }
            }
        }

        content.addView(MaterialButton(this).apply {
            text = "Importar archivo .map (otra región)"
            setOnClickListener { importMap.launch(arrayOf("*/*")) }
        })
        text(
            "Otras regiones: descarga un .map de Mapsforge (download.mapsforge.org, extract.bbbike.org) " +
                "y ábrelo aquí. Datos © colaboradores de OpenStreetMap (ODbL).", dim = true
        )
    }

    private fun confirmDownload(r: OfflineMaps.Region) {
        if (OfflineMaps.freeMb(this) < r.sizeMb * 1.2) {
            Toast.makeText(this, "No hay espacio: se necesitan ~${r.sizeMb} MB libres", Toast.LENGTH_LONG).show()
            return
        }
        val big = r.sizeMb > 50
        AlertDialog.Builder(this)
            .setTitle(r.name)
            .setMessage(
                "Tamaño: ${r.sizeMb} MB." + if (big) "\nSe descargará solo con Wi-Fi para no gastar tus datos." else ""
            )
            .setPositiveButton("Descargar") { _, _ ->
                OfflineMaps.start(this, r, wifiOnly = big)
                Toast.makeText(this, "Descargando… puedes salir, sigue en segundo plano", Toast.LENGTH_LONG).show()
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun header(t: String) {
        content.addView(TextView(this).apply {
            text = t
            setTextColor(ContextCompat.getColor(context, R.color.accent))
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 24, 0, 8)
        })
    }

    private fun text(t: String, dim: Boolean = false) {
        content.addView(TextView(this).apply {
            text = t
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, if (dim) R.color.text_dim else R.color.text))
        })
    }

    private fun row(title: String, sub: String, onClick: () -> Unit) {
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(ContextCompat.getColor(context, R.color.field_bg))
            addView(TextView(context).apply { text = title; textSize = 17f; setTextColor(ContextCompat.getColor(context, R.color.text)) })
            addView(TextView(context).apply { text = sub; textSize = 14f; setTextColor(ContextCompat.getColor(context, R.color.text_dim)) })
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 6, 0, 6) }
            setOnClickListener { onClick() }
            visibility = View.VISIBLE
        })
    }
}
