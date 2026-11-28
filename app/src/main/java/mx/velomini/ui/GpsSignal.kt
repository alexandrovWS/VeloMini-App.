package mx.velomini.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import mx.velomini.ride.RideMetrics

/**
 * Señal GPS en rayitas, como el Wi-Fi: 3 verdes = precisa, 2 amarillas = aceptable,
 * 1 roja = aproximada/débil, grises = sin señal. Los satélites quedan solo en el diagnóstico.
 */
object GpsSignal {
    private const val GREEN = 0xFF43A047.toInt()
    private const val YELLOW = 0xFFFFB300.toInt()
    private const val RED = 0xFFE53935.toInt()
    private const val GRAY = 0xFF6E6E6E.toInt()

    fun level(m: RideMetrics): Int {
        val acc = m.gpsAccuracyM ?: Float.MAX_VALUE
        return when {
            m.gpsFix && acc <= 10f -> 3
            m.gpsFix && acc <= 25f -> 2
            m.gpsFix || m.approxFix -> 1
            else -> 0
        }
    }

    fun color(level: Int) = when (level) { 3 -> GREEN; 2 -> YELLOW; 1 -> RED; else -> GRAY }

    /** Con el nombre de la fuente cuando la posición viene del iPhone. */
    fun label(m: RideMetrics) = label(level(m)).let { if (m.gpsFromPhone) "$it (iPhone)" else it }

    fun label(level: Int) = when (level) {
        3 -> "GPS preciso"
        2 -> "GPS aceptable"
        1 -> "GPS débil"
        else -> "Sin GPS"
    }

    /** Ícono de 3 rayitas de alturas crecientes; [sizePx] = alto. */
    fun bars(level: Int, sizePx: Int): Drawable = Bars(level, sizePx)

    private class Bars(private val level: Int, private val size: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        override fun getIntrinsicWidth() = (size * 1.1f).toInt()
        override fun getIntrinsicHeight() = size

        override fun draw(c: Canvas) {
            val b = bounds
            val w = b.width() / 3f
            val gap = w * 0.25f
            val radius = w * 0.2f
            for (i in 0 until 3) {
                val h = b.height() * (0.45f + 0.275f * i)
                r.set(b.left + i * w + gap / 2, b.bottom - h, b.left + (i + 1) * w - gap / 2, b.bottom.toFloat())
                paint.color = if (i < level) color(level) else GRAY
                paint.alpha = if (i < level) 255 else 110
                c.drawRoundRect(r, radius, radius, paint)
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
