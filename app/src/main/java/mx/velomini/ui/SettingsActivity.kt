package mx.velomini.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import android.content.Intent
import android.provider.Settings
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat

import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.ride.Strava


class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(android.R.id.content, Prefs()).commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    class Prefs : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)
            findPreference<Preference>("home_launcher")?.setOnPreferenceClickListener {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                true
            }
            // Con credenciales integradas, el ciclista no ve nada técnico: solo "Enlazar"
            if (Strava.builtIn) {
                findPreference<Preference>("strava_client_id")?.isVisible = false
                findPreference<Preference>("strava_client_secret")?.isVisible = false
            }
            findPreference<Preference>("strava_link")?.setOnPreferenceClickListener {
                when {
                    Strava.isConnected() -> androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setMessage("¿Desenlazar tu cuenta de Strava?")
                        .setPositiveButton("Desenlazar") { _, _ -> Strava.disconnect(); updateStrava() }
                        .setNegativeButton("Cancelar", null)
                        .show()
                    Strava.isConfigured() -> Strava.link(requireActivity())
                    else -> androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle("Strava no disponible en esta versión")
                        .setMessage("Esta copia de VeloMini no trae el enlace a Strava. Mientras tanto usa Actividades › una rodada › \"Subir por strava.com\".")
                        .setPositiveButton("OK", null)
                        .show()
                }
                true
            }
            findPreference<androidx.preference.SwitchPreferenceCompat>("music_remote")?.setOnPreferenceChangeListener { _, on ->
                AppPrefs.musicRemote = on == true
                if (on == true) mx.velomini.music.BtRemote.start() else mx.velomini.music.BtRemote.stopMusic()
                true
            }
            findPreference<androidx.preference.SwitchPreferenceCompat>("phone_gps")?.setOnPreferenceChangeListener { _, on ->
                AppPrefs.prefs.edit().putBoolean("phone_gps", on == true).apply()
                if (on == true) mx.velomini.music.BtRemote.start()
                else if (!AppPrefs.musicRemote) mx.velomini.music.BtRemote.stop()
                true
            }
            findPreference<Preference>("alert_sounds")?.setOnPreferenceClickListener {
                val sounds = listOf(
                    "💧 Hidratación" to mx.velomini.ride.Tones.Sound.DRINK,
                    "🍌 Comida" to mx.velomini.ride.Tones.Sound.EAT,
                    "⬇ Baja (arriba de la zona)" to mx.velomini.ride.Tones.Sound.ZONE_HIGH,
                    "⬆ Sube (abajo de la zona)" to mx.velomini.ride.Tones.Sound.ZONE_LOW,
                    "❤️ Zona máxima" to mx.velomini.ride.Tones.Sound.ZONE_MAX,
                    "🗺️ Fuera de ruta" to mx.velomini.ride.Tones.Sound.OFF_ROUTE,
                    "➡ Cambio de paso / de vuelta en ruta" to mx.velomini.ride.Tones.Sound.STEP,
                    "🏁 Entrenamiento completado" to mx.velomini.ride.Tones.Sound.DONE,
                )
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle("Toca para escuchar")
                    .setItems(sounds.map { it.first }.toTypedArray(), null)
                    .create().apply {
                        // La lista no se cierra al tocar: así se pueden escuchar todos seguidos
                        listView.setOnItemClickListener { _, _, i, _ -> mx.velomini.ride.Tones.play(sounds[i].second) }
                    }.show()
                true
            }
            findPreference<Preference>("offline_maps")?.setOnPreferenceClickListener {


                startActivity(Intent(requireContext(), OfflineMapsActivity::class.java))
                true
            }
            findPreference<Preference>("about")?.apply {
                summary = "VeloMini ${mx.velomini.BuildConfig.VERSION_NAME} · software libre (Apache 2.0) · toca para ver el código"
                setOnPreferenceClickListener {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/alexandrovWS/VeloMini-App./")))
                    }
                    true
                }
            }
            findPreference<Preference>("licenses")?.setOnPreferenceClickListener {

                val text = requireContext().assets.open("licencias.txt").bufferedReader().use { it.readText() }
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle("Licencias")
                    .setMessage(text)
                    .setPositiveButton("OK", null)
                    .show()
                true
            }
        }

        override fun onResume() {
            super.onResume()
            updateStrava()
        }

        private fun updateStrava() {
            findPreference<Preference>("strava_link")?.apply {
                if (Strava.isConnected()) {
                    title = "✔ Enlazado con Strava"
                    summary = "${AppPrefs.stravaAthlete ?: "Cuenta enlazada"} · toca para desenlazar"
                } else {
                    title = "Enlazar con Strava"
                    summary = "Inicia sesión en Strava y autoriza a VeloMini"
                }
            }
        }
    }
}
