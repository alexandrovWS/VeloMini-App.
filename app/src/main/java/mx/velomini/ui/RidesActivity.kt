package mx.velomini.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import mx.velomini.data.AppPrefs
import mx.velomini.ride.Strava
import kotlin.concurrent.thread
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import mx.velomini.R
import mx.velomini.data.MetricFormat
import mx.velomini.data.RideProfile
import mx.velomini.ride.Gpx
import mx.velomini.ride.RideData
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Actividades GPX guardadas: subir a Strava, compartir o borrar. */
class RidesActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        content = findViewById(R.id.content)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun stravaHeader() {
        val btn = MaterialButton(this)
        when {
            Strava.isConnected() -> {
                btn.text = "✔ Strava: ${AppPrefs.stravaAthlete ?: "enlazado"}"
                btn.setOnClickListener {
                    AlertDialog.Builder(this).setMessage("¿Desenlazar tu cuenta de Strava?")
                        .setPositiveButton("Desenlazar") { _, _ -> Strava.disconnect(); render() }
                        .setNegativeButton("Cancelar", null).show()
                }
            }
            Strava.isConfigured() -> {
                btn.text = "Enlazar con Strava"
                btn.setOnClickListener { Strava.link(this) }
            }
            else -> return // sin credenciales integradas: queda "Subir por strava.com" en cada actividad
        }
        btn.setBackgroundColor(android.graphics.Color.parseColor("#FC4C02"))
        content.addView(btn)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun render() {
        content.removeAllViews()
        stravaHeader()
        val files = Gpx.ridesDir(this).listFiles { f -> f.extension == "gpx" || f.extension == "tcx" }
            ?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "Todavía no hay actividades."
                setTextColor(ContextCompat.getColor(context, R.color.text_dim))
            })
            return
        }
        val fmt = SimpleDateFormat("EEE d MMM · HH:mm", Locale("es", "MX"))
        for (f in files) {
            // Resumen guardado al terminar; si no hay (actividades viejas), solo fecha y tamaño
            val s = RideData.quickSummary(f)
            val profile = RideProfile.of(s?.profile) ?: if (f.extension == "tcx") RideProfile.INDOOR else RideProfile.ROAD
            val line1 = profile.title + " · " + fmt.format(Date(s?.start ?: f.lastModified()))
            val line2 = if (s != null) {
                String.format(Locale.US, "%.1f km · %s", s.distanceM / 1000, MetricFormat.time(s.movingS)) +
                    (s.avgKmh?.let { String.format(Locale.US, " · %.1f km/h", it) } ?: "") +
                    (s.avgHr?.let { " · ♥ $it" } ?: "") + (s.avgPower?.let { " · ${it} W" } ?: "")
            } else "${f.length() / 1024} KB"
            content.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 14, 16, 14)
                setBackgroundColor(ContextCompat.getColor(context, R.color.field_bg))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 6, 0, 6) }
                addView(TextView(context).apply {
                    text = line1.replaceFirstChar { it.uppercase() }
                    textSize = 16f
                    setTextColor(ContextCompat.getColor(context, R.color.text))
                    setCompoundDrawablesRelativeWithIntrinsicBounds(profile.icon, 0, 0, 0)
                    compoundDrawableTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent))
                    compoundDrawablePadding = 12
                })
                addView(TextView(context).apply {
                    text = line2
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(context, R.color.text_dim))
                })
                setOnClickListener {
                    startActivity(Intent(this@RidesActivity, ActivityDetailActivity::class.java)
                        .putExtra(ActivityDetailActivity.EXTRA_FILE, f.absolutePath))
                }
                setOnLongClickListener { RideActions.confirmDelete(this@RidesActivity, f) { render() }; true }
            })
        }
    }
}
