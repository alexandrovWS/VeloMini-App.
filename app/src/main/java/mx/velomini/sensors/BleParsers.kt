package mx.velomini.sensors

enum class SensorType(val label: String) {
    HR("Frecuencia cardiaca"),
    CSC("Velocidad / cadencia"),
    POWER("Potencia"),
    TRAINER("Rodillo inteligente"),
}

private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
private fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
private fun ByteArray.s16(i: Int) = u16(i).toShort().toInt()
private fun ByteArray.u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)

/**
 * Convierte contadores acumulados (vueltas + tiempo del último evento en 1/1024 s)
 * en revoluciones por segundo, manejando el desbordamiento de los contadores.
 */
class RevCalc(private val revMask: Long, private val ticksPerSecond: Double = 1024.0) {
    private var lastRevs = -1L
    private var lastTime = -1
    private var lastChange = 0L

    /** rev/s, 0.0 si lleva 3 s sin eventos, o null si todavía no se puede saber. */
    fun update(revs: Long, time: Int, now: Long): Double? {
        if (lastRevs < 0) {
            lastRevs = revs; lastTime = time; lastChange = now
            return null
        }
        val dRev = (revs - lastRevs) and revMask
        val dT = (time - lastTime) and 0xFFFF
        if (dRev == 0L || dT == 0) return if (now - lastChange > 3000) 0.0 else null
        lastRevs = revs; lastTime = time; lastChange = now
        return dRev / (dT / ticksPerSecond)
    }
}

object BleParsers {
    class TrainerResult(val speedMps: Double?, val cadence: Int?, val watts: Int?, val hr: Int?)

    /**
     * FTMS Indoor Bike Data (0x2AD2): rodillos inteligentes Wahoo, Elite, Tacx, Magene, Thinkrider…
     * Ojo: el bit 0 ("More Data") invertido indica que SÍ viene la velocidad instantánea.
     */
    fun indoorBikeData(v: ByteArray): TrainerResult {
        if (v.size < 2) return TrainerResult(null, null, null, null)
        val flags = v.u16(0)
        var o = 2
        fun has(bit: Int) = flags and (1 shl bit) != 0
        var speed: Double? = null
        var cad: Int? = null
        var watts: Int? = null
        var hr: Int? = null
        if (!has(0) && v.size >= o + 2) { speed = v.u16(o) / 100.0 / 3.6; o += 2 } // 0.01 km/h
        if (has(1)) o += 2 // velocidad media
        if (has(2) && v.size >= o + 2) { cad = v.u16(o) / 2; o += 2 } // 0.5 rpm
        if (has(3)) o += 2 // cadencia media
        if (has(4)) o += 3 // distancia total (uint24)
        if (has(5)) o += 2 // nivel de resistencia
        if (has(6) && v.size >= o + 2) { watts = v.s16(o); o += 2 }
        if (has(7)) o += 2 // potencia media
        if (has(8)) o += 5 // energía
        if (has(9) && v.size >= o + 1) hr = v.u8(o).takeIf { it > 0 }
        return TrainerResult(speed, cad, watts, hr)
    }


    /** Heart Rate Measurement (0x2A37). */
    fun heartRate(v: ByteArray): Int? {
        if (v.size < 2) return null
        return if (v.u8(0) and 0x01 != 0) { if (v.size >= 3) v.u16(1) else null } else v.u8(1)
    }

    class CscResult(val wheelRps: Double?, val crankRps: Double?)

    /** CSC Measurement (0x2A5B). */
    fun csc(v: ByteArray, wheel: RevCalc, crank: RevCalc, now: Long): CscResult {
        if (v.isEmpty()) return CscResult(null, null)
        val flags = v.u8(0)
        var o = 1
        var w: Double? = null
        var c: Double? = null
        if (flags and 0x01 != 0 && v.size >= o + 6) {
            w = wheel.update(v.u32(o), v.u16(o + 4), now)
            o += 6
        }
        if (flags and 0x02 != 0 && v.size >= o + 4) {
            c = crank.update(v.u16(o).toLong(), v.u16(o + 2), now)
        }
        return CscResult(w, c)
    }

    class PowerResult(val watts: Int?, val crankRps: Double?)

    /** Cycling Power Measurement (0x2A63). */
    fun power(v: ByteArray, crank: RevCalc, now: Long): PowerResult {
        if (v.size < 4) return PowerResult(null, null)
        val flags = v.u16(0)
        val watts = v.s16(2)
        var o = 4
        if (flags and 0x01 != 0) o += 1 // balance de pedales
        if (flags and 0x04 != 0) o += 2 // torque acumulado
        if (flags and 0x10 != 0) o += 6 // datos de rueda
        var c: Double? = null
        if (flags and 0x20 != 0 && v.size >= o + 4) {
            c = crank.update(v.u16(o).toLong(), v.u16(o + 2), now)
        }
        return PowerResult(watts, c)
    }
}
