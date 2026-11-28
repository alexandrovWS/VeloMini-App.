package mx.velomini.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mx.velomini.R
import mx.velomini.data.AppPrefs
import mx.velomini.data.MetricFormat

import mx.velomini.music.BtRemote
import mx.velomini.music.MusicController

class MusicPageFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.page_music, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        view.setBackgroundColor(UiTheme.bg)
        view.findViewById<TextView>(R.id.tvTitle).setTextColor(UiTheme.text)
        view.findViewById<TextView>(R.id.tvApp).setTextColor(UiTheme.accent)
        val onButton = android.content.res.ColorStateList.valueOf(UiTheme.text)
        for (id in intArrayOf(R.id.btnPrev, R.id.btnNext, R.id.btnVolDown, R.id.btnVolUp)) {
            view.findViewById<MaterialButton>(id).apply {
                backgroundTintList = android.content.res.ColorStateList.valueOf(UiTheme.button)
                iconTint = onButton
                setTextColor(onButton)
            }
        }
        view.findViewById<MaterialButton>(R.id.btnPlay).backgroundTintList = android.content.res.ColorStateList.valueOf(UiTheme.accent)
        view.findViewById<MaterialButton>(R.id.btnPermission).setTextColor(UiTheme.accent)


        val title = view.findViewById<TextView>(R.id.tvTitle)
        val artist = view.findViewById<TextView>(R.id.tvArtist)
        val app = view.findViewById<TextView>(R.id.tvApp)
        val play = view.findViewById<MaterialButton>(R.id.btnPlay)
        val permission = view.findViewById<MaterialButton>(R.id.btnPermission)
        val progress = view.findViewById<android.widget.ProgressBar>(R.id.progress).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(UiTheme.accent)
        }
        val time = view.findViewById<TextView>(R.id.tvTime)
        val remoteText = view.findViewById<TextView>(R.id.tvRemote)
        // Mantener presionado el título: dejar de controlar la música del teléfono
        view.findViewById<TextView>(R.id.tvTitle).setOnLongClickListener {
            if (!BtRemote.connected) return@setOnLongClickListener false
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setMessage("¿Dejar de controlar la música de tu teléfono?")
                .setPositiveButton("Dejar de controlar") { _, _ -> AppPrefs.musicRemote = false; BtRemote.stopMusic() }
                .setNegativeButton("Cancelar", null)
                .show()
            true
        }
        val remoteBtn = view.findViewById<MaterialButton>(R.id.btnRemote)
        remoteBtn.setTextColor(UiTheme.accent)
        remoteText.setTextColor(UiTheme.dim)


        play.setOnClickListener { MusicController.playPause(ctx) }
        view.findViewById<View>(R.id.btnNext).setOnClickListener { MusicController.next(ctx) }
        view.findViewById<View>(R.id.btnPrev).setOnClickListener { MusicController.previous(ctx) }
        view.findViewById<View>(R.id.btnVolUp).setOnClickListener { MusicController.volume(ctx, true) }
        view.findViewById<View>(R.id.btnVolDown).setOnClickListener { MusicController.volume(ctx, false) }
        permission.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    permission.visibility =
                        if (!MusicController.listenerAvailable(ctx) || MusicController.listenerEnabled(ctx)) View.GONE else View.VISIBLE

                    renderRemote(remoteText, remoteBtn)
                    val np = if (BtRemote.connected) null else MusicController.nowPlaying(ctx)
                    if (np != null) {
                        title.text = np.title ?: "Sin título"
                        artist.text = np.artist ?: ""
                        app.text = np.app
                        play.setIconResource(if (np.playing) R.drawable.ic_pause else R.drawable.ic_play)
                    } else if (BtRemote.connected) {
                        val t = BtRemote.track.value
                        title.text = t?.title ?: "Control remoto"
                        artist.text = listOfNotNull(t?.artist, t?.album).joinToString(" — ").ifEmpty { BtRemote.hostName ?: "Teléfono" }
                        app.text = (t?.player?.let { "$it · " } ?: "") + "Bluetooth · sin internet"
                        play.setIconResource(if (t?.playing == true) R.drawable.ic_pause else R.drawable.ic_play)
                        val pos = t?.positionNow()
                        val dur = t?.durationS
                        if (pos != null && dur != null && dur > 0) {
                            progress.visibility = View.VISIBLE
                            time.visibility = View.VISIBLE
                            progress.progress = (pos / dur * 1000).toInt().coerceIn(0, 1000)
                            time.text = "${MetricFormat.time(pos.coerceAtMost(dur))} / ${MetricFormat.time(dur)}"
                        } else {
                            progress.visibility = View.GONE
                            time.visibility = View.GONE
                        }
                    } else {
                        progress.visibility = View.GONE
                        time.visibility = View.GONE
                        title.text = "Reproductor externo"
                        artist.text = "Spotify, YouTube Music, radio…"
                        app.text = ""
                    }
                    delay(1000)
                }
            }
        }
    }

    /** Estado del control remoto Bluetooth y el botón para emparejar/desconectar. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun renderRemote(text: TextView, btn: MaterialButton) {
        val ctx = requireContext()
        text.visibility = View.VISIBLE
        val myName = runCatching { android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.name }.getOrNull() ?: "este equipo"
        // El Bluetooth puede estar encendido solo para el GPS del iPhone: sin control de música = apagado
        val st = BtRemote.state.value
        when (if (!AppPrefs.musicRemote && st != BtRemote.State.UNSUPPORTED) BtRemote.State.OFF else st) {
            BtRemote.State.UNSUPPORTED -> {
                text.text = "Este equipo no permite ser control Bluetooth: los botones manejan la música de aquí."
                btn.visibility = View.GONE
            }
            BtRemote.State.OFF -> {
                text.text = "¿La música suena en tu teléfono? Usa este equipo como control remoto."
                btn.visibility = View.VISIBLE
                btn.text = "🎧 Controlar la música de mi teléfono"
                btn.setOnClickListener {
                    AppPrefs.musicRemote = true
                    val bt = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
                    if (bt != null && !bt.isEnabled) startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    else {
                        BtRemote.start()
                        if (!BtRemote.usesBle) makeVisible() // el modo LE se anuncia solo
                    }

                }
            }
            BtRemote.State.STARTING -> {
                text.text = "Iniciando control Bluetooth…"
                btn.visibility = View.GONE
            }
            BtRemote.State.WAITING_PAIR -> {
                text.text = "En tu teléfono: Ajustes › Bluetooth › vincular \"$myName\". Solo la primera vez."
                btn.visibility = View.VISIBLE
                btn.text = if (BtRemote.usesBle) "Volver a anunciar" else "Hacer visible 2 min"
                btn.setOnClickListener { if (BtRemote.usesBle) BtRemote.advertiseAgain() else makeVisible() }
                btn.setOnLongClickListener { AppPrefs.musicRemote = false; BtRemote.stopMusic(); true }
            }
            BtRemote.State.CONNECTED -> {
                // Conectado: pantalla limpia. Para apagarlo: mantener presionado el título o Personalizar
                text.visibility = View.GONE
                btn.visibility = View.GONE
                return
            }

        }
    }

    private fun makeVisible() {
        startActivity(
            Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        )
    }
}
