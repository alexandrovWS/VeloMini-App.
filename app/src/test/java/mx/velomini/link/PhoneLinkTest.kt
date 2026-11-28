package mx.velomini.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * El mismo paquete de ejemplo está en la prueba de la app de iPhone (ios/MacPrueba/main.swift):
 * si alguno cambia el formato, las dos pruebas fallan.
 */
class PhoneLinkTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun decodesSharedVector() {
        // San Felipe, Gto.: ±4.5 m, 2050.3 m, 7.25 m/s, rumbo 123.45°, ±6 m vertical, 250 ms de antigüedad
        val f = PhoneLink.decode(hex("074b60cd0cd8b7abc32d009f63d502393006fa00"))!!
        assertEquals(21.4786123, f.lat, 1e-7)
        assertEquals(-101.2156456, f.lon, 1e-7)
        assertEquals(4.5f, f.accuracyM, 0.01f)
        assertEquals(2050.3, f.altitudeM!!, 0.01)
        assertEquals(7.25f, f.speedMps!!, 0.001f)
        assertEquals(123.45f, f.bearingDeg!!, 0.001f)
        assertEquals(6f, f.verticalAccuracyM, 0f)
        assertEquals(250, f.ageMs)
    }

    @Test
    fun optionalFieldsAndBadPackets() {
        val noExtras = hex("004b60cd0cd8b7abc32d009f63d502393006fa00")
        val f = PhoneLink.decode(noExtras)!!
        assertNull(f.altitudeM); assertNull(f.speedMps); assertNull(f.bearingDeg)
        assertNull(PhoneLink.decode(ByteArray(19)))
        assertNull(PhoneLink.decode(ByteArray(20))) // 0,0 = sin posición
    }
}
