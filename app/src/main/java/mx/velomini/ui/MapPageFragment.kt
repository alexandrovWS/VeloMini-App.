package mx.velomini.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.launch
import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.data.Metric
import mx.velomini.data.MetricFormat
import mx.velomini.ride.Gpx
import mx.velomini.ride.RideEngine
import mx.velomini.ride.RideMetrics
import mx.velomini.data.OfflineMaps
import org.osmdroid.mapsforge.MapsForgeTileProvider
import org.osmdroid.mapsforge.MapsForgeTileSource
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.overlay.CopyrightOverlay

import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline

import org.osmdroid.views.overlay.TilesOverlay

/** Mapa OpenStreetMap con el recorrido, la posición y una ruta GPX a seguir. */
class MapPageFragment : Fragment() {
    private lateinit var map: MapView
    private lateinit var trackLine: Polyline
    private lateinit var routeLine: Polyline
    private lateinit var me: Marker
    private var follow = true
    private var courseUp = false
    private lateinit var dotIcon: android.graphics.drawable.Drawable
    private lateinit var arrowIcon: android.graphics.drawable.Drawable
    private lateinit var accuracy: Polygon
    private var drawnPoints = 0
    private var shownRouteSize = -1
    private val topFields = listOf(Metric.SPEED, Metric.DISTANCE, Metric.ROUTE_REMAINING)
    private lateinit var topViews: List<FieldView>

