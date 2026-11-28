package mx.velomini.ride

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Sonidos de alerta sintetizados (sin archivos). Cada tipo tiene un patrón distinto para
 * reconocerlo sin mirar la pantalla, como en los Garmin.
 */
object Tones {
    enum class Sound(val notes: List<Note>) {
        /** Hidratación: dos "gotas" suaves que suben. */
        DRINK(listOf(Note(880, 90), Note(0, 60), Note(1320, 140))),
        /** Comer: campanita de tres notas (do-mi-sol). */
        EAT(listOf(Note(1047, 120), Note(1319, 120), Note(1568, 220))),
        /** Por encima de la zona: tres pitidos que bajan → "baja el ritmo". */
        ZONE_HIGH(listOf(Note(1760, 90), Note(0, 50), Note(1397, 90), Note(0, 50), Note(1047, 160))),
        /** Por debajo de la zona: dos pitidos que suben → "sube". */
        ZONE_LOW(listOf(Note(784, 120), Note(0, 60), Note(1175, 180))),
        /** Zona máxima: pitido agudo urgente repetido. */
        ZONE_MAX(listOf(Note(2093, 80), Note(0, 40), Note(2093, 80), Note(0, 40), Note(2093, 80), Note(0, 40), Note(2093, 160))),
        /** Fuera de ruta: tono grave insistente. */
        OFF_ROUTE(listOf(Note(440, 220), Note(0, 80), Note(440, 220), Note(0, 80), Note(330, 300))),
        /** De vuelta en ruta / cambio de paso del entrenamiento: acorde agradable. */
        STEP(listOf(Note(1319, 100), Note(1760, 220))),
        /** Entrenamiento terminado: fanfarria corta. */
        DONE(listOf(Note(1047, 110), Note(1319, 110), Note(1568, 110), Note(2093, 300))),
    }

    class Note(val hz: Int, val ms: Int)

    private const val RATE = 22050
    private val cache = HashMap<Sound, AudioTrack>()

    fun play(s: Sound) {
        val t = synchronized(cache) { cache.getOrPut(s) { build(s) } }
        try {
            t.stop()
            t.reloadStaticData()
            t.play()
        } catch (e: IllegalStateException) {
            synchronized(cache) { cache.remove(s) }
        }
    }

    private fun build(s: Sound): AudioTrack {
        val pcm = synth(s.notes)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .apply { write(pcm, 0, pcm.size) }
    }

    /** Notas con ataque y caída suaves (sin "clics") y un armónico para que se oiga en la calle. */
    private fun synth(notes: List<Note>): ShortArray {
        val total = notes.sumOf { it.ms } * RATE / 1000
        val out = ShortArray(total)
        var pos = 0
        for (n in notes) {
            val len = n.ms * RATE / 1000
            if (n.hz > 0) {
                for (i in 0 until len) {
                    val t = i.toDouble() / RATE
                    val attack = min(1.0, i / (RATE * 0.008))
                    val env = attack * exp(-3.0 * i / len)
                    val v = sin(2 * PI * n.hz * t) + 0.3 * sin(4 * PI * n.hz * t)
                    out[pos + i] = (v / 1.3 * env * 0.9 * Short.MAX_VALUE).toInt().toShort()
                }
            }
            pos += len
        }
        return out
    }
}
