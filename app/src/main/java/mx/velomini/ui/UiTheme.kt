package mx.velomini.ui

import android.graphics.Color
import mx.velomini.data.AppPrefs

/** Colores de la interfaz según Ajustes > Apariencia (oscuro o claro para pleno sol). */
object UiTheme {
    val light get() = AppPrefs.lightTheme
    val bg get() = if (light) Color.WHITE else Color.BLACK
    val fieldBg get() = if (light) Color.parseColor("#EDEDED") else Color.parseColor("#141414")
    val text get() = if (light) Color.BLACK else Color.WHITE
    val dim get() = if (light) Color.parseColor("#555555") else Color.parseColor("#9E9E9E")
    val button get() = if (light) Color.parseColor("#D6D6D6") else Color.parseColor("#333333")
    val accent get() = try { Color.parseColor(AppPrefs.accentColor) } catch (e: IllegalArgumentException) { Color.parseColor("#FF6D00") }
}
