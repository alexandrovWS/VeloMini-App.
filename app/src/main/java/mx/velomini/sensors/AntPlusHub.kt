package mx.velomini.sensors

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dsi.ant.plugins.antplus.pcc.AntPlusBikeCadencePcc
import com.dsi.ant.plugins.antplus.pcc.AntPlusBikePowerPcc
import com.dsi.ant.plugins.antplus.pcc.AntPlusBikeSpeedDistancePcc
import com.dsi.ant.plugins.antplus.pcc.AntPlusHeartRatePcc
import com.dsi.ant.plugins.antplus.pcc.MultiDeviceSearch
import com.dsi.ant.plugins.antplus.pcc.defines.DeviceState
import com.dsi.ant.plugins.antplus.pcc.defines.DeviceType
import com.dsi.ant.plugins.antplus.pcc.defines.RequestAccessResult
import com.dsi.ant.plugins.antplus.pccbase.AntPluginPcc
import com.dsi.ant.plugins.antplus.pccbase.PccReleaseHandle
import mx.velomini.data.AppPrefs
import mx.velomini.data.SavedSensor
import mx.velomini.ride.RideEngine
import java.math.BigDecimal
import java.util.EnumSet

/**
 * Sensores ANT+ con la librería oficial de Garmin (antpluginlib 3.9).
 * En el teléfono hace falta: ANT Radio Service + ANT+ Plugins Service y, si el
 * teléfono no trae radio ANT, ANT USB Service + una memoria ANT+ USB por OTG.
 *
 * Los sensores se guardan con dirección "ant:<TIPO>:<número>" junto a los BLE.
 */
object AntPlusHub {
    private const val PREFIX = "ant:"
    private const val RETRY_MS = 8000L
    private const val MAX_RETRY_MS = 60_000L
    private val SEARCH_TYPES = EnumSet.of(
        DeviceType.HEARTRATE, DeviceType.BIKE_SPDCAD, DeviceType.BIKE_SPD, DeviceType.BIKE_CADENCE, DeviceType.BIKE_POWER
    )

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val handles = HashMap<String, MutableList<PccReleaseHandle<*>>>()
    /** Sensores que queremos conectados; los reintentos solo aplican a estos. */
    private val wanted = HashSet<String>()
    private val attempts = HashMap<String, Int>()
    private var search: MultiDeviceSearch? = null

    /** Último problema de la radio ANT (servicio faltante, memoria USB no detectada…), para mostrarlo. */
    @Volatile var lastProblem: String? = null
        private set

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun isAnt(address: String) = address.startsWith(PREFIX)

    fun pluginsInstalled() = AntPluginPcc.getInstalledPluginsVersionNumber(app) > 0

    fun typesFor(t: DeviceType): Set<SensorType> = when (t) {
        DeviceType.HEARTRATE -> setOf(SensorType.HR)
        DeviceType.BIKE_POWER -> setOf(SensorType.POWER)
        else -> setOf(SensorType.CSC)
    }

    // ---------- Búsqueda ----------

    fun startSearch(onFound: (SensorHub.Found) -> Unit, onStopped: (String?) -> Unit): Boolean {
        if (!pluginsInstalled()) {
            lastProblem = "Falta ANT+ Plugins Service"
            onStopped(lastProblem)
            return false
        }
        stopSearch()
        val rssi = HashMap<Int, Int>()
        val found = HashMap<Int, SensorHub.Found>()
        search = MultiDeviceSearch(app, SEARCH_TYPES, object : MultiDeviceSearch.SearchCallbacks {
            override fun onSearchStarted(supportsRssi: MultiDeviceSearch.RssiSupport) {
                lastProblem = null
            }

            override fun onDeviceFound(device: com.dsi.ant.plugins.antplus.pccbase.MultiDeviceSearch.MultiDeviceSearchResult) {
                val f = SensorHub.Found(
                    address = "$PREFIX${device.antDeviceType.name}:${device.antDeviceNumber}",
                    name = "${device.deviceDisplayName} (ANT+)",
                    rssi = rssi[device.resultID] ?: -99,
                    types = typesFor(device.antDeviceType),
                )
                found[device.resultID] = f
                main.post { onFound(f) }
            }

            override fun onSearchStopped(reason: RequestAccessResult) {
                val msg = problemFor(reason)
                lastProblem = msg
                main.post { onStopped(msg) }
            }
        }, MultiDeviceSearch.RssiCallback { resultId, value ->
            rssi[resultId] = value
            found[resultId]?.let { f -> main.post { onFound(f.copy(rssi = value)) } }
        })
        return true
    }

