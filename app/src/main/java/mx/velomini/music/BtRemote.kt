package mx.velomini.music

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mx.velomini.data.AppPrefs
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors

/**
 * El ciclocomputador como control remoto Bluetooth de la música del teléfono principal.
 *
 * Se anuncia como un accesorio HID (igual que unos audífonos o un control de manubrio) y manda
 * teclas multimedia estándar: funciona sin Wi-Fi ni datos, con Android o iPhone y con cualquier
 * app de música, sin instalar nada en el teléfono principal. Requiere Android 9+ en el ciclocomputador.
 */
@SuppressLint("MissingPermission")
object BtRemote {
    enum class State { UNSUPPORTED, OFF, STARTING, WAITING_PAIR, CONNECTED }

    // Teclas "Consumer Control" (HID Usage Tables, página 0x0C)
    private const val PLAY_PAUSE = 0xCD
    private const val NEXT = 0xB5
    private const val PREVIOUS = 0xB6
    private const val VOLUME_UP = 0xE9
    private const val VOLUME_DOWN = 0xEA
    private const val MUTE = 0xE2

    /**
     * Solo "Consumer Control" (ID 1). Sin teclas de letras a propósito: si se anunciara como
     * teclado, el teléfono principal escondería su teclado en pantalla mientras esté conectado.
     */
    private val DESCRIPTOR = byteArrayOf(
        0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x01,
        0x15, 0x00, 0x26, 0xFF.toByte(), 0x03, 0x19, 0x00, 0x2A, 0xFF.toByte(), 0x03,
        0x75, 0x10, 0x95.toByte(), 0x01, 0x81.toByte(), 0x00, 0xC0.toByte(),
    )

    private val _state = MutableStateFlow(State.OFF)
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile var hostName: String? = null
        private set

    /** Canción que suena en el teléfono principal (solo iPhone, vía Apple Media Service). */
    private val _track = MutableStateFlow<RemoteTrack?>(null)
    val track: StateFlow<RemoteTrack?> = _track.asStateFlow()

    internal fun updateTrack(f: (RemoteTrack) -> RemoteTrack) {
        synchronized(this) { _track.value = f(_track.value ?: RemoteTrack()) }
    }

    internal fun clearTrack() { _track.value = null }


    private lateinit var app: Context
    internal val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /**
     * Todo lo que usa APIs de Android 9 vive en [HidSession] y solo se crea si el teléfono lo soporta.
     * Antes estaba aquí directo y en Android 8.1 tumbaba la app al abrir (NoClassDefFoundError).
     */
    private var session: HidSession? = null

    /** Control por Bluetooth LE (HID over GATT): sirve desde Android 5 si el chip puede anunciarse. */
    private var ble: BleHidSession? = null

    /** true si el control usa Bluetooth LE (el teléfono principal lo vincula desde Ajustes › Bluetooth). */
    val usesBle get() = ble != null

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    /** Conectado y con el control de música activado (el Bluetooth puede seguir solo para VeloMini Link). */
    val connected get() = _state.value == State.CONNECTED && AppPrefs.musicRemote

    internal fun adapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    internal fun setState(s: State) { _state.value = s }

    internal fun onConnected(name: String, address: String) {
        hostName = name
        AppPrefs.musicRemoteHost = address
        _state.value = State.CONNECTED
    }

    /** Se registra como accesorio HID; si ya hay un teléfono emparejado, se reconecta solo. */
    fun start() {
        ble?.musicChanged()
        if (session != null || ble != null || _state.value == State.STARTING) return
        val bt = adapter()
        if (bt == null) { _state.value = State.UNSUPPORTED; return }
        if (!bt.isEnabled) { _state.value = State.OFF; return }
        _state.value = State.STARTING
        // 1) Bluetooth LE: funciona en Android 8 (como el MT6580) y lo aceptan iPhone y Android
        if (bt.bluetoothLeAdvertiser != null) {
            val b = BleHidSession(app, DESCRIPTOR)
            ble = b
            if (b.open(bt)) {
                main.postDelayed({ if (_state.value == State.STARTING) _state.value = State.UNSUPPORTED }, 8000)
                return
            }
            ble = null
        }
        // 2) HID clásico (Android 9+)
        if (Build.VERSION.SDK_INT < 28) { _state.value = State.UNSUPPORTED; return }
        val s = HidSession(app, DESCRIPTOR)
        session = s
        // Algunos teléfonos MediaTek baratos traen el perfil HID desactivado de fábrica
        if (!s.open(bt)) { session = null; _state.value = State.UNSUPPORTED }
        else main.postDelayed({ if (_state.value == State.STARTING) _state.value = State.UNSUPPORTED }, 8000)
    }

