package mx.velomini.ride

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import mx.velomini.data.AppPrefs
import mx.velomini.data.MetricFormat

/** Un aviso del coach: se muestra en pantalla, suena y vibra. */
data class Cue(val title: String, val detail: String?, val sound: Tones.Sound, val color: Int)

/**
 * Una regla del coach: mira las métricas cada segundo y decide si avisar.
 * Para un coach con IA basta con otra implementación (por ejemplo, una que consulte un modelo
 * cuando haya señal y traduzca sus sugerencias a [Cue]) y agregarla a [Coach.rules].
 */
interface CoachRule {
    fun evaluate(m: RideMetrics, movingS: Double, now: Long): Cue? = null
    fun reset() {}
}

/** Estado del entrenamiento en curso, para la barra del paso actual. */
data class WorkoutState(
    val workout: Workout, val stepIndex: Int, val step: Workout.Step, val remainingS: Int,
    val next: Workout.Step?, val currentZone: Int?,
    /** FC (ppm) o potencia 3 s (W) actual, para pasos con rango exacto. */
    val currentValue: Int? = null,
) {
    /** -1 abajo del objetivo, 0 en objetivo, 1 arriba; null sin dato. */
    val position: Int?
        get() = if (step.hasRange) currentValue?.let { v -> if (v > step.hi!!) 1 else if (v < step.lo!!) -1 else 0 }
        else currentZone?.let { it.compareTo(step.zone).coerceIn(-1, 1) }
}

/** Motor de alertas: hidratación, comida, zona máxima, entrenamiento guiado y ruta. */
object Coach {
    private val _cues = MutableSharedFlow<Cue>(extraBufferCapacity = 4)
    val cues: SharedFlow<Cue> = _cues.asSharedFlow()

    private val _workout = MutableStateFlow<WorkoutState?>(null)
    val workout: StateFlow<WorkoutState?> = _workout.asStateFlow()

    private const val BLUE = 0xFF2979FF.toInt()
    private const val ORANGE = 0xFFFF9800.toInt()
    private const val RED = 0xFFE53935.toInt()
    private const val GREEN = 0xFF43A047.toInt()

    private val workoutRule = WorkoutRule()
    private val rules: List<CoachRule> = listOf(DrinkRule(), EatRule(), MaxZoneRule(), workoutRule, OffRouteRule())

    private var wasRecording = false

    /** Elige (o quita, con null) el entrenamiento guiado. Empieza a contar al rodar. Se recuerda. */
    fun setWorkout(w: Workout?) {
        workoutRule.start(w)
        AppPrefs.prefs.edit().putString("active_workout", w?.name).apply()
        if (w == null) _workout.value = null
    }

    /** Al abrir la app: recupera el entrenamiento elegido (el sistema pudo cerrar la app de noche). */
    fun restore() {
        val name = AppPrefs.prefs.getString("active_workout", null) ?: return
        (Workouts.LIBRARY + Workouts.custom()).firstOrNull { it.name == name }?.let { workoutRule.start(it) }
    }


    val activeWorkout get() = workoutRule.workout

    /** Lo llama el servicio una vez por segundo. */
    fun tick(ctx: Context, m: RideMetrics) {
        val recording = m.status == RideStatus.RECORDING
        if (m.status == RideStatus.IDLE) {
            if (wasRecording) rules.forEach { it.reset() } // terminó la actividad
            wasRecording = false
            _workout.value = workoutRule.preview()
            return
        }
        wasRecording = true
        if (!recording) return // en pausa no hay avisos
        val now = System.currentTimeMillis()
        for (r in rules) {
            r.evaluate(m, m.movingTimeS, now)?.let { emit(ctx, it) }
        }
        _workout.value = workoutRule.state(m)
    }

