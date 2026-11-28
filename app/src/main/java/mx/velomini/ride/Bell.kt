package mx.velomini.ride

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Timbre de bici sintetizado (ring-ring): sin archivos de audio, ~50 KB de memoria. */
object Bell {
    private const val RATE = 22050
    private var track: AudioTrack? = null

    fun ring() {
        val t = track ?: build().also { track = it }
        try {
            t.stop()
            t.reloadStaticData()
            t.play()
        } catch (e: IllegalStateException) {
            track = null
        }
    }

    private fun build(): AudioTrack {
        val pcm = synth()
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .apply { write(pcm, 0, pcm.size) }
    }

    /** Dos golpes de campana con parciales inarmónicos y caída exponencial. */
    private fun synth(): ShortArray {
        val n = (RATE * 1.1).toInt()
        val base = 2350.0
        val partials = arrayOf(doubleArrayOf(1.0, 1.0, 5.0), doubleArrayOf(2.76, 0.45, 9.0), doubleArrayOf(5.40, 0.2, 14.0))
        val strikes = doubleArrayOf(0.0, 0.17)
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            val time = i.toDouble() / RATE
            var v = 0.0
            for (s in strikes) {
                val dt = time - s
                if (dt < 0) continue
                for (p in partials) v += p[1] * exp(-p[2] * dt) * sin(2 * PI * base * p[0] * dt)
            }
            raw[i] = v
        }
        val peak = raw.maxOf { kotlin.math.abs(it) }
        return ShortArray(n) { (raw[it] / peak * 0.95 * Short.MAX_VALUE).toInt().toShort() }
    }
}