    fun stopSearch() {
        search?.close()
        search = null
    }

    // ---------- Conexión ----------

    fun connectSaved() {
        AppPrefs.sensors.filter { isAnt(it.address) }.forEach { connect(it.address) }
    }

    fun connect(address: String) {
        wanted += address
        if (handles.containsKey(address) || !pluginsInstalled()) return
        val parts = address.removePrefix(PREFIX).split(":")
        val type = runCatching { DeviceType.valueOf(parts[0]) }.getOrNull() ?: return
        val number = parts.getOrNull(1)?.toIntOrNull() ?: return
        val list = ArrayList<PccReleaseHandle<*>>()
        handles[address] = list
        setState(address, SensorHub.ConnState.CONNECTING)

        val state = AntPluginPcc.IDeviceStateChangeReceiver { s -> onState(address, s) }
        when (type) {
            DeviceType.HEARTRATE -> list += AntPlusHeartRatePcc.requestAccess(app, number, 0, receiver<AntPlusHeartRatePcc>(address) { pcc ->
                pcc.subscribeHeartRateDataEvent { _, _, bpm, _, _, dataState ->
                    if (dataState == AntPlusHeartRatePcc.DataState.LIVE_DATA) RideEngine.onHeartRate(bpm)
                    else if (dataState == AntPlusHeartRatePcc.DataState.ZERO_DETECTED) RideEngine.onHeartRate(0)
                }
            }, state)

            DeviceType.BIKE_POWER -> list += AntPlusBikePowerPcc.requestAccess(app, number, 0, receiver<AntPlusBikePowerPcc>(address) { pcc ->
                pcc.subscribeCalculatedPowerEvent { _, _, _, watts -> RideEngine.onPower(watts.toInt()) }
                pcc.subscribeCalculatedCrankCadenceEvent { _, _, _, rpm -> RideEngine.onCadence(rpm.toInt()) }
            }, state)

            DeviceType.BIKE_SPDCAD, DeviceType.BIKE_SPD, DeviceType.BIKE_CADENCE -> {
                val combined = type == DeviceType.BIKE_SPDCAD
                if (type != DeviceType.BIKE_CADENCE) {
                    list += AntPlusBikeSpeedDistancePcc.requestAccess(app, number, 0, combined, receiver<AntPlusBikeSpeedDistancePcc>(address) { pcc ->
                        pcc.subscribeCalculatedSpeedEvent(object :
                            AntPlusBikeSpeedDistancePcc.CalculatedSpeedReceiver(BigDecimal(AppPrefs.wheelCircumferenceM)) {
                            override fun onNewCalculatedSpeed(t: Long, f: EnumSet<com.dsi.ant.plugins.antplus.pcc.defines.EventFlag>, mps: BigDecimal) {
                                RideEngine.onWheelSpeed(mps.toDouble())
                            }
                        })
                    }, state)
                }
                if (type != DeviceType.BIKE_SPD) {
                    list += AntPlusBikeCadencePcc.requestAccess(app, number, 0, combined, receiver<AntPlusBikeCadencePcc>(address) { pcc ->
                        pcc.subscribeCalculatedCadenceEvent { _, _, rpm -> RideEngine.onCadence(rpm.toInt()) }
                    }, state)
                }
            }

            else -> Unit
        }
    }

