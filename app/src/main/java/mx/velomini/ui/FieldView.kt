package mx.velomini.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import mx.velomini.data.AppPrefs
import mx.velomini.data.Metric


/** Un campo de datos: etiqueta arriba, valor grande auto-ajustable, franja de color de zona. */
class FieldView(ctx: Context) : FrameLayout(ctx) {
    private val dp = resources.displayMetrics.density
    private val label = TextView(ctx)
    private val unit = TextView(ctx)
    private val value = TextView(ctx)
    private val zone = View(ctx)

    init {
        setBackgroundColor(UiTheme.fieldBg)
        val dim = UiTheme.dim

        label.setTextColor(dim)
        label.textSize = 12f
        label.maxLines = 1
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            leftMargin = (8 * dp).toInt(); topMargin = (2 * dp).toInt()
        })

        unit.setTextColor(dim)
        unit.textSize = 12f
        addView(unit, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            rightMargin = (6 * dp).toInt(); topMargin = (2 * dp).toInt()
        })

        value.setTextColor(UiTheme.text)
        value.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        value.gravity = Gravity.CENTER
        value.maxLines = 1
        value.includeFontPadding = false
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(value, 14, 220, 2, TypedValue.COMPLEX_UNIT_SP)
        addView(value, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            topMargin = (16 * dp).toInt(); bottomMargin = (2 * dp).toInt()
            leftMargin = (6 * dp).toInt(); rightMargin = (6 * dp).toInt()
        })

        zone.visibility = GONE
        addView(zone, LayoutParams((6 * dp).toInt(), LayoutParams.MATCH_PARENT, Gravity.START))
    }

    fun setMetric(m: Metric) {
        label.text = m.label
        unit.text = m.unit
        // Texto (canción): letra moderada en 2 líneas, para que no domine la pantalla
        val isText = m == Metric.SONG
        value.maxLines = if (isText) 2 else 1
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(value, 12, if (isText) 24 else 220, 2, TypedValue.COMPLEX_UNIT_SP)
    }


    private val showZones = AppPrefs.zoneColors

    fun setValue(text: String, zoneColor: Int?) {
        if (value.text != text) value.text = text
        if (zoneColor == null || !showZones) zone.visibility = GONE
        else {
            zone.visibility = VISIBLE
            zone.setBackgroundColor(zoneColor)
        }
    }
}
