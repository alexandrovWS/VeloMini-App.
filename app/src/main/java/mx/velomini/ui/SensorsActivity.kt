package mx.velomini.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.sensors.AntPlusHub
import mx.velomini.sensors.AntPlusSupport

import mx.velomini.sensors.SensorHub

/** Emparejar sensores BLE y ver el estado de ANT+. */
class SensorsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private lateinit var savedBox: LinearLayout
    private lateinit var foundBox: LinearLayout
    private lateinit var scanBtn: MaterialButton
    private lateinit var antStatus: TextView
    private lateinit var antFix: MaterialButton
    private val found = LinkedHashMap<String, SensorHub.Found>()
    private var scanning = false
    private var bleScanning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        content = findViewById(R.id.content)

        header("Sensores guardados (Bluetooth y ANT+)")
        savedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(savedBox)

        scanBtn = MaterialButton(this).apply {
            text = "Buscar sensores"
            setOnClickListener { if (scanning) stopScan() else startScan() }
        }
        content.addView(scanBtn)
        foundBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(foundBox)

        header("ANT+ (memoria USB por OTG)")
        antStatus = text("", dim = true)
        content.addView(antStatus)
        antFix = MaterialButton(this).apply { visibility = View.GONE }
        content.addView(antFix)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SensorHub.status.collect { renderSaved() }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onResume() {
        super.onResume()
        SensorHub.connectSaved() // por si se acaba de encender el Bluetooth o se conectó la memoria ANT+
        renderAnt(AntPlusHub.lastProblem)
    }

    /** Estado de los servicios ANT+ y botón para instalar lo que falte desde Play Store. */
    private fun renderAnt(problem: String?) {
        antStatus.text = AntPlusSupport.describe(this) + (problem?.let { "\n\n⚠ $it" } ?: "")
        val missing = AntPlusSupport.firstMissing(this)
        if (missing == null) antFix.visibility = View.GONE
        else {
            antFix.visibility = View.VISIBLE
            antFix.text = "Instalar ${missing.second}"
            antFix.setOnClickListener {
                val market = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${missing.first}"))
                try {
                    startActivity(market)
                } catch (e: android.content.ActivityNotFoundException) {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=${missing.first}")))
                }
            }
        }
    }

    override fun onPause() {
        stopScan()
        super.onPause()
    }

    @SuppressLint("MissingPermission")
    private fun startScan() {
        found.clear()
        renderFound()
        val onFound: (SensorHub.Found) -> Unit = { f ->
            runOnUiThread {
                found[f.address] = f
                renderFound()
            }
        }
        // Bluetooth y ANT+ buscan a la vez; basta con que uno esté disponible
        val adapter = SensorHub.adapter()
        if (adapter != null && !adapter.isEnabled && SensorHub.canConnect()) {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
        val ble = adapter?.isEnabled == true && SensorHub.startScan(onFound)
        bleScanning = ble
        val ant = AntPlusHub.startSearch(onFound) { problem ->
            renderAnt(problem)
            if (!bleScanning) stopScan() // ANT+ terminó y no hay búsqueda Bluetooth activa
        }

        scanning = ble || ant
        if (!scanning) {
            Toast.makeText(this, "Activa el Bluetooth o instala los servicios ANT+", Toast.LENGTH_LONG).show()
            renderAnt(AntPlusHub.lastProblem)
            return
        }
        scanBtn.text = "Detener búsqueda"
        // Despierta los sensores: gira la biela / rueda o ponte el pulsómetro
        content.postDelayed({ stopScan() }, 30_000)
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        SensorHub.stopScan()
        AntPlusHub.stopSearch()
        scanBtn.text = "Buscar sensores"
    }

    private fun renderSaved() {
        savedBox.removeAllViews()
        val saved = AppPrefs.sensors
        if (saved.isEmpty()) savedBox.addView(text("Ninguno. Pulsa \"Buscar sensores\".", dim = true))
        val status = SensorHub.status.value
        for (s in saved) {
            val st = status[s.address]
            val state = when (st?.state) {
                SensorHub.ConnState.CONNECTED -> "Conectado"
                SensorHub.ConnState.CONNECTING -> "Conectando…"
                else -> "Desconectado"
            }
            val battery = st?.battery?.let { " · batería $it%" } ?: ""
            row(
                s.name,
                "${s.types.joinToString { it.label }.ifEmpty { "Tipo desconocido" }}\n$state$battery",
                if (st?.state == SensorHub.ConnState.CONNECTED) R.color.live else R.color.text_dim,
            ) {
                SensorHub.remove(s.address)
                Toast.makeText(this, "${s.name} eliminado", Toast.LENGTH_SHORT).show()
            }.also { savedBox.addView(it) }
        }
    }

    private fun renderFound() {
        foundBox.removeAllViews()
        val savedAddr = AppPrefs.sensors.map { it.address }.toSet()
        found.values.filter { it.address !in savedAddr }
            .sortedWith(compareBy({ it.types.isEmpty() }, { -it.rssi }))
            .forEach { f ->
                foundBox.addView(row(f.name, "${f.types.joinToString { it.label }.ifEmpty { "¿?" }} · ${f.rssi} dBm · tocar para añadir", R.color.accent) {
                    SensorHub.add(f)
                    found.remove(f.address)
                    renderFound()
                    renderSaved()
                })
            }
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

    private fun text(t: String, dim: Boolean = false) = TextView(this).apply {
        text = t
        textSize = 14f
        setTextColor(ContextCompat.getColor(context, if (dim) R.color.text_dim else R.color.text))
    }

    private fun row(title: String, sub: String, subColor: Int, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(ContextCompat.getColor(context, R.color.field_bg))
            addView(text(title).apply { textSize = 17f })
            addView(text(sub).apply { setTextColor(ContextCompat.getColor(context, subColor)) })
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 6, 0, 6) }
            setOnClickListener { onClick() }
        }
}
