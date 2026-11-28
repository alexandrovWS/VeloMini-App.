package mx.velomini.music

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.ParcelUuid
import mx.velomini.data.AppPrefs
import mx.velomini.link.PhoneLink
import java.util.UUID

/**
 * Control multimedia por Bluetooth LE (perfil "HID over GATT", el de los botones de manubrio).
 * Funciona en Android 5+ si el chip puede anunciarse (el MT6580 sí) y lo aceptan iPhone y Android
 * como accesorio, sin instalar nada en el teléfono principal ni usar internet.
 * El mismo servidor lleva "VeloMini Link" ([PhoneLink]): la app de iPhone le pasa su GPS al ciclo.
 */
@SuppressLint("MissingPermission")
internal class BleHidSession(private val app: Context, private val reportMap: ByteArray) {
    private fun uuid16(v: Int) = UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", v))

    private val HID_SERVICE = uuid16(0x1812)
    private val HID_INFO = uuid16(0x2A4A)
    private val REPORT_MAP = uuid16(0x2A4B)
    private val CONTROL_POINT = uuid16(0x2A4C)
    private val REPORT = uuid16(0x2A4D)
    private val PROTOCOL_MODE = uuid16(0x2A4E)
    private val DEVICE_INFO = uuid16(0x180A)
    private val MANUFACTURER = uuid16(0x2A29)
    private val PNP_ID = uuid16(0x2A50)
    private val BATTERY = uuid16(0x180F)
    private val BATTERY_LEVEL = uuid16(0x2A19)
    private val CCCD = uuid16(0x2902)
    private val REPORT_REF = uuid16(0x2908)

    private val manager = app.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private lateinit var report: BluetoothGattCharacteristic
    private lateinit var linkStatus: BluetoothGattCharacteristic
    /** Todos los conectados (el teléfono principal y, por ejemplo, una computadora de pruebas). */
    private val connected = java.util.Collections.synchronizedSet(HashSet<BluetoothDevice>())
    /** Suscritos al estado de VeloMini Link. */
    private val linkSubscribers = java.util.Collections.synchronizedSet(HashSet<BluetoothDevice>())
    private val pendingServices = ArrayDeque<BluetoothGattService>()
    private var host: BluetoothDevice? = null
    private var advertising = false
    private var ams: AmsClient? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Pide al iPhone qué canción suena (Apple Media Service). Necesita el vínculo ya hecho, así que
     * se intenta varias veces tras conectar; en un Android no existe AMS y se deja de intentar.
     */
    private fun tryAms(device: BluetoothDevice, attempt: Int = 0) {
        if (host != device || attempt > 6) return
        val current = ams
        if (current?.available == true || current?.available == false) return
        if (device.bondState == BluetoothDevice.BOND_BONDED && current == null) {
            ams = AmsClient(app, device).also { it.connect() }
        } else if (current != null && current.available == null && attempt >= 3) {
            current.close(); ams = null // reintento limpio
        }
        main.postDelayed({ tryAms(device, attempt + 1) }, 4000)
    }

    /** Valores que el teléfono principal lee (algunas lecturas llegan en varios trozos: offset). */
    private val values = HashMap<UUID, ByteArray>()

    fun open(bt: BluetoothAdapter): Boolean {
        if (bt.bluetoothLeAdvertiser == null) return false
        val s = manager.openGattServer(app, callback) ?: return false
        server = s
        pendingServices += hidService()
        pendingServices += deviceInfoService()
        pendingServices += batteryService()
        pendingServices += linkService()
        PhoneLink.sender = ::notifyLinkStatus
        addNextService()
        return true
    }

    /** Se activó o desactivó el control de música con el Bluetooth ya encendido. */
    fun musicChanged() {
        val h = host ?: return
        if (AppPrefs.musicRemote) {
            BtRemote.onConnected(h.name ?: "tu teléfono", h.address)
            tryAms(h)
        } else {
            ams?.close()
            ams = null
            BtRemote.clearTrack()
        }
    }