    private fun emit(ctx: Context, c: Cue) {

        runCatching { Tones.play(c.sound) }

        if (AppPrefs.prefs.getBoolean("alert_vibrate", true)) {
            // Un aviso nunca debe tumbar la app (sin permiso o sin vibrador, simplemente no vibra)
            runCatching {
                ctx.getSystemService(Vibrator::class.java)?.let { v ->
                    if (v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 120, 250), -1))
                }
            }
        }
        _cues.tryEmit(c)
    }

    // ---------- Reglas ----------

    /** Cada N minutos de rodada (tiempo en movimiento). */
    private abstract class EveryRule(private val key: String, private val minutesKey: String, private val defMin: Int) : CoachRule {
        private var lastAt = 0.0
        abstract fun cue(minutes: Int): Cue

        override fun evaluate(m: RideMetrics, movingS: Double, now: Long): Cue? {
            if (!AppPrefs.prefs.getBoolean(key, true)) return null
            val every = (AppPrefs.prefs.getString(minutesKey, null)?.toIntOrNull() ?: defMin).coerceAtLeast(5)
            if (movingS - lastAt < every * 60) return null
            lastAt = movingS
            return cue(every)
        }

        override fun reset() { lastAt = 0.0 }
    }

    private class DrinkRule : EveryRule("alert_drink", "drink_min", 20) {
        override fun cue(minutes: Int) = Cue("💧 Hidrátate", "Toma agua · cada $minutes min", Tones.Sound.DRINK, BLUE)
    }

    private class EatRule : EveryRule("alert_eat", "eat_min", 45) {
        override fun cue(minutes: Int) = Cue("🍌 Come algo", "Barrita, gel o fruta · cada $minutes min", Tones.Sound.EAT, ORANGE)
    }

    /** FC en Z5 o potencia en Z7 sostenida unos segundos. */
    private class MaxZoneRule : CoachRule {
        private var since = 0L
        private var lastCue = 0L

        override fun evaluate(m: RideMetrics, movingS: Double, now: Long): Cue? {
            if (!AppPrefs.prefs.getBoolean("alert_maxzone", true)) return null
            val hrMax = m.hr?.let { MetricFormat.hrZone(it) == MetricFormat.hrZoneCount() } == true
            val pwMax = m.power3s?.let { MetricFormat.powerZone(it) == 7 } == true
            if (!hrMax && !pwMax) { since = 0; return null }
            if (since == 0L) since = now
            if (now - since < 5000 || now - lastCue < 90_000) return null
            lastCue = now
            return if (hrMax) Cue("❤️ Zona máxima", "FC ${m.hr} ppm · ${MetricFormat.hrZoneLabel(MetricFormat.hrZoneCount())}", Tones.Sound.ZONE_MAX, RED)

            else Cue("⚡ Potencia máxima", "${m.power3s} W · Z7", Tones.Sound.ZONE_MAX, RED)
        }

        override fun reset() { since = 0; lastCue = 0 }
    }

    /** Fuera de la ruta GPX cargada en el mapa. */
    private class OffRouteRule : CoachRule {
        private var since = 0L
        private var off = false
        private var lastCue = 0L

        override fun evaluate(m: RideMetrics, movingS: Double, now: Long): Cue? {
            if (!AppPrefs.prefs.getBoolean("alert_route", true)) return null
            val d = m.offRouteM ?: return null
            if (d > 50) {
                if (since == 0L) since = now
                if (now - since > 5000 && (!off || now - lastCue > 60_000)) {
                    off = true
                    lastCue = now
                    return Cue("🗺️ Fuera de ruta", "Estás a ${d.toInt()} m de la ruta", Tones.Sound.OFF_ROUTE, RED)
                }
            } else {
                since = 0
                if (off && d < 25) {
                    off = false
                    return Cue("✅ De vuelta en la ruta", null, Tones.Sound.STEP, GREEN)
                }
            }
            return null
        }

        override fun reset() { since = 0; off = false; lastCue = 0 }
    }

    /** Entrenamiento guiado: avisa cambios de paso y si estás arriba o abajo de la zona objetivo. */
    private class WorkoutRule : CoachRule {
        var workout: Workout? = null
            private set
        private var startMoving = -1.0
        private var lastIndex = -1
        private var stepStartAt = 0L
        private var outSince = 0L
        private var outHigh = false
        private var lastCue = 0L

        fun start(w: Workout?) {
            workout = w
            startMoving = -1.0
            lastIndex = -1
        }

        private fun valueOf(w: Workout, m: RideMetrics): Int? = when (w.target) {
            Workout.Target.HR -> m.hr
            Workout.Target.POWER -> m.power3s
        }

        private fun zoneOf(w: Workout, m: RideMetrics): Int? = when (w.target) {

            Workout.Target.HR -> m.hr?.let { MetricFormat.hrZone(it) }
            Workout.Target.POWER -> m.power3s?.let { MetricFormat.powerZone(it) }
        }

        private fun indexAt(w: Workout, elapsed: Double): Pair<Int, Int> {
            var acc = 0
            w.steps.forEachIndexed { i, s ->
                if (elapsed < acc + s.durationS) return i to (acc + s.durationS - elapsed).toInt()
                acc += s.durationS
            }
            return w.steps.size to 0
        }

        /** Vista previa antes de iniciar: el primer paso completo. */
        fun preview(): WorkoutState? = workout?.let { w ->
            WorkoutState(w, 0, w.steps[0], w.steps[0].durationS, w.steps.getOrNull(1), null)
        }

        fun state(m: RideMetrics): WorkoutState? {
            val w = workout ?: return null
            if (startMoving < 0) return preview()
            val (i, rem) = indexAt(w, m.movingTimeS - startMoving)
            if (i >= w.steps.size) return null
            return WorkoutState(w, i, w.steps[i], rem, w.steps.getOrNull(i + 1), zoneOf(w, m), valueOf(w, m))
        }

        override fun evaluate(m: RideMetrics, movingS: Double, now: Long): Cue? {
            val w = workout ?: return null
            if (startMoving < 0) startMoving = movingS
            val (i, _) = indexAt(w, movingS - startMoving)
            if (i >= w.steps.size) {
                workout = null
                AppPrefs.prefs.edit().remove("active_workout").apply() // ya se hizo: no repetir en la próxima rodada
                return Cue("🏁 Entrenamiento completado", w.name, Tones.Sound.DONE, GREEN)

            }
            val step = w.steps[i]
            if (i != lastIndex) {
                lastIndex = i
                stepStartAt = now
                outSince = 0
                return Cue("Paso ${i + 1}/${w.steps.size}: ${step.label ?: w.targetText(step)}",
                    (if (step.label != null) w.targetText(step) + " · " else "") + MetricFormat.time(step.durationS.toDouble()),
                    Tones.Sound.STEP, MetricFormat.let { if (w.target == Workout.Target.HR) it.hrZoneColor(step.zone) else it.powerZoneColor(step.zone) })
            }
            if (!AppPrefs.prefs.getBoolean("alert_workout", true)) return null
            // Al cambiar de paso, la FC tarda en llegar: margen antes de corregir
            val grace = if (w.target == Workout.Target.HR) 60_000 else 20_000
            if (now - stepStartAt < grace) return null
            val z = zoneOf(w, m) ?: return null
            val v = valueOf(w, m) ?: return null
            // Con rango exacto se compara contra los ppm/W; si no, contra la zona
            val high = if (step.hasRange) v > step.hi!! else z > step.zone
            val low = if (step.hasRange) v < step.lo!! else z < step.zone
            if (!high && !low) { outSince = 0; return null }
            if (outSince == 0L || outHigh != high) { outSince = now; outHigh = high }
            val wait = if (high) 8_000 else 12_000
            if (now - outSince < wait || now - lastCue < 30_000) return null
            lastCue = now
            val now_ = if (step.hasRange) "$v ${w.target.unit}" else if (w.target == Workout.Target.HR) MetricFormat.hrZoneLabel(z) else "Z$z"
            return if (high) Cue("⬇ Baja el ritmo", "Vas en $now_ · objetivo ${w.targetText(step)}", Tones.Sound.ZONE_HIGH, RED)
            else Cue("⬆ Sube un poco", "Vas en $now_ · objetivo ${w.targetText(step)}", Tones.Sound.ZONE_LOW, BLUE)
        }

        override fun reset() {
            startMoving = -1.0
            lastIndex = -1
            outSince = 0
            lastCue = 0
        }
    }
}
