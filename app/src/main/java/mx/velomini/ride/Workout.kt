package mx.velomini.ride

import mx.velomini.data.AppPrefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Entrenamiento por zonas o por rangos exactos. Se escribe en texto corto, por ejemplo:
 *   "10m Z1, 4x(4m Z5, 3m Z2), 10m Z1"
 *   "70m 126-135 calentamiento, 10x(1m 164-184 fuerte, 1m 97-116 suave)"   (ppm o W)
 * Duraciones: 30s, 5m, 4m30s, 1h. [target] dice si es frecuencia cardiaca o potencia.
 */
data class Workout(val name: String, val target: Target, val text: String, val steps: List<Step>) {
    enum class Target(val label: String, val unit: String) { HR("FC", "ppm"), POWER("Potencia", "W") }

    /** [lo]-[hi] = rango exacto (ppm o W); si son null se usa la [zone]. [zone] siempre da el color. */
    data class Step(val durationS: Int, val zone: Int, val lo: Int? = null, val hi: Int? = null, val label: String? = null) {
        val hasRange get() = lo != null && hi != null
    }

    /** "Z2" o "126-135 ppm". */
    fun targetText(s: Step) = if (s.hasRange) "${s.lo}-${s.hi} ${target.unit}"
        else if (target == Target.HR) mx.velomini.data.MetricFormat.hrZoneLabel(s.zone) else "Z${s.zone}"


    val totalS get() = steps.sumOf { it.durationS }
}

object Workouts {
    /** Biblioteca básica; los propios se guardan en Ajustes. */
    val LIBRARY: List<Workout> by lazy {
        listOf(
            parse("Fondo Z2 · 1 h", Workout.Target.HR, "10m Z1, 45m Z2, 5m Z1"),
            parse("Recuperación · 30 min", Workout.Target.HR, "30m Z1"),
            parse("Tempo 2×20", Workout.Target.POWER, "15m Z2, 2x(20m Z3, 5m Z2), 10m Z1"),
            parse("Sweet spot 3×10", Workout.Target.POWER, "15m Z2, 3x(10m Z4, 5m Z2), 10m Z1"),
            parse("VO2 máx 4×4", Workout.Target.POWER, "15m Z2, 4x(4m Z5, 4m Z2), 10m Z1"),
            parse("Sprints 6×30 s", Workout.Target.POWER, "15m Z2, 6x(30s Z7, 4m30s Z1), 10m Z1"),
        )
    }

    fun custom(): List<Workout> = runCatching {
        val arr = JSONArray(AppPrefs.prefs.getString("workouts", "[]"))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            parse(o.getString("name"), Workout.Target.valueOf(o.getString("target")), o.getString("text"))
        }
    }.getOrDefault(emptyList())

    fun saveCustom(w: Workout) {
        val list = custom().filter { it.name != w.name } + w
        AppPrefs.prefs.edit().putString("workouts", JSONArray(list.map {
            JSONObject().put("name", it.name).put("target", it.target.name).put("text", it.text)
        }).toString()).apply()
    }

    fun deleteCustom(name: String) {
        val list = custom().filter { it.name != name }
        AppPrefs.prefs.edit().putString("workouts", JSONArray(list.map {
            JSONObject().put("name", it.name).put("target", it.target.name).put("text", it.text)
        }).toString()).apply()
    }

    /** Lanza IllegalArgumentException con un mensaje claro si el texto no se entiende. */
    fun parse(name: String, target: Workout.Target, text: String): Workout {
        val raw = parseList(text.replace(" ", "").lowercase())
        require(raw.isNotEmpty()) { "Escribe al menos un paso, por ejemplo: 20m Z2" }
        // Los rangos se colorean con la zona en la que cae su punto medio
        val steps = raw.map { s ->
            if (!s.hasRange) s else s.copy(zone = ((s.lo!! + s.hi!!) / 2).let {
                if (target == Workout.Target.HR) mx.velomini.data.MetricFormat.hrZone(it) else mx.velomini.data.MetricFormat.powerZone(it)
            })
        }
        val maxZone = if (target == Workout.Target.HR) mx.velomini.data.MetricFormat.hrZoneCount() else 7
        require(raw.all { it.hasRange || it.zone in 1..maxZone }) { "Las zonas de ${target.label} van de Z1 a Z$maxZone" }
        require(raw.all { !it.hasRange || it.lo!! < it.hi!! }) { "En un rango el primer número debe ser menor (ej. 126-135)" }
        return Workout(name, target, text.trim(), steps)
    }

    /** "a,b,3x(c,d)" respetando paréntesis. */
    private fun parseList(s: String): List<Workout.Step> {
        val parts = ArrayList<String>()
        var depth = 0
        val cur = StringBuilder()
        for (ch in s) {
            when {
                ch == '(' -> { depth++; cur.append(ch) }
                ch == ')' -> { depth--; cur.append(ch) }
                ch == ',' && depth == 0 -> { parts += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) parts += cur.toString()
        return parts.filter { it.isNotBlank() }.flatMap { parseItem(it) }
    }

    private val REPEAT = Regex("""^(\d+)[x×]\((.*)\)$""")
    /** duración + (Z3 | 126-135[ppm|bpm|w]) + nombre opcional ("fuerte", "calentamiento"…) */
    private val STEP = Regex("""^((?:\d+h)?(?:\d+m)?(?:\d+s)?)(?:z(\d)|(\d{2,4})-(\d{2,4})(?:ppm|bpm|w)?)([a-záéíóúüñ]*)$""")

    private fun parseItem(item: String): List<Workout.Step> {
        REPEAT.find(item)?.let { m ->
            val n = m.groupValues[1].toInt()
            require(n in 1..50) { "Repeticiones de 1 a 50" }
            val inner = parseList(m.groupValues[2])
            return List(n) { inner }.flatten()
        }
        val m = STEP.find(item) ?: throw IllegalArgumentException("No entiendo \"$item\". Ejemplo: 5m Z2 o 4x(3m Z5, 2m Z1)")
        val secs = duration(m.groupValues[1])
        require(secs > 0) { "Falta la duración en \"$item\"" }
        val label = m.groupValues[5].ifBlank { null }?.replaceFirstChar { it.uppercase() }
        return if (m.groupValues[2].isNotEmpty()) listOf(Workout.Step(secs, m.groupValues[2].toInt(), label = label))
        else listOf(Workout.Step(secs, 0, m.groupValues[3].toInt(), m.groupValues[4].toInt(), label))

    }

    private fun duration(s: String): Int {
        var total = 0
        Regex("""(\d+)([hms])""").findAll(s).forEach { m ->
            val v = m.groupValues[1].toInt()
            total += when (m.groupValues[2]) { "h" -> v * 3600; "m" -> v * 60; else -> v }
        }
        return total
    }
}
