package mx.velomini.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.data.Metric
import mx.velomini.data.MetricFormat
import mx.velomini.music.BtRemote
import mx.velomini.music.MusicController


import mx.velomini.ride.Bell
import mx.velomini.ride.Coach
import mx.velomini.ride.Workout

import mx.velomini.ride.Gpx
import mx.velomini.ride.RideEngine
import mx.velomini.ride.RideMetrics
import mx.velomini.ride.RideService
import mx.velomini.ride.RideStatus
import mx.velomini.ride.Strava
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private lateinit var pager: ViewPager2
    private lateinit var adapter: PagesAdapter
    private lateinit var dots: TextView
    private lateinit var btnStart: MaterialButton
    private lateinit var btnStop: MaterialButton
    private lateinit var btnLap: MaterialButton
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val tvClock by lazy { findViewById<TextView>(R.id.tvClock) }
    private val tvBattery by lazy { findViewById<TextView>(R.id.tvBattery) }
    private val tvState by lazy { findViewById<TextView>(R.id.tvState) }
    private var lastRendered: RideMetrics? = null
    private var appearance = ""

    // ---------- Ahorro de batería: la pantalla es lo que más gasta ----------
    private val dimHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val dimRunnable = Runnable { setDim(true) }

    private fun setDim(dim: Boolean) {
        val lp = window.attributes
        lp.screenBrightness = if (dim) 0.05f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
    }

    /** Ilumina y, si estás grabando, vuelve a atenuar tras 20 s sin tocar la pantalla. */
    private fun wakeScreen() {
        setDim(false)
        dimHandler.removeCallbacks(dimRunnable)
        if (AppPrefs.autoDim && RideEngine.metrics.value.status == RideStatus.RECORDING) {
            dimHandler.postDelayed(dimRunnable, 20_000)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) wakeScreen()
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        dimHandler.removeCallbacks(dimRunnable)
        setDim(false)
        super.onPause()
    }

    /** La pantalla de inicio pide abrir el selector de rutas: lo atiende la página del mapa. */
    var pendingRoutePick = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        appearance = AppPrefs.appearanceKey

        pager = findViewById(R.id.pager)
        dots = findViewById(R.id.tvDots)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        btnLap = findViewById(R.id.btnLap)
        applyTheme()


        adapter = PagesAdapter(this)
        pager.adapter = adapter
        // Solo la pantalla visible vive en memoria: el mapa (lo más pesado) se libera al salir de él
        pager.offscreenPageLimit = ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT
        (pager.getChildAt(0) as? androidx.recyclerview.widget.RecyclerView)?.setItemViewCacheSize(0)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = updateDots()
        })
        dots.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                if (e.x < v.width / 2f) movePage(-1) else movePage(1)
                v.performClick()
            }
            true
        }

        btnStart.setOnClickListener {
            when (RideEngine.metrics.value.status) {
                RideStatus.IDLE -> startWithGpsCheck()

                RideStatus.RECORDING, RideStatus.AUTOPAUSED -> RideEngine.pause()
                RideStatus.PAUSED -> RideEngine.resume()
            }
        }
        btnLap.setOnClickListener {
            if (RideEngine.metrics.value.status == RideStatus.IDLE) return@setOnClickListener
            val n = RideEngine.lap()
            Toast.makeText(this, "Vuelta $n", Toast.LENGTH_SHORT).show()
        }
        btnStop.setOnClickListener { confirmStop() }
        findViewById<MaterialButton>(R.id.btnMenu).setOnClickListener { showMenu(it) }
        findViewById<MaterialButton>(R.id.btnBell).setOnClickListener { Bell.ring() }
        findViewById<MaterialButton>(R.id.btnHome).setOnClickListener {
            startActivity(Intent(this, HomeActivity::class.java))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                RideEngine.metrics.collect { render(it) }
            }
        }
        // Avisos del coach: banner grande unos segundos (el sonido y la vibración los pone el servicio)
        val alert = findViewById<TextView>(R.id.tvAlert)
        val hideAlert = Runnable { alert.visibility = TextView.GONE }
        alert.setOnClickListener { alert.visibility = TextView.GONE }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Coach.cues.collect { c ->
                    wakeScreen() // cada aviso del coach ilumina la pantalla
                    alert.text = if (c.detail != null) "${c.title}\n${c.detail}" else c.title
                    alert.background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = 14 * resources.displayMetrics.density; setColor(c.color)
                    }
                    alert.visibility = TextView.VISIBLE
                    alert.removeCallbacks(hideAlert)
                    alert.postDelayed(hideAlert, 7000)
                }
            }
        }
        // Barra del entrenamiento: "🎯 Z2 · 12:34 · luego Z4" con el color de la zona objetivo
        val wbar = findViewById<TextView>(R.id.tvWorkout)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Coach.workout.collect { s ->
                    if (s == null) { wbar.visibility = TextView.GONE; return@collect }
                    val hr = s.workout.target == Workout.Target.HR
                    val color = if (hr) MetricFormat.hrZoneColor(s.step.zone) else MetricFormat.powerZoneColor(s.step.zone)
                    // "🎯 Fuerte 164-184 ppm · 0:45 ⬆ 150 · luego Suave"
                    val now = if (s.step.hasRange) s.currentValue?.toString()
                        else s.currentZone?.let { if (hr) MetricFormat.hrZoneLabel(it) else "Z$it" }
                    val mark = when (s.position) {
                        null -> ""
                        1 -> "  ⬇ $now"
                        -1 -> "  ⬆ $now"
                        else -> "  ✓"
                    }
                    val name = s.step.label?.let { "$it " } ?: ""
                    wbar.text = "🎯 $name${s.workout.targetText(s.step)} · ${MetricFormat.time(s.remainingS.toDouble())}$mark" +
                        (s.next?.let { "  ·  luego ${it.label ?: s.workout.targetText(it)}" } ?: "")
                    wbar.setBackgroundColor(color)
                    // Texto negro sobre amarillo/naranja para que se lea al sol
                    val light = s.step.zone == 4 || (!hr && s.step.zone == 5)
                    wbar.setTextColor(if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())

                    wbar.visibility = TextView.VISIBLE
                }
            }
        }
        // Línea discreta con la canción (oculta en la pantalla de Música, que ya la muestra)
        val song = findViewById<TextView>(R.id.tvSong)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                BtRemote.track.collect { t ->
                    val text = t?.title?.let { title -> "♪ $title" + (t.artist?.let { " · $it" } ?: "") }
                    song.text = text
                    song.visibility = if (text != null && t.playing && AppPrefs.showSongBar &&
                        pager.currentItem != adapter.musicPosition) TextView.VISIBLE else TextView.GONE
                }
            }
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val t = BtRemote.track.value
                song.visibility = if (t?.title != null && t.playing && AppPrefs.showSongBar &&
                    position != adapter.musicPosition) TextView.VISIBLE else TextView.GONE
            }
        })

        updateDots()
        RideService.start(this)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // Volvió de Ajustes con otro tema/colores/páginas: redibuja todo
        if (AppPrefs.appearanceKey != appearance) recreate()
        lastRendered = null // el tipo de actividad pudo cambiar: redibujar barra y botones

    }

    private fun handleIntent(i: Intent?) {
        when (i?.getStringExtra(EXTRA_PAGE)) {
            PAGE_MAP, PAGE_ROUTE -> if (adapter.mapPosition >= 0) {
                pendingRoutePick = i.getStringExtra(EXTRA_PAGE) == PAGE_ROUTE
                pager.setCurrentItem(adapter.mapPosition, false)
            }
            PAGE_MUSIC -> if (adapter.musicPosition >= 0) pager.setCurrentItem(adapter.musicPosition, false)
        }
        i?.removeExtra(EXTRA_PAGE)
    }

    private fun applyTheme() {
        findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0).setBackgroundColor(UiTheme.bg)

        window.decorView.setBackgroundColor(UiTheme.bg)
        tvClock.setTextColor(UiTheme.text)
        tvBattery.setTextColor(UiTheme.text)
        dots.setTextColor(UiTheme.dim)
        btnStart.backgroundTintList = ColorStateList.valueOf(UiTheme.accent)
        val iconTint = ColorStateList.valueOf(UiTheme.text)
        for (id in intArrayOf(R.id.btnHome, R.id.btnLap, R.id.btnStop, R.id.btnBell, R.id.btnMenu)) {
            findViewById<MaterialButton>(id).apply {
                backgroundTintList = ColorStateList.valueOf(UiTheme.button)
                this.iconTint = iconTint
            }
        }
    }

    private fun render(m: RideMetrics) {
        tvClock.text = clockFmt.format(Date())
        val prev = lastRendered
        lastRendered = m
        // Barra de estado y botones solo cambian con el estado o los sensores: evita trabajo cada segundo
        if (prev != null && prev.status == m.status && GpsSignal.level(prev) == GpsSignal.level(m) && prev.hrLive == m.hrLive &&

            prev.cadLive == m.cadLive && prev.powerLive == m.powerLive &&
            prev.speedSensorLive == m.speedSensorLive && prev.batteryPct == m.batteryPct &&
            prev.indoor == m.indoor && prev.virtualSpeed == m.virtualSpeed
        ) return
        // GPS: solo rayitas de colores, como el Wi-Fi
        findViewById<TextView>(R.id.chipGps).apply {
            text = ""
            setCompoundDrawablesRelativeWithIntrinsicBounds(GpsSignal.bars(GpsSignal.level(m), (14 * resources.displayMetrics.density).toInt()), null, null, null)
        }
        chip(R.id.chipHr, m.hrLive)
        chip(R.id.chipCad, m.cadLive)
        chip(R.id.chipPwr, m.powerLive)
        chip(R.id.chipSpd, m.speedSensorLive)
        val spd = findViewById<TextView>(R.id.chipSpd)
        spd.text = if (m.virtualSpeed) "VEL*" else "VEL"
        if (m.virtualSpeed) spd.setTextColor(0xFFFFB300.toInt())
        findViewById<TextView>(R.id.chipGps).visibility = if (m.indoor) TextView.GONE else TextView.VISIBLE
        tvBattery.text = m.batteryPct?.let { "$it%" } ?: ""

        val state = tvState
        if (prev?.status != m.status) wakeScreen() // al iniciar/pausar/terminar
        val profile = AppPrefs.profile

        val where = " · " + profile.label.uppercase()
        val (text, color) = when (m.status) {
            RideStatus.IDLE -> (profile.label.uppercase() + (if (m.indoor) " · sin GPS" else "") + " · listo") to R.color.pause
            RideStatus.RECORDING -> "● GRABANDO$where" to R.color.rec
            RideStatus.PAUSED -> "❚❚ PAUSA" to R.color.pause
            RideStatus.AUTOPAUSED -> "AUTO-PAUSA" to R.color.pause
        }
        if (text == null) state.visibility = TextView.GONE
        else {
            state.visibility = TextView.VISIBLE
            state.text = text
            state.setBackgroundColor(ContextCompat.getColor(this, color))
        }

        when (m.status) {
            RideStatus.IDLE -> { btnStart.text = "Iniciar"; btnStart.setIconResource(R.drawable.ic_play) }
            RideStatus.RECORDING, RideStatus.AUTOPAUSED -> { btnStart.text = "Pausa"; btnStart.setIconResource(R.drawable.ic_pause) }
            RideStatus.PAUSED -> { btnStart.text = "Seguir"; btnStart.setIconResource(R.drawable.ic_play) }
        }
        // Barra según el momento: antes de empezar 🏠 ▶ 🔔 ⋮ · rodando ⚑ ⏸ ■ 🔔 ⋮ (botones grandes en 3")
        val idle = m.status == RideStatus.IDLE
        findViewById<MaterialButton>(R.id.btnHome).visibility = if (idle) TextView.VISIBLE else TextView.GONE
        btnLap.visibility = if (idle) TextView.GONE else TextView.VISIBLE
        btnStop.visibility = if (idle) TextView.GONE else TextView.VISIBLE
    }

    private fun chip(id: Int, live: Boolean) {
        findViewById<TextView>(id).setTextColor(if (live) ContextCompat.getColor(this, R.color.live) else UiTheme.dim)

    }

    private fun updateDots() {
        val n = adapter.itemCount
        val cur = pager.currentItem
        val sb = StringBuilder("◀     ")
        for (i in 0 until n) {
            sb.append(
                when {
                    i == cur -> "●"
                    i == adapter.mapPosition -> "◇"
                    i == adapter.musicPosition -> "♪"
                    else -> "○"
                }
            ).append(' ')
        }
        sb.append("    ▶")

        dots.text = sb
    }

    private fun movePage(delta: Int) {
        val target = (pager.currentItem + delta).coerceIn(0, adapter.itemCount - 1)
        pager.setCurrentItem(target, true)
    }

    /** Botones físicos de volumen: subir = página anterior, bajar = siguiente. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        wakeScreen()
        // En la pantalla de música, los botones de volumen suben/bajan el volumen del teléfono principal
        if (pager.currentItem == adapter.musicPosition && BtRemote.connected) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { BtRemote.volumeUp(); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { BtRemote.volumeDown(); return true }
            }
        }
        if (AppPrefs.volumeKeys) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { movePage(-1); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { movePage(1); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Como el "Buscando satélites" de Garmin: si aún no hay GPS en exterior, avisa antes de iniciar. */
    private fun startWithGpsCheck() {
        val m = RideEngine.metrics.value
        if (AppPrefs.indoor || AppPrefs.demoMode || m.gpsFix) {
            RideEngine.start()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Aún no hay señal GPS")
            .setMessage(
                "Señal: ${GpsSignal.label(m)}\n\n" +

                    "Para el primer fix quédate quieto al aire libre 2-5 min (dentro de un carro casi no se logra).\n\n" +
                    "Si inicias ya, el tiempo y los sensores se graban y la distancia empieza cuando llegue la señal."
            )
            .setPositiveButton("Iniciar de todos modos") { _, _ -> RideEngine.start() }
            .setNegativeButton("Esperar", null)
            .show()
    }

    // ---------- Fin de actividad ----------


    private fun confirmStop() {
        if (RideEngine.metrics.value.status == RideStatus.IDLE) return
        RideEngine.pause()
        AlertDialog.Builder(this)
            .setTitle("¿Terminar actividad?")
            .setPositiveButton("Guardar") { _, _ -> finishRide(save = true) }
            .setNeutralButton("Seguir") { _, _ -> RideEngine.resume() }
            .setNegativeButton("Descartar") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Se perderá la actividad. ¿Seguro?")
                    .setPositiveButton("Descartar") { _, _ -> finishRide(save = false) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .show()
    }

    private fun finishRide(save: Boolean) {
        val summary = RideEngine.metrics.value
        val points = RideEngine.stop()
        if (!save) return
        thread {
            var pendingUpload: java.io.File? = null
            val result = try {
                if (points.isEmpty()) "Sin datos grabados: no se generó archivo."
                else {
                    val file = if (RideEngine.rideIndoor) Gpx.writeTcx(this, points, summary) else Gpx.write(this, points)
                    // Resumen exacto + tipo de actividad, para el detalle y para Strava
                    mx.velomini.ride.RideData.saveSummary(
                        file,
                        mx.velomini.ride.RideData.Summary.fromMetrics(summary, points.first().time, RideEngine.rideIndoor, AppPrefs.profile.name)
                    )

                    val auto = AppPrefs.stravaAutoUpload && Strava.isConnected()
                    if (!auto) pendingUpload = file
                    "Guardado: ${file.name}" + if (auto) "\n\nStrava: " + Strava.upload(file) else ""
                }
            } catch (e: Exception) {
                "Error al guardar: ${e.message}"
            }
            runOnUiThread { if (!isFinishing) showSummary(summary, result, pendingUpload) }
        }
    }

    /** Un toque para subir: enlazada → API; sin enlazar → enlazar o página de subida de Strava. */
    private fun uploadToStrava(file: java.io.File) {
        when {
            Strava.isConnected() -> {
                Toast.makeText(this, "Subiendo a Strava…", Toast.LENGTH_SHORT).show()
                thread {
                    val msg = Strava.upload(file)
                    runOnUiThread { if (!isFinishing) AlertDialog.Builder(this).setTitle("Strava").setMessage(msg).setPositiveButton("OK", null).show() }
                }
            }
            Strava.isConfigured() -> {
                Toast.makeText(this, "Enlaza tu cuenta; luego súbela desde Actividades", Toast.LENGTH_LONG).show()
                Strava.link(this)
            }
            Strava.uploadViaWeb(this, file) ->
                Toast.makeText(this, "Guardado en Descargas/VeloMini: elígelo en la página de Strava", Toast.LENGTH_LONG).show()
            else -> startActivity(Intent(this, RidesActivity::class.java))
        }
    }

    private fun showSummary(m: RideMetrics, fileMsg: String, pendingUpload: java.io.File? = null) {
        val lines = listOf(
            Metric.DISTANCE, Metric.MOVING_TIME, Metric.AVG_SPEED, Metric.MAX_SPEED, Metric.AVG_HR,
            Metric.AVG_CADENCE, Metric.AVG_POWER, Metric.NP, Metric.ASCENT, Metric.WORK,
        ).joinToString("\n") { "${it.label}: ${MetricFormat.value(it, m)} ${it.unit}" }
        AlertDialog.Builder(this)
            .setTitle("Resumen")
            .setMessage("$lines\n\n$fileMsg")
            .setPositiveButton("OK", null)
            .setNeutralButton("Actividades") { _, _ -> startActivity(Intent(this, RidesActivity::class.java)) }
            .apply { if (pendingUpload != null) setNegativeButton("Subir a Strava") { _, _ -> uploadToStrava(pendingUpload) } }
            .show()

    }

    // ---------- Menú y edición de pantallas ----------

    private fun showMenu(anchor: android.view.View) {
        val popup = PopupMenu(this, anchor)
        val m = popup.menu
        m.add(0, 8, 0, "Inicio")
        m.add(0, 9, 0, "Cambiar tipo de actividad (${AppPrefs.profile.label})")
        m.add(0, 10, 0, "Entrenamiento guiado…" + (Coach.activeWorkout?.let { " (${it.name})" } ?: ""))
        m.add(0, 1, 0, "Sensores")
        m.add(0, 2, 0, "Campos de esta pantalla…")
        m.add(0, 3, 0, "Añadir pantalla de datos")
        m.add(0, 4, 0, "Eliminar esta pantalla")
        m.add(0, 5, 0, "Actividades guardadas")
        m.add(0, 6, 0, "Ajustes y personalización")
        if (MusicController.listenerAvailable(this)) m.add(0, 7, 0, "Permiso para música")
        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> startActivity(Intent(this, SensorsActivity::class.java))
                2 -> editFieldCount()
                3 -> addPage()
                4 -> deletePage()
                5 -> startActivity(Intent(this, RidesActivity::class.java))
                6 -> startActivity(Intent(this, SettingsActivity::class.java))
                7 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                8 -> startActivity(Intent(this, HomeActivity::class.java))
                10 -> WorkoutPicker.show(this)
                9 -> if (RideEngine.metrics.value.status != RideStatus.IDLE) {
                    Toast.makeText(this, "Termina la actividad antes de cambiar de modo", Toast.LENGTH_LONG).show()
                } else {
                    startActivity(Intent(this, ProfileActivity::class.java))
                }


            }
            true
        }
        popup.show()
    }

    private fun currentDataPage(): Int? {
        val i = pager.currentItem
        if (i >= adapter.pages.size) {
            Toast.makeText(this, "Ve a una pantalla de datos", Toast.LENGTH_SHORT).show()
            return null
        }
        return i
    }

    private fun editFieldCount() {
        val idx = currentDataPage() ?: return
        val options = (1..10).toList()
        AlertDialog.Builder(this)
            .setTitle("¿Cuántos campos?")
            .setItems(options.map { "$it campos" }.toTypedArray()) { _, which ->
                val n = options[which]
                val pages = AppPrefs.pages.map { it.toMutableList() }.toMutableList()
                val page = pages[idx]
                while (page.size > n) page.removeAt(page.size - 1)
                val spare = Metric.values().filter { it !in page }.iterator()
                while (page.size < n && spare.hasNext()) page.add(spare.next())
                AppPrefs.pages = pages
                adapter.reload()
                Toast.makeText(this, "Mantén presionado un campo para cambiarlo", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun addPage() {
        AppPrefs.pages = AppPrefs.pages + listOf(listOf(Metric.SPEED, Metric.DISTANCE, Metric.MOVING_TIME, Metric.HR))
        adapter.reload()
        pager.setCurrentItem(adapter.pages.size - 1, true)
    }

    private fun deletePage() {
        val idx = currentDataPage() ?: return
        if (adapter.pages.size <= 1) {
            Toast.makeText(this, "Debe quedar al menos una pantalla", Toast.LENGTH_SHORT).show()
            return
        }
        AppPrefs.pages = AppPrefs.pages.filterIndexed { i, _ -> i != idx }
        adapter.reload()
    }

    /** Pantallas de datos configurables + mapa y música (cada una se puede ocultar en Ajustes). */
    inner class PagesAdapter(act: FragmentActivity) : FragmentStateAdapter(act) {
        var pages: List<List<Metric>> = AppPrefs.pages
            private set
        private var version = 0L
        private val showMap = AppPrefs.showMap
        private val showMusic = AppPrefs.showMusic
        val mapPosition get() = if (showMap) pages.size else -1
        val musicPosition get() = if (showMusic) pages.size + (if (showMap) 1 else 0) else -1

        fun reload() {
            pages = AppPrefs.pages
            version++
            notifyDataSetChanged()
            updateDots()
        }

        override fun getItemCount() = pages.size + (if (showMap) 1 else 0) + (if (showMusic) 1 else 0)

        override fun getItemId(position: Int): Long = when (position) {
            mapPosition -> MAP_ID
            musicPosition -> MUSIC_ID
            else -> (version shl 16) + position
        }

        override fun containsItem(itemId: Long) = itemId == MAP_ID || itemId == MUSIC_ID ||
            (itemId >= 0 && (itemId shr 16) == version && (itemId and 0xFFFF) < pages.size)

        override fun createFragment(position: Int): Fragment = when (position) {
            mapPosition -> MapPageFragment()
            musicPosition -> MusicPageFragment()
            else -> DataPageFragment.newInstance(position)
        }
    }

    companion object {
        private const val MAP_ID = -1L
        private const val MUSIC_ID = -2L
        const val EXTRA_PAGE = "page"
        const val PAGE_MAP = "map"
        const val PAGE_ROUTE = "route"
        const val PAGE_MUSIC = "music"
    }

}
