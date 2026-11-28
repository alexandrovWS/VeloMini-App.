package mx.velomini.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mx.velomini.data.AppPrefs
import mx.velomini.data.SavedSensor
import mx.velomini.ride.RideEngine
import java.util.UUID

/**
 * Sensores Bluetooth Low Energy estándar (perfiles GATT de Bluetooth SIG):
 * pulsómetros, sensores de velocidad/cadencia y potenciómetros.
 */
@SuppressLint("MissingPermission")
object SensorHub {
    private fun uuid16(v: Int) = UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", v))

    val HR_SERVICE: UUID = uuid16(0x180D)
    val CSC_SERVICE: UUID = uuid16(0x1816)
    val POWER_SERVICE: UUID = uuid16(0x1818)
    val FTMS_SERVICE: UUID = uuid16(0x1826)
    private val INDOOR_BIKE_DATA = uuid16(0x2AD2)
    private val HR_MEAS = uuid16(0x2A37)
    private val CSC_MEAS = uuid16(0x2A5B)
    private val POWER_MEAS = uuid16(0x2A63)
    private val BATTERY_SERVICE = uuid16(0x180F)
    private val BATTERY_LEVEL = uuid16(0x2A19)
    private val CCCD = uuid16(0x2902)

    enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED }
    data class Status(val state: ConnState, val battery: Int? = null)
    data class Found(val address: String, val name: String, val rssi: Int, val types: Set<SensorType>)

    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status.asStateFlow()

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val conns = HashMap<String, Conn>()
    private var scanCallback: ScanCallback? = null

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun adapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    private fun granted(p: String) = ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED

    fun canConnect() = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)

    fun canScan() = if (Build.VERSION.SDK_INT >= 31) granted(Manifest.permission.BLUETOOTH_SCAN)
    else granted(Manifest.permission.ACCESS_FINE_LOCATION)

    fun connectSaved() {
        AppPrefs.sensors.filterNot { AntPlusHub.isAnt(it.address) }.forEach { connect(it.address) }
        AntPlusHub.connectSaved()
    }

    fun connect(address: String) {
        if (AntPlusHub.isAnt(address)) return AntPlusHub.connect(address)
        if (!canConnect() || adapter()?.isEnabled != true || conns.containsKey(address)) return
        val device = try {
            adapter()!!.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            return
        }
        conns[address] = Conn(device).also { it.open(autoConnect = false) }
    }

    fun disconnectAll() {
        conns.values.forEach { it.close() }
        conns.clear()
        AntPlusHub.disconnectAll()
        _status.value = emptyMap()
    }

    fun add(found: Found) {
        if (AntPlusHub.isAnt(found.address)) return AntPlusHub.save(found)
        AppPrefs.sensors = AppPrefs.sensors.filter { it.address != found.address } +
            SavedSensor(found.address, found.name, found.types)
        connect(found.address)
    }

    fun remove(address: String) {
        AppPrefs.sensors = AppPrefs.sensors.filter { it.address != address }
        conns.remove(address)?.close()
        if (AntPlusHub.isAnt(address)) AntPlusHub.disconnect(address)
        synchronized(this) { _status.value = _status.value - address }
    }

    // ---------- Búsqueda ----------

    fun startScan(onFound: (Found) -> Unit): Boolean {
        val scanner = adapter()?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return false
        if (!canScan()) return false
        stopScan()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val uuids = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
                val types = buildSet {
                    if (HR_SERVICE in uuids) add(SensorType.HR)
                    if (CSC_SERVICE in uuids) add(SensorType.CSC)
                    if (POWER_SERVICE in uuids) add(SensorType.POWER)
                    if (FTMS_SERVICE in uuids) add(SensorType.TRAINER)
                }
                val name = result.device.name ?: result.scanRecord?.deviceName
                if (types.isEmpty() && name == null) return
                onFound(Found(result.device.address, name ?: result.device.address, result.rssi, types))
            }
        }
        scanCallback = cb
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        return true
    }

    fun stopScan() {
        val cb = scanCallback ?: return
        scanCallback = null
        try {
            adapter()?.bluetoothLeScanner?.stopScan(cb)
        } catch (e: Exception) {
        }
    }

    /** Estado común de sensores BLE y ANT+ para la pantalla de Sensores y la de inicio. */
    fun updateStatus(address: String, update: (Status?) -> Status) {
        synchronized(this) { _status.value = _status.value + (address to update(_status.value[address])) }
    }

    private fun setStatus(address: String, update: (Status?) -> Status) = updateStatus(address, update)


    // ---------- Conexión GATT ----------

    private class Conn(val device: BluetoothDevice) : BluetoothGattCallback() {
        private var gatt: BluetoothGatt? = null
        private var closed = false
        private val ops = ArrayDeque<(BluetoothGatt) -> Boolean>()
        private var busy = false
        private val wheel = RevCalc(0xFFFFFFFFL)
        private val crank = RevCalc(0xFFFFL)
        private val powerCrank = RevCalc(0xFFFFL)

        fun open(autoConnect: Boolean) {
            setStatus(device.address) { Status(ConnState.CONNECTING, it?.battery) }
            gatt = device.connectGatt(app, autoConnect, this, BluetoothDevice.TRANSPORT_LE)
        }

        fun close() {
            closed = true
            gatt?.disconnect()
            gatt?.close()
            gatt = null
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                setStatus(device.address) { Status(ConnState.DISCONNECTED, it?.battery) }
                g.close()
                synchronized(this) { ops.clear(); busy = false }
                main.post {
                    if (gatt === g) gatt = null
                    // Reconexión automática cuando el sensor vuelva a estar en rango
                    if (!closed && gatt == null) open(autoConnect = true)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { g.disconnect(); return }
            setStatus(device.address) { Status(ConnState.CONNECTED, it?.battery) }
            // Un rodillo inteligente suele exponer FTMS y también Cycling Power: si tiene FTMS se usa solo FTMS
            val hasFtms = g.getService(FTMS_SERVICE)?.getCharacteristic(INDOOR_BIKE_DATA) != null
            val wanted = buildList {
                add(HR_SERVICE to HR_MEAS)
                add(CSC_SERVICE to CSC_MEAS)
                if (hasFtms) add(FTMS_SERVICE to INDOOR_BIKE_DATA) else add(POWER_SERVICE to POWER_MEAS)
            }
            for ((svc, ch) in wanted) {
                g.getService(svc)?.getCharacteristic(ch)?.let { c -> enqueue { enableNotify(it, c) } }
            }
            g.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)?.let { c ->
                enqueue { it.readCharacteristic(c) }
            }
        }

        @Suppress("DEPRECATION")
        private fun enableNotify(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD) ?: return false
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            return g.writeDescriptor(d)
        }

        /** Android solo permite una operación GATT a la vez: se encolan. */
        private fun enqueue(op: (BluetoothGatt) -> Boolean) {
            synchronized(this) { ops.addLast(op) }
            next()
        }

        private fun next() {
            synchronized(this) {
                if (busy) return
                while (ops.isNotEmpty()) {
                    val g = gatt ?: return
                    if (ops.removeFirst()(g)) { busy = true; return }
                }
            }
        }

        private fun opDone() {
            synchronized(this) { busy = false }
            next()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = opDone()

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            val v = c.value
            if (c.uuid == BATTERY_LEVEL && status == BluetoothGatt.GATT_SUCCESS && v != null && v.isNotEmpty()) {
                setStatus(device.address) { Status(it?.state ?: ConnState.CONNECTED, v[0].toInt() and 0xFF) }
            }
            opDone()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val v = c.value ?: return
            val now = SystemClock.elapsedRealtime()
            when (c.uuid) {
                HR_MEAS -> BleParsers.heartRate(v)?.let { RideEngine.onHeartRate(it) }
                CSC_MEAS -> {
                    val r = BleParsers.csc(v, wheel, crank, now)
                    r.wheelRps?.let { RideEngine.onWheelSpeed(it * AppPrefs.wheelCircumferenceM) }
                    r.crankRps?.let { RideEngine.onCadence((it * 60).toInt()) }
                }
                INDOOR_BIKE_DATA -> {
                    val r = BleParsers.indoorBikeData(v)
                    r.speedMps?.let { RideEngine.onWheelSpeed(it) }
                    r.cadence?.let { RideEngine.onCadence(it) }
                    r.watts?.let { RideEngine.onPower(it.coerceAtLeast(0)) }
                    r.hr?.let { RideEngine.onHeartRate(it) }
                }
                POWER_MEAS -> {

                    val r = BleParsers.power(v, powerCrank, now)
                    r.watts?.let { RideEngine.onPower(it) }
                    r.crankRps?.let { RideEngine.onCadence((it * 60).toInt()) }
                }
            }
        }
    }
}
