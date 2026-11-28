package mx.velomini.music

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat

/** Necesario para que Android nos deje ver qué canción suena en Spotify, YouTube Music, etc. */
class MediaListenerService : NotificationListenerService()

/**
 * Controla la música de cualquier reproductor. Con permiso de notificaciones ve título/artista
 * y usa la sesión multimedia; sin él, manda teclas multimedia (funciona igual para pausar/saltar).
 */
object MusicController {
    data class NowPlaying(val title: String?, val artist: String?, val app: String, val playing: Boolean)

    /** false en la versión "ligera", que no declara el servicio de notificaciones. */
    fun listenerAvailable(ctx: Context) = try {
        ctx.packageManager.getServiceInfo(ComponentName(ctx, MediaListenerService::class.java), 0)
        true
    } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
        false
    }

    fun listenerEnabled(ctx: Context) =

        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    private fun session(ctx: Context): MediaController? {
        if (!listenerEnabled(ctx)) return null
        return try {
            ctx.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(ctx, MediaListenerService::class.java))
                .firstOrNull()
        } catch (e: SecurityException) {
            null
        }
    }

    fun nowPlaying(ctx: Context): NowPlaying? {
        val s = session(ctx) ?: return null
        val md = s.metadata
        val appName = try {
            ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(s.packageName, 0)).toString()
        } catch (e: Exception) {
            s.packageName
        }
        return NowPlaying(
            md?.getString(MediaMetadata.METADATA_KEY_TITLE),
            md?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            appName,
            s.playbackState?.state == PlaybackState.STATE_PLAYING,
        )
    }

    // Si está enlazado como control remoto, todo va al teléfono principal por Bluetooth
    fun playPause(ctx: Context) {
        if (BtRemote.connected) { BtRemote.playPause(); return }
        val s = session(ctx)
        if (s == null) key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        else if (s.playbackState?.state == PlaybackState.STATE_PLAYING) s.transportControls.pause()
        else s.transportControls.play()
    }

    fun next(ctx: Context) {
        if (BtRemote.connected) { BtRemote.next(); return }
        session(ctx)?.transportControls?.skipToNext() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun previous(ctx: Context) {
        if (BtRemote.connected) { BtRemote.previous(); return }
        session(ctx)?.transportControls?.skipToPrevious() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun volume(ctx: Context, up: Boolean) {
        if (BtRemote.connected) { if (up) BtRemote.volumeUp() else BtRemote.volumeDown(); return }

        ctx.getSystemService(AudioManager::class.java).adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI,
        )
    }

    private fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
