package mx.velomini.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import java.util.Locale

/**
 * Gráfica de línea con relleno, estilo Garmin Connect: valor contra distancia (km).
 * Se reduce a un punto por píxel para que sea ligera en teléfonos de 1 GB.
 */
class ChartView(
    ctx: Context,
    private val title: String,
    private val unit: String,
    private val xs: DoubleArray,
    private val ys: DoubleArray,
    private val color: Int,
    private val decimals: Int = 0,
    /** Unidad del eje X: "km" o "min" (rodillo sin velocidad). */
    private val xUnit: String = "km",
) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = 2 * dp; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val grid = Paint().apply { this.color = Color.argb(60, 128, 128, 128); strokeWidth = dp }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = UiTheme.dim; textSize = 11 * dp }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = UiTheme.text; textSize = 14 * dp; isFakeBoldText = true }

    private val minY = ys.minOrNull() ?: 0.0
    private val maxY = ys.maxOrNull() ?: 0.0
    private val avgY = if (ys.isEmpty()) 0.0 else ys.average()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (150 * dp).toInt())
    }

    private fun fmt(v: Double) = String.format(Locale.US, "%.${decimals}f", v)

    override fun onDraw(c: Canvas) {
        val top = 34 * dp
        val bottom = height - 16 * dp
        val left = 4 * dp
        val right = width - 4 * dp
        c.drawText(title, left, 16 * dp, head)
        c.drawText("máx ${fmt(maxY)} · prom ${fmt(avgY)} $unit", left, 30 * dp, text)
        if (xs.size < 2 || maxY <= minY) return

        // El eje Y parte de 0 salvo la altitud (min alto), para que se lea igual que en Garmin
        val lo = if (minY > 0 && minY > maxY * 0.5) minY else 0.0
        val hi = maxY + (maxY - lo) * 0.05
        val x0 = xs.first(); val x1 = xs.last()
        fun px(x: Double) = (left + (x - x0) / (x1 - x0) * (right - left)).toFloat()
        fun py(y: Double) = (bottom - (y - lo) / (hi - lo) * (bottom - top)).toFloat()

        for (i in 0..2) {
            val y = top + (bottom - top) * i / 2
            c.drawLine(left, y, right, y, grid)
        }

        // Un punto por columna de píxeles (promedio del tramo)
        val cols = (right - left).toInt().coerceAtLeast(2)
        val path = Path()
        var started = false
        var j = 0
        for (col in 0..cols) {
            val xEnd = x0 + (x1 - x0) * col / cols
            var sum = 0.0; var n = 0
            while (j < xs.size && xs[j] <= xEnd) { sum += ys[j]; n++; j++ }
            if (n == 0) continue
            val X = left + col.toFloat()
            val Y = py(sum / n)
            if (!started) { path.moveTo(X, Y); started = true } else path.lineTo(X, Y)
        }
        val area = Path(path).apply { lineTo(right, bottom); lineTo(left, bottom); close() }
        fill.shader = LinearGradient(0f, top, 0f, bottom, (color and 0x00FFFFFF) or 0x66000000, (color and 0x00FFFFFF) or 0x08000000, Shader.TileMode.CLAMP)
        c.drawPath(area, fill)
        c.drawPath(path, line)

        c.drawText(fmt(hi), right - text.measureText(fmt(hi)), top + 11 * dp, text)
        c.drawText("0 $xUnit", left, height - 3 * dp, text)
        val end = String.format(Locale.US, "%.1f $xUnit", x1)

        c.drawText(end, right - text.measureText(end), height - 3 * dp, text)
    }
}
