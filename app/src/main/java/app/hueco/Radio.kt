package app.hueco

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Plays the radio on its own, so it goes on after the app is closed. */
class RadioService : MediaSessionService() {
    private var session: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}

data class Tuned(val station: String, val playing: Boolean = false, val loading: Boolean = false, val failed: Boolean = false)

/** The app's side of the radio. All of it runs on the main thread. */
class Radio(private val app: App) {
    private val _state = MutableStateFlow<Tuned?>(null)
    val state = _state.asStateFlow()
    private var pending: ListenableFuture<MediaController>? = null

    private fun withPlayer(act: (MediaController) -> Unit) {
        val future = pending ?: MediaController.Builder(app, SessionToken(app, ComponentName(app, RadioService::class.java))).buildAsync().also { made ->
            pending = made
            made.addListener({ runCatching { made.get().addListener(listener) }.onFailure { pending = null } }, ContextCompat.getMainExecutor(app))
        }

        future.addListener({ runCatching { act(future.get()) } }, ContextCompat.getMainExecutor(app))
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val name = player.currentMediaItem?.mediaId

            _state.value = if (name == null) null else Tuned(
                name,
                playing = player.isPlaying,
                loading = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING,
                failed = player.playerError != null,
            )
        }
    }

    fun play(station: Station) {
        _state.value = Tuned(station.name, loading = true)

        withPlayer { player ->
            val about = MediaMetadata.Builder().setTitle(station.name).setArtist("Hueco radio").build()
            player.setMediaItem(MediaItem.Builder().setMediaId(station.name).setUri(station.url).setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(android.net.Uri.parse(station.url)).build()).setMediaMetadata(about).build())
            player.prepare()
            player.play()
        }
    }

    fun stop() {
        if (pending == null) return

        withPlayer { player ->
            player.stop()
            player.clearMediaItems()
        }

        _state.value = null
    }
}