    fun close() {
        PhoneLink.sender = null
        linkSubscribers.clear()
        connected.clear()
        stopAdvertising()
        ams?.close()
        ams = null
        BtRemote.clearTrack()
        host?.let { server?.cancelConnection(it) }
        server?.close()
        server = null
        host = null
    }

    // ---------- Servicios GATT ----------

    private fun chr(uuid: UUID, props: Int, perms: Int, value: ByteArray): BluetoothGattCharacteristic {
        values[uuid] = value
        return BluetoothGattCharacteristic(uuid, props, perms)
    }

    private fun hidService() = BluetoothGattService(HID_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        val encRead = BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED
        // bcdHID 1.11, sin país, "normalmente conectable"
        addCharacteristic(chr(HID_INFO, BluetoothGattCharacteristic.PROPERTY_READ, encRead, byteArrayOf(0x11, 0x01, 0x00, 0x02)))
        addCharacteristic(chr(REPORT_MAP, BluetoothGattCharacteristic.PROPERTY_READ, encRead, reportMap))
        addCharacteristic(
            chr(
                CONTROL_POINT, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED, byteArrayOf(0)
            )
        )
        addCharacteristic(
            chr(
                PROTOCOL_MODE,
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                encRead or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED, byteArrayOf(0x01)
            )
        )
        report = chr(
            REPORT, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            encRead, byteArrayOf(0, 0)
        ).apply {
            addDescriptor(BluetoothGattDescriptor(CCCD,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED))
            // Report ID 1, tipo Input
            addDescriptor(BluetoothGattDescriptor(REPORT_REF, BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED))
        }
        addCharacteristic(report)
    }

    private fun deviceInfoService() = BluetoothGattService(DEVICE_INFO, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        val read = BluetoothGattCharacteristic.PERMISSION_READ
        addCharacteristic(chr(MANUFACTURER, BluetoothGattCharacteristic.PROPERTY_READ, read, "VeloMini".toByteArray()))
        // PnP ID: fuente USB, vendor/producto genéricos, versión 1.0
        addCharacteristic(chr(PNP_ID, BluetoothGattCharacteristic.PROPERTY_READ, read,
            byteArrayOf(0x02, 0x6B, 0x1D, 0x46, 0x02, 0x00, 0x01)))
    }

    private fun batteryService() = BluetoothGattService(BATTERY, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(chr(BATTERY_LEVEL, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ, byteArrayOf(100)))
    }

    /** VeloMini Link: sin cifrado, para que la app del iPhone funcione aunque no se haya vinculado. */
    private fun linkService() = BluetoothGattService(PhoneLink.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(BluetoothGattCharacteristic(
            PhoneLink.LOCATION,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        ))
        linkStatus = BluetoothGattCharacteristic(
            PhoneLink.STATUS,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        ).apply {
            addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        }
        addCharacteristic(linkStatus)
    }

    @Suppress("DEPRECATION")
    private fun notifyLinkStatus(v: ByteArray) {
        val s = server ?: return
        val subs = synchronized(linkSubscribers) { linkSubscribers.toList() }
        if (subs.isEmpty()) return
        BtRemote.executor.execute {
            linkStatus.value = v
            subs.forEach { runCatching { s.notifyCharacteristicChanged(it, linkStatus, false) } }
        }
    }

    /** Android solo deja agregar un servicio a la vez. */
    private fun addNextService() {
        val next = pendingServices.removeFirstOrNull()
        if (next != null) server?.addService(next) else startAdvertising()
    }

    // ---------- Anuncio (para que el teléfono principal lo encuentre) ----------

