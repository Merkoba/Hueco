package app.hueco

import android.annotation.SuppressLint
import android.view.TextureView
import android.webkit.*
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.delay

/** Where the picture or video really is. Uploads only carry a file name. */
fun Post.address(server: String, room: String, kind: Kind) = when {
    type == "upload" -> "$server/static/room/$room/${kind.name.lowercase()}/$source"
    source.startsWith("/") -> server + source
    else -> source
}

val Post.canSync get() = type != "twitch"

/** Plays whatever is on TV. Whether it starts by itself is decided when the video arrives. */
@Composable
fun TvPlayer(post: Post, server: String, room: String) {
    val app = LocalApp.current
    val auto = remember(post.id) { app.autoplay() }

    key(post.id) {
        when (post.type) {
            "youtube" -> {
                val id = youtubeId(post.source)
                val list = youtubeList(post.source)

                if (id == null && list == null) Unplayable(post.source)
                else WebPlayer(server, youtubePage(id, list, auto))
            }
            "twitch" -> twitchChannel(post.source)?.let { WebPlayer(server, twitchPage(it, server, auto)) } ?: Unplayable(post.source)
            else -> VideoPlayer(post.address(server, room, Kind.TV), auto)
        }
    }
}

@Composable
private fun Unplayable(url: String) {
    val context = LocalContext.current
    Empty("Can't play this here", "", "Open in browser") { context.openWeb(url) }
}

private const val PAGE = "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width'><style>html,body,#p,iframe{margin:0;width:100%;height:100%;border:0;background:#000;overflow:hidden}</style></head><body>"

fun youtubePage(id: String?, list: String?, auto: Boolean): String {
    val what = if (id != null) "videoId: '$id'," else ""
    val vars = "autoplay:${if (auto) 1 else 0},playsinline:1,rel:0,iv_load_policy:3" + if (list != null) ",listType:'playlist',list:'$list'" else ""

    return PAGE + """<div id="p"></div><script>
        var player;
        function onYouTubeIframeAPIReady() { player = new YT.Player('p', {width: '100%', height: '100%', $what playerVars: {$vars}}); }
        function sync(t) { if (player && player.seekTo) { player.seekTo(t, true); player.playVideo(); } }
        function rest() { if (player && player.pauseVideo) player.pauseVideo(); }
        </script><script src="https://www.youtube.com/iframe_api"></script></body></html>"""
}

/** Twitch refuses to play unless it is told which site it is embedded in. */
fun twitchPage(channel: String, server: String, auto: Boolean): String {
    val parent = server.substringAfter("://").substringBefore('/').substringBefore(':')
    return PAGE + "<iframe src='https://player.twitch.tv/?channel=$channel&parent=$parent&autoplay=$auto' allow='autoplay; fullscreen'></iframe></body></html>"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebPlayer(server: String, page: String) {
    val app = LocalApp.current
    var web by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(web) { app.connection.progress.collect { web?.evaluateJavascript("window.sync && sync(${it.toInt()})", null) } }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { web?.onResume() }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        web?.evaluateJavascript("window.rest && rest()", null)
        web?.onPause()
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webChromeClient = WebChromeClient()

                webViewClient = object : WebViewClient() {
                    // Links such as "Watch on YouTube" would otherwise replace the player.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return false
                        if (request.hasGesture()) context.openWeb(request.url.toString())
                        return true
                    }
                }

                // The players check which site they are on, and Hue's own address is the one that works on the web.
                loadDataWithBaseURL(server, page, "text/html", "utf-8", null)

                web = this
            }
        },
        onRelease = {
            web = null
            it.destroy()
        },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(url: String, auto: Boolean) {
    val app = LocalApp.current
    val context = LocalContext.current
    var controls by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(auto) }
    var loading by remember { mutableStateOf(true) }
    var broken by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(16 / 9f) }
    var hasPicture by remember { mutableStateOf(true) }

    val player = remember {
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

        ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(app.http)))
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) { playing = ready }
            override fun onPlaybackStateChanged(state: Int) { loading = state == Player.STATE_BUFFERING; if (state == Player.STATE_ENDED) controls = true }
            override fun onPlayerError(e: PlaybackException) { broken = true }
            override fun onTracksChanged(tracks: Tracks) { hasPicture = tracks.isEmpty || tracks.containsType(C.TRACK_TYPE_VIDEO) }
            override fun onVideoSizeChanged(size: VideoSize) { if (size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height }
        }

        player.addListener(listener)
        player.playWhenReady = auto
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        onDispose { player.release() }
    }

    LaunchedEffect(player) {
        app.connection.progress.collect {
            player.seekTo((it * 1000).toLong())
            player.play()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    LaunchedEffect(controls, playing) { if (controls && playing) { delay(3_000); controls = false } }

    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(player) {
        var fast = false

        detectTapGestures(
            onTap = { controls = !controls },
            onDoubleTap = { player.seekTo((player.currentPosition + if (it.x < size.width / 2) -5_000 else 5_000).coerceAtLeast(0)) },
            onLongPress = { fast = true; player.setPlaybackSpeed(2f) },
            onPress = { try { awaitRelease() } finally { if (fast) { fast = false; player.setPlaybackSpeed(1f) } } },
        )
    }, Alignment.Center) {
        AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = false), onRelease = { player.clearVideoTextureView(it) })
        if (!hasPicture) Icon(Icons.Rounded.MusicNote, null, Modifier.size(56.dp), tint = T.dim)

        when {
            broken -> Button({ context.openWeb(url) }) { Text("Can't play this here. Open in browser") }
            loading -> CircularProgressIndicator(color = Color.White)
        }

        if (controls && !broken) Scrubber(player, playing, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun Scrubber(player: ExoPlayer, playing: Boolean, modifier: Modifier) {
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var length by remember { mutableLongStateOf(player.duration.coerceAtLeast(0)) }

    LaunchedEffect(Unit) {
        while (true) {
            position = player.currentPosition
            length = player.duration.coerceAtLeast(0)
            delay(250)
        }
    }

    fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    Row(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({
            if (playing && player.playbackState != Player.STATE_ENDED) player.pause()
            else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
        }) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", tint = Color.White) }

        Slider(
            if (length > 0) (position / length.toFloat()).coerceIn(0f, 1f) else 0f,
            { position = (it * length).toLong(); player.seekTo(position) },
            Modifier.weight(1f).height(32.dp),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = T.orange, inactiveTrackColor = Color(0x55FFFFFF)),
        )

        Text("${time(position)} / ${time(length)}", Modifier.padding(horizontal = 10.dp), color = Color.White, fontSize = 12.sp)
    }
}
