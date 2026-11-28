package mx.velomini.music

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.SystemClock
import java.util.UUID

/** Lo que suena en el teléfono principal. */
data class RemoteTrack(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationS: Double? = null,
    val player: String? = null,
    val playing: Boolean = false,
    val elapsedS: Double? = null,
    val rate: Double = 0.0,
    /** elapsedRealtime cuando llegó [elapsedS], para calcular el avance sin pedirlo cada segundo. */
    val at: Long = 0L,
) {
    fun positionNow(): Double? = elapsedS?.let { it + rate * (SystemClock.elapsedRealtime() - at) / 1000.0 }
}

/**
 * Apple Media Service (AMS): el servicio Bluetooth oficial de iOS para que un accesorio vinculado
 * vea qué suena (título, artista, álbum, app, avance). No incluye la portada: Apple no la comparte.
 * Corre sobre la misma conexión Bluetooth LE del control remoto. En Android no existe: se ignora.
 */
@SuppressLint("MissingPermission")
internal class AmsClient(private val app: Context, private val device: BluetoothDevice) : BluetoothGattCallback() {
    private val AMS = UUID.fromString("89D3502B-0F36-433A-8EF4-C502AD55F8DC")
    private val ENTITY_UPDATE = UUID.fromString("2F7CABCE-808D-411F-9A0C-BB92BA96C102")
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Entidades y atributos de AMS
    private val PLAYER = 0
    private val TRACK = 2

    private var gatt: BluetoothGatt? = null
    private var entityUpdate: BluetoothGattCharacteristic? = null
    private var step = 0

    /** null = aún no se sabe; false = el teléfono no tiene AMS (Android). */
    @Volatile var available: Boolean? = null
        private set

    fun connect() {
        gatt = device.connectGatt(app, false, this, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        gatt?.close()
        gatt = null
    }

    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            // Títulos largos: MTU grande para que no se corten
            if (!g.requestMtu(185)) g.discoverServices()
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            close()
        }
    }

    override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
        g.discoverServices()
    }

    @Suppress("DEPRECATION")
    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
        val c = g.getService(AMS)?.getCharacteristic(ENTITY_UPDATE)
        if (c == null) { available = false; return }
        available = true
        entityUpdate = c
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: return
        d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        g.writeDescriptor(d)
    }

    /** Tras activar avisos, se registra qué datos queremos (de uno en uno, como pide GATT). */
    @Suppress("DEPRECATION")
    private fun register(g: BluetoothGatt) {
        val c = entityUpdate ?: return
        c.value = when (step) {
            0 -> byteArrayOf(TRACK.toByte(), 0, 1, 2, 3) // artista, álbum, título, duración
            1 -> byteArrayOf(PLAYER.toByte(), 0, 1)       // app que suena, estado/avance
            else -> return
        }
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        step++
        g.writeCharacteristic(c)
    }

    override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = register(g)

    override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = register(g)

    @Deprecated("Deprecated in Java")
    override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
        @Suppress("DEPRECATION")
        val v = c.value ?: return
        if (c.uuid != ENTITY_UPDATE || v.size < 3) return
        val entity = v[0].toInt()
        val attr = v[1].toInt()
        val text = String(v, 3, v.size - 3, Charsets.UTF_8)
        BtRemote.updateTrack { t ->
            when (entity) {
                TRACK -> when (attr) {
                    0 -> t.copy(artist = text.ifBlank { null })
                    1 -> t.copy(album = text.ifBlank { null })
                    2 -> t.copy(title = text.ifBlank { null })
                    3 -> t.copy(durationS = text.toDoubleOrNull())
                    else -> t
                }
                PLAYER -> when (attr) {
                    0 -> t.copy(player = text.ifBlank { null })
                    // "estado,velocidad,transcurrido": estado 1 = reproduciendo
                    1 -> text.split(",").let { p ->
                        t.copy(
                            playing = p.getOrNull(0)?.trim() == "1",
                            rate = p.getOrNull(1)?.toDoubleOrNull() ?: 0.0,
                            elapsedS = p.getOrNull(2)?.toDoubleOrNull(),
                            at = SystemClock.elapsedRealtime(),
                        )
                    }
                    else -> t
                }
                else -> t
            }
        }
    }
}
