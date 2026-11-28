package mx.velomini.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.data.MetricFormat
import mx.velomini.data.OfflineMaps
import mx.velomini.data.RideProfile
import mx.velomini.ride.RideData
import org.osmdroid.mapsforge.MapsForgeTileProvider
import org.osmdroid.mapsforge.MapsForgeTileSource
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Detalle de una actividad, estilo Garmin Connect: resumen, mapa, gráficas y zonas. */
class ActivityDetailActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }
    private var map: MapView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        content = findViewById(R.id.content)
        content.setBackgroundColor(UiTheme.bg)
        findViewById<View>(R.id.content).rootView.setBackgroundColor(UiTheme.bg)

        val file = File(intent.getStringExtra(EXTRA_FILE) ?: return finish())
        title = "Actividad"
        text("Cargando…", dim = true)
        // Leer el archivo puede tardar en un teléfono lento: fuera del hilo de la pantalla
        thread {
            val data = runCatching { RideData.load(file) }.getOrNull()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                content.removeAllViews()
                if (data == null) text("No se pudo leer la actividad.", dim = true) else render(data)
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onResume() { super.onResume(); map?.onResume() }
    override fun onPause() { map?.onPause(); super.onPause() }
    override fun onDestroy() { map?.onDetach(); super.onDestroy() }

    private fun render(d: RideData) {
        val s = d.summary
        val profile = RideProfile.of(s.profile) ?: if (s.indoor) RideProfile.INDOOR else RideProfile.ROAD
        title = profile.title

        // Encabezado: tipo de actividad y fecha
        content.addView(TextView(this).apply {
            text = profile.title
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(UiTheme.text)
            setCompoundDrawablesRelativeWithIntrinsicBounds(profile.icon, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(UiTheme.accent)
            compoundDrawablePadding = (8 * dp).toInt()
        })
        text(SimpleDateFormat("EEEE d 'de' MMMM yyyy · HH:mm", Locale("es", "MX")).format(Date(s.start))
            .replaceFirstChar { it.uppercase() }, dim = true)

        // Resumen en cuadrícula
        val stats = buildList {
            add("Distancia" to "${km(s.distanceM)} km")
            add("Tiempo" to MetricFormat.time(s.movingS))
            s.avgKmh?.let { add("Vel. media" to "${f1(it)} km/h") }
            s.maxKmh?.let { add("Vel. máx" to "${f1(it)} km/h") }
            s.ascentM?.let { add("Ascenso" to "${it.toInt()} m") }
            add("Tiempo total" to MetricFormat.time(s.elapsedS))
            s.avgHr?.let { add("FC media" to "$it ppm") }
            s.maxHr?.let { add("FC máx" to "$it ppm") }
            s.avgPower?.let { add("Pot. media" to "$it W") }
            s.np?.let { add("Pot. normaliz." to "$it W") }
            s.maxPower?.let { add("Pot. máx" to "$it W") }
            s.avgCad?.let { add("Cadencia media" to "$it rpm") }
            s.workKj?.let { add("Trabajo" to "${it.toInt()} kJ"); add("Calorías" to "${it.toInt()} kcal") }
        }
        for (row in stats.chunked(2)) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, value) in row) line.addView(statTile(label, value), LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(3, 3, 3, 3) })
            if (row.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            content.addView(line)
        }

        // Mapa del recorrido
        val geo = d.points.filter { it.lat != null && it.lon != null }.map { GeoPoint(it.lat!!, it.lon!!) }
        if (geo.size >= 2) {
            header("Mapa")
            content.addView(mapOf(geo), LinearLayout.LayoutParams(-1, (240 * dp).toInt()))
        }

        // Gráficas contra distancia (o contra tiempo si no hubo distancia, p. ej. rodillo sin velocidad)
        val byDistance = (d.points.lastOrNull()?.distanceM ?: 0.0) > 100
        val x = if (byDistance) d.points.map { it.distanceM / 1000 } else d.points.map { (it.time - s.start) / 60000.0 }
        fun chart(title: String, unit: String, color: Int, dec: Int, pick: (mx.velomini.ride.RidePoint) -> Double?) {
            val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
            d.points.forEachIndexed { i, p -> pick(p)?.let { xs += x[i]; ys += it } }
            if (ys.size < 2 || (ys.maxOrNull() ?: 0.0) <= 0) return
            content.addView(ChartView(this, title, unit, xs.toDoubleArray(), ys.toDoubleArray(), color, dec, if (byDistance) "km" else "min"))
        }
        header("Gráficas")
        chart("Velocidad", "km/h", UiTheme.accent, 1) { p -> p.speedMps?.times(3.6)?.takeIf { it < 120 } }
        if (!s.indoor) chart("Altitud", "m", Color.parseColor("#8D6E63"), 0) { it.ele }
        chart("Frecuencia cardiaca", "ppm", Color.parseColor("#E53935"), 0) { it.hr?.toDouble() }
        chart("Potencia", "W", Color.parseColor("#AB47BC"), 0) { it.power?.toDouble() }
        chart("Cadencia", "rpm", Color.parseColor("#26A69A"), 0) { it.cad?.toDouble()?.takeIf { c -> c > 0 } }

        // Tiempo en zonas
        val hrs = d.points.mapNotNull { it.hr }
        if (hrs.isNotEmpty()) {
            header("Zonas de frecuencia cardiaca")
            zones(hrs.groupingBy { MetricFormat.hrZone(it) }.eachCount(), MetricFormat.hrZoneCount(), MetricFormat::hrZoneColor, MetricFormat::hrZoneLabel)
        }
        val pws = d.points.mapNotNull { it.power }
        if (pws.isNotEmpty()) {
            header("Zonas de potencia (FTP ${AppPrefs.ftp} W)")
            zones(pws.groupingBy { MetricFormat.powerZone(it) }.eachCount(), 7, MetricFormat::powerZoneColor)
        }

        // Acciones
        header("")
        val f = d.file
        button("Subir a Strava", Color.parseColor("#FC4C02")) { RideActions.uploadToStrava(this, f) }
        button("Compartir archivo ${f.extension.uppercase()}", UiTheme.button) { RideActions.share(this, f) }
        button("Borrar actividad", UiTheme.button) { RideActions.confirmDelete(this, f) { finish() } }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun mapOf(geo: List<GeoPoint>): MapView {
        val m = MapView(this)
        map = m
        val offline = OfflineMaps.files(this)
        if (offline.isNotEmpty()) {
            m.tileProvider = MapsForgeTileProvider(SimpleRegisterReceiver(this), MapsForgeTileSource.createFromFiles(offline.toTypedArray()), null)
        } else m.setTileSource(TileSourceFactory.MAPNIK)
        m.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        m.setMultiTouchControls(false)
        m.setOnTouchListener { _, _ -> true } // mapa fijo: la página se desplaza normal
        m.overlays += Polyline(m).apply {
            setPoints(geo)
            outlinePaint.color = UiTheme.accent
            outlinePaint.strokeWidth = 5 * dp
        }
        fun dot(p: GeoPoint, color: Int) = Marker(m).apply {
            position = p
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color); setStroke((2 * dp).toInt(), Color.WHITE)
                setSize((16 * dp).toInt(), (16 * dp).toInt())
            }
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setInfoWindow(null)
        }
        m.overlays += dot(geo.first(), Color.parseColor("#43A047"))
        m.overlays += dot(geo.last(), Color.parseColor("#E53935"))
        m.addOnFirstLayoutListener { _, _, _, _, _ -> m.zoomToBoundingBox(BoundingBox.fromGeoPoints(geo), false, (24 * dp).toInt()) }
        return m
    }

    private fun zones(counts: Map<Int, Int>, n: Int, color: (Int) -> Int, label: (Int) -> String = { "Z$it" }) {
        val total = counts.values.sum().coerceAtLeast(1)
        for (z in 1..n) {
            val secs = counts[z] ?: 0
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text = label(z); setTextColor(UiTheme.text); textSize = 13f }, LinearLayout.LayoutParams((36 * dp).toInt(), -2))

            val barBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            barBox.addView(View(this).apply { setBackgroundColor(color(z)) }, LinearLayout.LayoutParams(0, (14 * dp).toInt(), secs.toFloat().coerceAtLeast(0.001f)))
            barBox.addView(View(this), LinearLayout.LayoutParams(0, 1, (total - secs).toFloat().coerceAtLeast(0.001f)))
            row.addView(barBox, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "${MetricFormat.time(secs.toDouble())} · ${secs * 100 / total}%"
                setTextColor(UiTheme.dim); textSize = 12f; gravity = Gravity.END
            }, LinearLayout.LayoutParams((96 * dp).toInt(), -2))
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 3, 0, 3) })
        }
    }

    private fun statTile(label: String, value: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
        setBackgroundColor(UiTheme.fieldBg)
        addView(TextView(context).apply { text = label; textSize = 12f; setTextColor(UiTheme.dim) })
        addView(TextView(context).apply {
            text = value; textSize = 20f; setTextColor(UiTheme.text)
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        })
    }

    private fun header(t: String) {
        content.addView(TextView(this).apply {
            text = t
            setTextColor(UiTheme.accent)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, (16 * dp).toInt(), 0, (6 * dp).toInt())
        })
    }

    private fun text(t: String, dim: Boolean = false) {
        content.addView(TextView(this).apply { text = t; textSize = 14f; setTextColor(if (dim) UiTheme.dim else UiTheme.text) })
    }

    private fun button(label: String, color: Int, onClick: () -> Unit) {
        content.addView(MaterialButton(this).apply {
            text = label
            backgroundTintList = android.content.res.ColorStateList.valueOf(color)
            setTextColor(if (color == UiTheme.button) UiTheme.text else Color.WHITE)
            setOnClickListener { onClick() }
        })
    }

    private fun km(m: Double) = String.format(Locale.US, "%.2f", m / 1000)
    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)

    companion object {
        const val EXTRA_FILE = "file"
    }
}
