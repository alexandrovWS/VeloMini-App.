package mx.velomini.sensors

import android.content.Context
import android.content.pm.PackageManager

/**
 * Qué necesita el teléfono para ANT+. Casi ningún teléfono MediaTek trae radio ANT,
 * así que se usa una memoria ANT+ USB (Garmin, Anself, CooSpo…) con adaptador OTG.
 * Los datos los lee [AntPlusHub] con la librería oficial antpluginlib.
 */
object AntPlusSupport {
    private val SERVICES = listOf(
        "com.dsi.ant.service.socket" to "ANT Radio Service",
        "com.dsi.ant.plugins.antplus" to "ANT+ Plugins Service",
        "com.dsi.ant.usbservice" to "ANT USB Service",
    )

    private fun installed(ctx: Context, pkg: String) = try {
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** (paquete, nombre) del primer servicio que falta instalar, o null si están todos. */
    fun firstMissing(ctx: Context): Pair<String, String>? = SERVICES.firstOrNull { !installed(ctx, it.first) }

    fun describe(ctx: Context): String = buildString {
        for ((pkg, name) in SERVICES) appendLine("${if (installed(ctx, pkg)) "✔" else "✘"} $name")
        append(
            if (firstMissing(ctx) == null) "Listo: conecta la memoria ANT+ y pulsa \"Buscar sensores\"."
            else "Instala los servicios que faltan (gratis, de Garmin) para usar sensores ANT+."
        )
    }
}