    private val pickRoute = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        try {
            val pts = requireContext().contentResolver.openInputStream(uri)!!.use { Gpx.readRoute(it) }
            if (pts.size < 2) throw IllegalArgumentException()
            RideEngine.setRoute(pts)
            map.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts.map { GeoPoint(it.lat, it.lon) }), true, 40)
            follow = false
            Toast.makeText(requireContext(), "Ruta cargada: ${pts.size} puntos", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "No se pudo leer el GPX", Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val root = FrameLayout(ctx)

        map = MapView(ctx).apply {
            // Con un mapa descargado se dibuja en el teléfono (sin datos); si no, OpenStreetMap en línea
            val offline = OfflineMaps.files(ctx)
            if (offline.isNotEmpty()) {
                val source = MapsForgeTileSource.createFromFiles(offline.toTypedArray())
                tileProvider = MapsForgeTileProvider(SimpleRegisterReceiver(ctx), source, null)
            } else {
                setTileSource(TileSourceFactory.MAPNIK)
            }
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(17.5)
            isTilesScaledToDpi = true
            // ViewPager2 despega la vista al deslizar; sin esto osmdroid destruye las líneas y truena
            setDestroyMode(false)

            if (AppPrefs.darkMap) overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
            // El mapa se queda con los gestos; las páginas se cambian tocando los puntos o con volumen
            // El mapa se queda con los gestos para moverlo, EXCEPTO si el dedo empieza en la orilla:
            // así deslizar desde el borde cambia de pantalla como en las demás.
            val edge = 40 * dp
            var fromEdge = false
            setOnTouchListener { v, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    fromEdge = e.x < edge || e.x > v.width - edge
                    v.parent.requestDisallowInterceptTouchEvent(!fromEdge)
                }
                if (e.actionMasked == MotionEvent.ACTION_MOVE && !fromEdge) follow = false
                false
            }
        }
        root.addView(map, FrameLayout.LayoutParams(-1, -1))

        routeLine = Polyline(map).apply {
            outlinePaint.color = Color.parseColor("#2979FF")
            outlinePaint.strokeWidth = 9 * dp
        }
        trackLine = Polyline(map).apply {
            outlinePaint.color = Color.parseColor("#FF6D00")
            outlinePaint.strokeWidth = 6 * dp
        }
        // Posición como en Google Maps: punto azul quieto, flecha hacia donde avanzas al moverte
        dotIcon = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#2979FF"))
            setStroke((3 * dp).toInt(), Color.WHITE)
            setSize((22 * dp).toInt(), (22 * dp).toInt())
        }
        arrowIcon = androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.ic_nav_arrow)!!
        me = Marker(map).apply {
            icon = dotIcon
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setInfoWindow(null)
            isFlat = true // gira con el mapa en modo "dirección arriba"
        }
        // Círculo azul de precisión: más chico = más exacto
        accuracy = Polygon(map).apply {
            fillPaint.color = Color.argb(40, 41, 121, 255)
            outlinePaint.color = Color.argb(110, 41, 121, 255)
            outlinePaint.strokeWidth = 1.5f * dp
            setInfoWindow(null)
        }
        map.overlays.addAll(listOf(accuracy, routeLine, trackLine, me))
        map.overlays.add(CopyrightOverlay(ctx).apply { setTextSize(9) }) // © colaboradores de OpenStreetMap

        // Franja superior con datos clave
        val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        topViews = topFields.map { m ->
            FieldView(ctx).also {
                it.setMetric(m)
                it.alpha = 0.92f
                strip.addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(2, 2, 2, 2) })
            }
        }
        root.addView(strip, FrameLayout.LayoutParams(-1, (64 * dp).toInt(), Gravity.TOP))

        // Botones laterales
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun fab(icon: Int, action: () -> Unit) = FloatingActionButton(ctx).apply {
            size = FloatingActionButton.SIZE_MINI
            setImageResource(icon)
            setOnClickListener { action() }
            buttons.addView(this, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, (4 * dp).toInt(), 0, 0) })
        }
        fab(R.drawable.ic_add) { map.controller.zoomIn() }
        fab(R.drawable.ic_remove) { map.controller.zoomOut() }
        fab(R.drawable.ic_my_location) { follow = true; centerOnMe(RideEngine.metrics.value, animate = true) }
        // Norte arriba ⇄ dirección de avance arriba (como la brújula de Maps)
        fab(R.drawable.ic_explore) {
            courseUp = !courseUp
            if (!courseUp) map.mapOrientation = 0f
            android.widget.Toast.makeText(ctx, if (courseUp) "Dirección de avance arriba" else "Norte arriba", android.widget.Toast.LENGTH_SHORT).show()
        }

        fab(R.drawable.ic_route) { pickRoute.launch(arrayOf("*/*")) }
        fab(R.drawable.ic_download) { startActivity(android.content.Intent(ctx, OfflineMapsActivity::class.java)) }
        root.addView(buttons, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = (8 * dp).toInt()
        })
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        drawnPoints = 0
        shownRouteSize = -1
        viewLifecycleOwner.lifecycleScope.launch {
            // El mapa es lo más caro de dibujar: solo se actualiza cuando está en pantalla
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                RideEngine.metrics.collect { update(it) }
            }
        }
    }

    private fun update(m: RideMetrics) {
        topFields.forEachIndexed { i, metric -> topViews[i].setValue(MetricFormat.value(metric, m), null) }

        // Ruta planificada
        val route = RideEngine.route
        if (route.size != shownRouteSize) {
            shownRouteSize = route.size
            routeLine.setPoints(route.map { GeoPoint(it.lat, it.lon) })
        }

        // Recorrido: solo se añaden los puntos nuevos
        if (RideEngine.trackSize() < drawnPoints) {
            drawnPoints = 0
            trackLine.setPoints(emptyList())
        }
        val fresh = RideEngine.trackFrom(drawnPoints)
        for (p in fresh) if (p.lat != null && p.lon != null) trackLine.addPoint(GeoPoint(p.lat, p.lon))

        drawnPoints += fresh.size

        if (m.lat != null && m.lon != null) {
            me.position = GeoPoint(m.lat, m.lon)
            // Flecha solo al avanzar (el rumbo del GPS no sirve parado); punto azul si estás quieto
            val heading = m.headingDeg
            val moving = (m.speedKmh ?: 0.0) > 4
            if (moving && heading != null) {
                me.icon = arrowIcon
                me.rotation = -heading
                if (courseUp) map.mapOrientation = -heading
            } else {
                me.icon = dotIcon
                me.rotation = 0f
            }
            val acc = m.gpsAccuracyM
            accuracy.points = if (acc != null && acc > 3) Polygon.pointsAsCircle(GeoPoint(m.lat, m.lon), acc.toDouble()) else emptyList()
            if (follow) centerOnMe(m)
        }
        map.invalidate()
    }



    /** Seguimiento sin animación cada segundo (animar cada segundo hacía temblar el mapa en equipos lentos). */
    private fun centerOnMe(m: RideMetrics, animate: Boolean = false) {
        if (m.lat == null || m.lon == null) return
        val p = GeoPoint(m.lat, m.lon)
        if (animate) map.controller.animateTo(p) else map.controller.setCenter(p)
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        // "Rutas" desde la pantalla de inicio
        (activity as? MainActivity)?.let {
            if (it.pendingRoutePick) {
                it.pendingRoutePick = false
                pickRoute.launch(arrayOf("*/*"))
            }
        }
    }


    override fun onPause() {
        map.onPause()
        super.onPause()
    }

    override fun onDestroyView() {
        map.onDetach()
        super.onDestroyView()
    }
}
