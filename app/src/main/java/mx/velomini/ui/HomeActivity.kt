package mx.velomini.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import mx.velomini.R
import mx.velomini.data.AppPrefs
import android.provider.Settings
import mx.velomini.ride.GpsTracker
import mx.velomini.ride.RideEngine

import mx.velomini.ride.RideMetrics
import mx.velomini.ride.RideService
import mx.velomini.ride.RideStatus
import mx.velomini.sensors.SensorHub
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pantalla de inicio tipo Karoo/Garmin: hora, estado de GPS/sensores y mosaicos grandes.
 * También puede ser el "launcher" del teléfono para que encienda directo en VeloMini.
 */
class HomeActivity : AppCompatActivity() {
    private val dp by lazy { resources.displayMetrics.density }
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE d 'de' MMMM", Locale("es", "MX"))
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var status: TextView
    private lateinit var rideLabel: TextView
    private var appearance = ""

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (RideService.canStart(this)) RideService.start(this)
        else Toast.makeText(this, "Sin permiso de ubicación no hay GPS ni sensores", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appearance = AppPrefs.appearanceKey
        setContentView(build())

        // Si VeloMini es el launcher, "atrás" no debe salir a ningún lado
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!isDefaultHome()) finish()
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                RideEngine.metrics.collect { render(it) }
            }
        }
        requestPermissionsAndStart()
        showLastCrash()
    }

    /** Si la app se cerró la vez pasada, muestra el error y permite mandarlo (WhatsApp, correo…). */
    private fun showLastCrash() {
        val f = java.io.File(filesDir, mx.velomini.App.CRASH_FILE)
        if (!f.exists()) return
        val report = f.readText()
        f.delete()
        AlertDialog.Builder(this)
            .setTitle("VeloMini se cerró la última vez")
            .setMessage("Mándame este reporte para arreglarlo:\n\n" + report.take(600))
            .setPositiveButton("Enviar") { _, _ ->
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report),
                    "Enviar reporte"
                ))
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }


    override fun onResume() {
        super.onResume()
        if (AppPrefs.appearanceKey != appearance) recreate()
        // Por si el permiso se dio desde Ajustes del teléfono mientras la app estaba abierta
        if (RideService.canStart(this)) RideService.start(this)
        checkLocation()

    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private var locationDialogShown = false

    /** Sin la ubicación del sistema encendida el GPS nunca da posición: se avisa con un botón para activarla. */
    private fun checkLocation() {
        if (AppPrefs.indoor || !hasLocationPermission() || GpsTracker.locationEnabled(this) || locationDialogShown) return
        locationDialogShown = true
        AlertDialog.Builder(this)
            .setTitle("La ubicación está apagada")
            .setMessage("VeloMini necesita la ubicación del teléfono para el GPS.")
            .setPositiveButton("Activar") { _, _ -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            .setNegativeButton("Ahora no", null)
            .show()
    }

    private fun showGpsDiagnostics() {
        val m = RideEngine.metrics.value
        val perm = hasLocationPermission()
        val text = buildString {
            appendLine("Permiso de ubicación: ${if (perm) "sí" else "NO"}")
            appendLine("Ubicación del teléfono: ${if (GpsTracker.locationEnabled(this@HomeActivity)) "encendida" else "APAGADA"}")
            appendLine("Chip GPS habilitado: ${if (GpsTracker.gpsEnabled(this@HomeActivity)) "sí" else "NO"}")
            appendLine("Satélites usados / visibles: ${m.satellites} / ${m.satellitesInView}")
            appendLine("Señal: ${when { m.gpsFix -> "GPS (precisa)"; m.approxFix -> "aproximada por red"; else -> "ninguna" }}")
            appendLine("Precisión: ${m.gpsAccuracyM?.let { "${it.toInt()} m" } ?: "--"}")
            appendLine("Pegado al camino: ${if (m.onRoad) "sí" else if (mx.velomini.data.OfflineMaps.files(this@HomeActivity).isEmpty()) "no (falta mapa sin conexión)" else "no"}")

            val sig = m.signalDbHz
            appendLine("Fuerza de señal: ${sig?.let { "${it.toInt()} dB-Hz · " + when { it < 18 -> "muy débil"; it < 28 -> "regular"; else -> "buena" } } ?: "--"}")
            appendLine("Posiciones recibidas: ${GpsTracker.current?.updates ?: 0} · modo ${GpsTracker.current?.mode?.name?.lowercase() ?: "--"}")
            val link = mx.velomini.link.PhoneLink
            appendLine("GPS del iPhone: " + when {
                !AppPrefs.phoneGps -> "desactivado en Ajustes"
                link.fresh() -> "en uso · ±${link.lastAccuracyM?.toInt() ?: "--"} m · ${link.fixes} posiciones (el GPS de aquí está apagado)"
                link.fixes > 0 -> "sin datos hace ${(android.os.SystemClock.elapsedRealtime() - link.lastFixAt) / 1000} s"
                else -> "no conectado (abre la app VeloMini en tu iPhone)"
            })
            appendLine("Última posición: ${m.lastFixAgeS?.let { "hace $it s" } ?: "nunca"}")
            appendLine("Modo demo: ${if (AppPrefs.demoMode) "SÍ (apágalo para rodar)" else "no"}")
            appendLine()
            append(
                when {
                    !perm -> "Da permiso de ubicación a VeloMini en Ajustes del teléfono."
                    m.satellitesInView == 0 -> "El GPS no ve satélites: sal al aire libre, lejos de techos y edificios altos."
                    sig != null && sig < 18 && !m.gpsFix -> "Señal muy débil. Al aire libre debería pasar de 25 dB-Hz; si no, la antena del teléfono es la limitante."

                    !m.gpsFix -> "Viendo satélites, calculando posición. La primera vez tarda 1-10 min; quédate quieto con cielo abierto."
                    else -> "Todo bien."
                }
            )
        }
        AlertDialog.Builder(this)
            .setTitle("Diagnóstico GPS")
            .setMessage(text)
            .setPositiveButton("OK", null)
            .apply {
                if (!perm) setNeutralButton("Permisos") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                }
                else if (!GpsTracker.locationEnabled(this@HomeActivity)) setNeutralButton("Ajustes de ubicación") { _, _ ->

                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
            }
            .show()
    }

    override fun onDestroy() {
        if (isFinishing && RideEngine.metrics.value.status == RideStatus.IDLE) RideService.stop(this)
        super.onDestroy()
    }

    private fun requestPermissionsAndStart() {
        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 31) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) RideService.start(this) else permissionRequest.launch(missing.toTypedArray())
    }

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiTheme.bg)
            setPadding(px(8), px(8), px(8), px(8))
        }
        window.decorView.setBackgroundColor(UiTheme.bg)

        clock = TextView(this).apply {
            textSize = 64f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setTextColor(UiTheme.text)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        date = TextView(this).apply {
            textSize = 15f
            setTextColor(UiTheme.dim)
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(UiTheme.dim)
            gravity = Gravity.CENTER
            setPadding(0, px(4), 0, px(8))
            setOnClickListener { showGpsDiagnostics() }
        }
        root.addView(clock)
        root.addView(date)
        root.addView(status)

        // Mosaico principal: Rodar
        val ride = tile(R.drawable.ic_bike, "Rodar", UiTheme.accent, big = true) { chooseRideType() }
        rideLabel = (ride as LinearLayout).getChildAt(1) as TextView
        root.addView(ride, LinearLayout.LayoutParams(-1, 0, 1.4f).apply { setMargins(px(3), px(3), px(3), px(3)) })

        val tiles = listOf(
            Triple(R.drawable.ic_route, "Rutas") { open(MainActivity.PAGE_ROUTE) },
            Triple(R.drawable.ic_history, "Actividades") { startActivity(Intent(this, RidesActivity::class.java)) },
            Triple(R.drawable.ic_bluetooth, "Sensores") { startActivity(Intent(this, SensorsActivity::class.java)) },
            Triple(R.drawable.ic_music, "Música") { open(MainActivity.PAGE_MUSIC) },
            Triple(R.drawable.ic_map, "Mapas") { startActivity(Intent(this, OfflineMapsActivity::class.java)) },

            Triple(R.drawable.ic_tune, "Personalizar") { startActivity(Intent(this, SettingsActivity::class.java)) },
            Triple(R.drawable.ic_flag, "Entrenos") { WorkoutPicker.show(this) { chooseRideType() } },
            Triple(R.drawable.ic_apps, "Apps") { showApps() },

        )
        for (row in tiles.chunked(2)) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((icon, label, action) in row) {
                line.addView(tile(icon, label, UiTheme.fieldBg, big = false, action = action),
                    LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(px(3), px(3), px(3), px(3)) })
            }
            root.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return root
    }

    private fun tile(icon: Int, label: String, color: Int, big: Boolean, action: () -> Unit): View {
        val onAccent = color == UiTheme.accent
        return LinearLayout(this).apply {
            orientation = if (big) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = px(10).toFloat(); setColor(color) }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(if (onAccent) 0xFFFFFFFF.toInt() else UiTheme.accent)
            }, LinearLayout.LayoutParams(px(if (big) 52 else 40), px(if (big) 52 else 40)))
            addView(TextView(context).apply {
                text = label
                textSize = if (big) 28f else 16f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (onAccent) 0xFFFFFFFF.toInt() else UiTheme.text)
                gravity = Gravity.CENTER

                setPadding(px(if (big) 12 else 0), px(if (big) 0 else 4), 0, 0)
            })
        }
    }

    private fun render(m: RideMetrics) {
        val now = Date()
        clock.text = clockFmt.format(now)
        date.text = dateFmt.format(now).replaceFirstChar { it.uppercase() }
        val sensors = SensorHub.status.value.values.count { it.state == SensorHub.ConnState.CONNECTED }
        // Señal GPS en rayitas (verde/amarillo/rojo); los satélites solo en el diagnóstico
        val level = GpsSignal.level(m)
        val gps = when {
            AppPrefs.indoor -> "🏠 Rodillo (sin GPS)"
            !hasLocationPermission() -> "⚠ Sin permiso de ubicación"
            !GpsTracker.locationEnabled(this) -> "⚠ Ubicación apagada"
            else -> GpsSignal.label(m)
        }
        val showBars = !AppPrefs.indoor && hasLocationPermission() && GpsTracker.locationEnabled(this)
        // Rayitas dentro del texto (centradas con él), no pegadas a la orilla
        val line = "$gps  ·  Sensores: $sensors  ·  Batería ${m.batteryPct ?: "--"}%"
        status.text = if (!showBars) line else android.text.SpannableStringBuilder("  $line").apply {
            val d = GpsSignal.bars(level, px(13)).apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) }
            setSpan(android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        status.setTextColor(if (showBars && level <= 1) GpsSignal.color(level).let { if (level == 0) UiTheme.dim else it } else UiTheme.dim)

        rideLabel.text = when (m.status) {
            RideStatus.IDLE -> "Rodar"
            RideStatus.PAUSED -> "En pausa ›"
            else -> "Grabando ›"
        }
    }

    /** Como los perfiles de actividad de Garmin: exterior con GPS o rodillo sin GPS. */
    private fun chooseRideType() {
        if (RideEngine.metrics.value.status != RideStatus.IDLE) return open(null) // ya grabando: directo
        startActivity(Intent(this, ProfileActivity::class.java))

    }

    private fun open(page: String?) {

        startActivity(Intent(this, MainActivity::class.java).apply { if (page != null) putExtra(MainActivity.EXTRA_PAGE, page) })
    }

    /** Como launcher hay que poder abrir otras apps (Spotify, WhatsApp, cámara…). */
    private fun showApps() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
        AlertDialog.Builder(this)
            .setTitle("Apps")
            .setItems(apps.map { it.loadLabel(pm) }.toTypedArray()) { _, which ->
                val a = apps[which].activityInfo
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(a.packageName, a.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            .show()
    }

    private fun isDefaultHome(): Boolean {
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        return home?.activityInfo?.packageName == packageName
    }

    private fun px(v: Int) = (v * dp).toInt()
}
