package mx.velomini.ui

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import mx.velomini.data.MetricFormat
import mx.velomini.ride.Coach
import mx.velomini.ride.Workout
import mx.velomini.ride.Workouts

/** Elegir, escribir o quitar el entrenamiento guiado. */
object WorkoutPicker {
    fun show(a: Activity, onChosen: () -> Unit = {}) {
        val all = Workouts.LIBRARY + Workouts.custom()
        val labels = all.map { "${it.name}  ·  ${it.target.label} · ${MetricFormat.time(it.totalS.toDouble())}" }.toMutableList()
        labels += "✏️ Escribir mi entrenamiento…"
        val active = Coach.activeWorkout
        if (active != null) labels += "✖ Quitar \"${active.name}\""
        AlertDialog.Builder(a)
            .setTitle("Entrenamiento guiado")
            .setItems(labels.toTypedArray()) { _, i ->
                when {
                    i < all.size -> {
                        Coach.setWorkout(all[i])
                        Toast.makeText(a, "${all[i].name}: empieza al iniciar la actividad", Toast.LENGTH_LONG).show()
                        onChosen()
                    }
                    i == all.size -> write(a, onChosen)
                    else -> Coach.setWorkout(null)
                }
            }
            .show()
    }

    private fun write(a: Activity, onChosen: () -> Unit) {
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val name = EditText(a).apply { hint = "Nombre (ej. Cuestas martes)"; inputType = InputType.TYPE_CLASS_TEXT }
        val text = EditText(a).apply {
            hint = "10m Z1, 4x(4m Z5, 3m Z2), 10m Z1"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val hr = RadioButton(a).apply { this.text = "Zonas de FC"; id = 1 }
        val pw = RadioButton(a).apply { this.text = "Zonas de potencia"; id = 2 }
        val target = RadioGroup(a).apply { orientation = RadioGroup.HORIZONTAL; addView(hr); addView(pw); check(1) }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(name); addView(text); addView(target)
            addView(TextView(a).apply { this.text = "Duraciones: 30s, 5m, 4m30s, 1h · Repetir: 3x( … )" })
        }
        AlertDialog.Builder(a)
            .setTitle("Mi entrenamiento")
            .setView(box)
            .setPositiveButton("Guardar y usar") { _, _ ->
                try {
                    val w = Workouts.parse(
                        name.text.toString().ifBlank { "Mi entrenamiento" },
                        if (target.checkedRadioButtonId == 2) Workout.Target.POWER else Workout.Target.HR,
                        text.text.toString(),
                    )
                    Workouts.saveCustom(w)
                    Coach.setWorkout(w)
                    Toast.makeText(a, "${w.name} · ${w.steps.size} pasos · ${MetricFormat.time(w.totalS.toDouble())}", Toast.LENGTH_LONG).show()
                    onChosen()
                } catch (e: IllegalArgumentException) {
                    Toast.makeText(a, e.message, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