    fun disconnect(address: String) {
        wanted -= address
        attempts.remove(address)

        closeHandles(address)
    }

    fun disconnectAll() {
        wanted.clear()
        handles.keys.toList().forEach { closeHandles(it) }
    }

    private fun closeHandles(address: String) {
        handles.remove(address)?.forEach { it.close() }
    }

    fun save(found: SensorHub.Found) {
        AppPrefs.sensors = AppPrefs.sensors.filter { it.address != found.address } +
            SavedSensor(found.address, found.name, found.types)
        connect(found.address)
    }

    // ---------- Internos ----------

    private fun <T : AntPluginPcc> receiver(address: String, onReady: (T) -> Unit) =
        AntPluginPcc.IPluginAccessResultReceiver<T> { pcc, result, initial ->
            if (result == RequestAccessResult.SUCCESS && pcc != null) {
                lastProblem = null
                onReady(pcc)
                onState(address, initial)
            } else {
                lastProblem = problemFor(result)
                setState(address, SensorHub.ConnState.DISCONNECTED)
                retry(address, result)
            }
        }

    private fun onState(address: String, s: DeviceState) {
        when (s) {
            DeviceState.TRACKING -> {
                attempts.remove(address)
                setState(address, SensorHub.ConnState.CONNECTED)
            }
            DeviceState.SEARCHING -> setState(address, SensorHub.ConnState.CONNECTING)
            // CLOSED llega cuando nosotros cerramos: no se reintenta
            DeviceState.DEAD -> {
                setState(address, SensorHub.ConnState.DISCONNECTED)
                retry(address, null)
            }
            else -> Unit
        }
    }

    /** El sensor se durmió o la memoria USB se desconectó: se vuelve a intentar mientras siga guardado. */
    private fun retry(address: String, result: RequestAccessResult?) {
        if (result == RequestAccessResult.DEPENDENCY_NOT_INSTALLED || result == RequestAccessResult.BAD_PARAMS) return
        main.post {
            if (!handles.containsKey(address)) return@post // ya hay un reintento en camino
            closeHandles(address)
            // Espera progresiva para no gastar batería si no hay memoria USB: 8 s, 16 s, 32 s… máx 1 min
            val n = attempts.getOrDefault(address, 0)
            attempts[address] = n + 1
            val delay = (RETRY_MS shl n.coerceAtMost(3)).coerceAtMost(MAX_RETRY_MS)
            main.postDelayed({
                if (address in wanted && AppPrefs.sensors.any { it.address == address }) connect(address)
            }, delay)
        }

    }

    private fun setState(address: String, s: SensorHub.ConnState) = SensorHub.updateStatus(address) { SensorHub.Status(s, it?.battery) }

    fun problemFor(r: RequestAccessResult): String? = when (r) {
        RequestAccessResult.SUCCESS, RequestAccessResult.USER_CANCELLED, RequestAccessResult.SEARCH_TIMEOUT -> null
        RequestAccessResult.ADAPTER_NOT_DETECTED -> "No se detecta radio ANT: conecta la memoria ANT+ USB con el adaptador OTG"
        RequestAccessResult.DEPENDENCY_NOT_INSTALLED -> "Falta instalar: ${AntPluginPcc.getMissingDependencyName() ?: "servicio ANT"}"
        // Sin memoria USB el servicio responde así tras fallar la radio: el caso más común
        RequestAccessResult.CHANNEL_NOT_AVAILABLE -> "No hay radio ANT libre: conecta la memoria ANT+ USB por OTG (o ciérrala en otra app)"

        RequestAccessResult.DEVICE_ALREADY_IN_USE -> "El sensor ya está en uso por otra app"
        else -> "Error ANT+: ${r.name}"
    }

    /** Paquete faltante para mandar al usuario a Play Store. */
    fun missingPackage(): String? = AntPluginPcc.getMissingDependencyPackageName()
}