    fun startAdvertising() {
        if (advertising) return
        val adv = manager.adapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            // Equilibrado: el iPhone lo encuentra igual y gasta menos que "baja latencia"
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(HID_SERVICE))
            .addServiceUuid(ParcelUuid(PhoneLink.SERVICE)) // 25 de 31 bytes: cabe
            .build()
        val scanResponse = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        adv.startAdvertising(settings, data, scanResponse, advCallback)
        advertising = true
    }

    private fun stopAdvertising() {
        if (!advertising) return
        runCatching { manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advCallback) }
        advertising = false
    }

    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            if (host == null) BtRemote.setState(BtRemote.State.WAITING_PAIR)
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            // Algunos chips no se anuncian mientras ya tienen una conexión: eso no es "no compatible"
            if (connected.isNotEmpty()) return
            BtRemote.setState(BtRemote.State.UNSUPPORTED)
        }
    }

    private fun adoptHost(device: BluetoothDevice) {
        if (host != device || device !in connected) return
        if (device.bondState == BluetoothDevice.BOND_NONE && PhoneLink.isClient(device.address)) {
            // Solo usa el Link (p. ej. una computadora): no es el control de música; seguir anunciándose
            host = null
            startAdvertising()
            return
        }
        // iPhone y Android piden emparejar al leer datos cifrados; aquí se acelera
        if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond()
        if (!AppPrefs.musicRemote) { BtRemote.setState(BtRemote.State.CONNECTED); return }
        BtRemote.onConnected(device.name ?: "tu teléfono", device.address)
        tryAms(device)
    }

    // ---------- Servidor GATT ----------

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) = addNextService()

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected += device
                if (host != null) return
                host = device
                stopAdvertising() // ya conectado: anunciarse solo gastaría batería
                // ¿Es el teléfono principal o solo un cliente de VeloMini Link sin vincular? Se decide en 3 s
                main.postDelayed({ adoptHost(device) }, 3000)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected -= device
                linkSubscribers -= device
                if (device != host) return
                host = null
                ams?.close()
                ams = null
                BtRemote.clearTrack()

                advertising = false
                BtRemote.setState(BtRemote.State.WAITING_PAIR)
                startAdvertising() // para que se reconecte solo
            }
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, c: BluetoothGattCharacteristic) {
            val v = if (c.uuid == PhoneLink.STATUS) PhoneLink.lastStatus else values[c.uuid] ?: ByteArray(0)
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset,
                if (offset < v.size) v.copyOfRange(offset, v.size) else ByteArray(0))
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, d: BluetoothGattDescriptor) {
            val v = when (d.uuid) {
                REPORT_REF -> byteArrayOf(0x01, 0x01)
                CCCD -> if (d.characteristic.uuid == PhoneLink.STATUS && device !in linkSubscribers) byteArrayOf(0, 0) else byteArrayOf(0x01, 0x00)
                else -> ByteArray(0)
            }
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset,
                if (offset < v.size) v.copyOfRange(offset, v.size) else ByteArray(0))
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, d: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            if (d.uuid == CCCD && d.characteristic.uuid == PhoneLink.STATUS) {
                if (value != null && value.isNotEmpty() && value[0].toInt() and 1 != 0) {
                    linkSubscribers += device
                    notifyLinkStatus(PhoneLink.lastStatus)
                } else linkSubscribers -= device
            }
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, c: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            if (c.uuid == PhoneLink.LOCATION && value != null) PhoneLink.onLocationWrite(device.address, value)
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }
    }

    /** Presiona y suelta la tecla multimedia (Consumer Control, 16 bits). */
    @Suppress("DEPRECATION")
    fun press(usage: Int): Boolean {
        val s = server ?: return false
        val d = host ?: return false
        BtRemote.executor.execute {
            report.value = byteArrayOf((usage and 0xFF).toByte(), (usage shr 8).toByte())
            s.notifyCharacteristicChanged(d, report, false)
            Thread.sleep(60)
            report.value = byteArrayOf(0, 0)
            s.notifyCharacteristicChanged(d, report, false)
        }
        return true
    }
}
