package mx.velomini.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import mx.velomini.data.AppPrefs
import mx.velomini.data.MetricFormat
import mx.velomini.ride.Coach
import mx.velomini.ride.Workout
import mx.velomini.ride.Workouts

/**
 * Importa por enlace (desde la Mac, un QR o un mensaje), siempre con confirmación:
 *   velomini://workout?name=VO2max&target=hr&steps=70m 126-135 calentamiento, 10x(1m 164-184 fuerte, 1m 97-116 suave)
 *   velomini://zones?max=197&hr=117,138,157,177
 */
class ImportActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data ?: return finish()
        when (uri.host) {
            "workout" -> {
                val w = try {
                    Workouts.parse(
                        uri.getQueryParameter("name") ?: "Entrenamiento",
                        if (uri.getQueryParameter("target") == "power") Workout.Target.POWER else Workout.Target.HR,
                        uri.getQueryParameter("steps") ?: "",
                    )
                } catch (e: IllegalArgumentException) {
                    Toast.makeText(this, "Entrenamiento no válido: ${e.message}", Toast.LENGTH_LONG).show()
                    return finish()
                }
                confirm("Importar entrenamiento", "${w.name}\n${w.text}\n\n${w.steps.size} pasos · ${MetricFormat.time(w.totalS.toDouble())}") {
                    Workouts.saveCustom(w)
                    Coach.setWorkout(w)
                    "${w.name} listo: empieza al iniciar la actividad"
                }
            }
            "zones" -> {
                val max = uri.getQueryParameter("max")?.toIntOrNull()
                val hr = uri.getQueryParameter("hr")
                confirm("Importar zonas de FC", "FC máxima: ${max ?: "sin cambio"}\nLímites: ${hr ?: "sin cambio"} ppm") {
                    AppPrefs.prefs.edit().apply {
                        if (max != null) putString("max_hr", max.toString())
                        if (hr != null) putString("hr_zones", hr)
                    }.apply()
                    "Zonas guardadas: ${MetricFormat.hrZoneCount()} zonas"
                }
            }
            else -> finish()
        }
    }

    private fun confirm(title: String, msg: String, apply: () -> String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("Guardar") { _, _ -> Toast.makeText(this, apply(), Toast.LENGTH_LONG).show() }
            .setNegativeButton("Cancelar", null)
            .setOnDismissListener { finish() }
            .show()
    }
}
