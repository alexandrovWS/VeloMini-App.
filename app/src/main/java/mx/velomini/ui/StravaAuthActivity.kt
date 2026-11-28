package mx.velomini.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import mx.velomini.ride.Strava
import kotlin.concurrent.thread

/** Recibe velomini://localhost/strava?code=… cuando el usuario autoriza en la web de Strava. */
class StravaAuthActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val code = uri?.getQueryParameter("code")
        if (code == null) {
            Toast.makeText(this, "Strava: autorización cancelada", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        thread {
            val msg = try {
                "Enlazado con Strava como ${Strava.exchangeCode(code)}"
            } catch (e: Exception) {
                "Strava: no se pudo conectar (${e.message})"
            }
            runOnUiThread {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                finish() // vuelve a la pantalla desde donde se tocó "Enlazar"

            }
        }
    }
}