    /** Vuelve a anunciarse para que el teléfono principal lo encuentre. */
    fun advertiseAgain() {
        ble?.startAdvertising()
    }

    /** Deja de controlar la música, pero sigue el enlace con el iPhone si se usa su GPS. */
    fun stopMusic() {
        if (AppPrefs.phoneGps && ble != null) ble?.musicChanged() else stop()
    }

    fun stop() {
        ble?.close()
        ble = null
        if (Build.VERSION.SDK_INT >= 28) session?.close(adapter())
        session = null
        if (_state.value != State.UNSUPPORTED) _state.value = State.OFF
    }

    fun playPause() = press(PLAY_PAUSE)
    fun next() = press(NEXT)
    fun previous() = press(PREVIOUS)
    fun volumeUp() = press(VOLUME_UP)
    fun volumeDown() = press(VOLUME_DOWN)
    fun mute() = press(MUTE)

    private fun press(usage: Int): Boolean {
        if (!connected) return false
        ble?.let { return it.press(usage) }
        return Build.VERSION.SDK_INT >= 28 && (session?.press(usage) ?: false)
    }

}

/** Sesión HID real. Solo se instancia en Android 9+ (API 28). */
@RequiresApi(28)
@SuppressLint("MissingPermission")
private class HidSession(private val app: Context, private val descriptor: ByteArray) {
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null

    fun open(bt: BluetoothAdapter): Boolean = bt.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            val h = proxy as BluetoothHidDevice
            hid = h
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "VeloMini Control", "Control de música del ciclocomputador", "VeloMini",
                BluetoothHidDevice.SUBCLASS1_NONE, descriptor
            )
            if (!h.registerApp(sdp, null, null, BtRemote.executor, callback)) BtRemote.setState(BtRemote.State.UNSUPPORTED)
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            BtRemote.setState(BtRemote.State.OFF)
        }
    }, BluetoothProfile.HID_DEVICE)

    fun close(bt: BluetoothAdapter?) {
        hid?.let { h ->
            host?.let { runCatching { h.disconnect(it) } }
            runCatching { h.unregisterApp() }
            bt?.closeProfileProxy(BluetoothProfile.HID_DEVICE, h)
        }
        hid = null
        host = null
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (!registered) { BtRemote.setState(BtRemote.State.OFF); return }
            BtRemote.setState(BtRemote.State.WAITING_PAIR)
            // Reconectar al último teléfono emparejado
            val saved = pluggedDevice ?: AppPrefs.musicRemoteHost?.let { addr ->
                BtRemote.adapter()?.bondedDevices?.firstOrNull { it.address == addr }
            }
            saved?.let { hid?.connect(it) }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    BtRemote.onConnected(device.name ?: device.address, device.address)
                }
                BluetoothProfile.STATE_DISCONNECTED -> if (device == host) {
                    host = null
                    BtRemote.setState(if (hid != null) BtRemote.State.WAITING_PAIR else BtRemote.State.OFF)
                }
            }
        }
    }

    /** Presiona y suelta la tecla (dos reportes). */
    fun press(usage: Int): Boolean {
        val h = hid ?: return false
        val d = host ?: return false
        BtRemote.executor.execute {
            h.sendReport(d, 1, byteArrayOf((usage and 0xFF).toByte(), (usage shr 8).toByte()))
            Thread.sleep(40)
            h.sendReport(d, 1, byteArrayOf(0, 0))
        }
        return true
    }
}
