package app.hueco

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.request.ImageRequest
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import kotlin.math.abs

data class Shot(val url: String, val title: String, val about: String)
data class Album(val shots: List<Shot>, val start: Int)

@Composable
fun HideSystemBars() {
    val activity = LocalActivity.current
    val view = LocalView.current

    DisposableEffect(Unit) {
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Swipe sideways to browse, down to close, up to save. Tap hides the controls. */
@Composable
fun Viewer(album: Album, close: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val pager = rememberPagerState(album.start.coerceIn(album.shots.indices)) { album.shots.size }
    val current = album.shots[pager.settledPage]
    var controls by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableIntStateOf(0) }
    val limit = with(LocalDensity.current) { 110.dp.toPx() }
    BackHandler(onBack = close)
    HideSystemBars()

    fun save() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val url = current.url
        scope.launch { snack.showSnackbar(if (app.savePicture(url)) "Saved to the Hueco album" else "Couldn't save the picture") }
    }

    val dragState = rememberDraggableState { d ->
        drag += d
        val now = if (drag > limit) 1 else if (drag < -limit) -1 else 0
        if (now != 0 && now != armed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        armed = now
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (1f - abs(drag) / (limit * 5)).coerceIn(.3f, 1f)))) {
        HorizontalPager(
            pager,
            pageSpacing = 16.dp,
            modifier = Modifier.fillMaxSize()
                .draggable(dragState, Orientation.Vertical, enabled = !zoomed, onDragStopped = {
                    val end = drag
                    armed = 0

                    if (end > limit) close()
                    else {
                        if (end < -limit) save()
                        scope.launch { animate(end, 0f) { v, _ -> drag = v } }
                    }
                })
                .graphicsLayer { translationY = drag },
        ) { page ->
            val state = rememberZoomableImageState()
            val magnified = (state.zoomableState.zoomFraction ?: 0f) > .05f
            if (page == pager.settledPage) LaunchedEffect(magnified) { zoomed = magnified }
            var failed by remember { mutableStateOf(false) }
            val request = remember { ImageRequest.Builder(context).data(album.shots[page].url).listener(onError = { _, _ -> failed = true }).build() }

            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (failed) Text("Couldn't load this picture", color = Color.White)
                else if (!state.isImageDisplayed) CircularProgressIndicator(color = Color.White)

                ZoomableAsyncImage(request, album.shots[page].title, state = state, modifier = Modifier.fillMaxSize(), onClick = { controls = !controls }, onLongClick = { save() })
            }
        }

        if (armed != 0) Text(
            if (armed == 1) "Release to close" else "Release to save",
            Modifier.align(if (armed == 1) Alignment.TopCenter else Alignment.BottomCenter).padding(56.dp),
            color = if (armed == 1) Color.White else T.green,
            fontWeight = FontWeight.SemiBold,
        )

        AnimatedVisibility(controls && drag == 0f, Modifier.align(Alignment.TopCenter), fadeIn(), fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))).windowInsetsPadding(WindowInsets.displayCutout).padding(4.dp, 8.dp, 4.dp, 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(close) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }

                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    if (current.title.isNotBlank()) Text(current.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(current.about, color = Color(0xFFBBBBBB), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                if (album.shots.size > 1) Text("${pager.settledPage + 1} / ${album.shots.size}", Modifier.padding(horizontal = 8.dp), color = Color.White, fontSize = 14.sp)
                IconButton({ context.openWeb(current.url) }) { Icon(Icons.Rounded.OpenInBrowser, "Open in browser", tint = Color.White) }
                IconButton(::save) { Icon(Icons.Rounded.Download, "Save", tint = Color.White) }
            }
        }

        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp))
    }
}
