package app.hueco

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val BAR = 46.dp

@Composable
fun RoomScreen() {
    val app = LocalApp.current
    val prefs by app.prefs.flow.collectAsState()
    val status by app.connection.status.collectAsState()
    val room by app.connection.room.collectAsState()
    val whispers by app.connection.whispers.collectAsState()
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val snack = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(Tab.ROOMS) }
    var album by remember { mutableStateOf<Album?>(null) }
    var whispering by rememberSaveable { mutableStateOf<String?>(null) }
    var seen by remember { mutableIntStateOf(0) }
    var full by remember { mutableStateOf(false) }
    val received = whispers.count { !it.mine }
    val unread = (received - seen).coerceAtLeast(0)
    fun tell(text: String) { scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(text) } }
    LaunchedEffect(Unit) { app.connection.messages.collect(::tell) }

    // Changing rooms empties the list, so the count has to follow it down.
    LaunchedEffect(received, whispering, drawer.isOpen, tab) { if (whispering != null || drawer.isOpen && tab == Tab.WHISPERS || received < seen) seen = received }

    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = !full,
        drawerContent = { DrawerContent(room, prefs.server, tab, unread, { tab = it }, { whispering = it }, { scope.launch { drawer.close() } }) },
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Column(if (full) Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()) {
                if (!full) TopBar(room, status, unread) { scope.launch { drawer.open() } }
                val here = room

                when {
                    here != null -> Stage(here, prefs, full, { full = it }, { whispering = it }, { album = it }, ::tell)
                    status is Status.Failed -> Unit
                    else -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                }

                if (here == null) (status as? Status.Failed)?.let { failure ->
                    Empty("Can't join", failure.reason, if (prefs.room == MAIN_ROOM) "Try again" else "Go to the main room") { app.enter(MAIN_ROOM) }
                }
            }

            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 64.dp))
        }
    }

    album?.let { Viewer(it) { album = null } }
    whispering?.let { WhisperSheet(it, ::tell) { whispering = null } }
}

@Composable
private fun TopBar(room: Room?, status: Status, unread: Int, openDrawer: () -> Unit) {
    val app = LocalApp.current

    Column {
        Row(Modifier.height(52.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(openDrawer) { BadgedBox({ if (unread > 0) Badge { Text("$unread") } }) { Icon(Icons.Rounded.Menu, "Rooms, users, whispers and radio") } }

            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(room?.name ?: "Hueco", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!room?.topic.isNullOrBlank()) Text(room.topic, color = T.dim, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            if (room != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.People, "People here", Modifier.size(16.dp), tint = T.dim)
                Text("${room.users.size}", Modifier.padding(start = 4.dp), color = T.dim, fontSize = 13.sp)
            }
        }

        when {
            status == Status.Lost -> Banner("Connection lost. Trying again", T.yellow)
            status is Status.Failed && room != null -> Banner("${status.reason}. Tap to reconnect", T.red) { app.enter(room.id) }
            room != null && status == Status.Connecting -> LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        }
    }
}

@Composable
private fun Banner(text: String, color: Color, onClick: (() -> Unit)? = null) = Text(
    text,
    Modifier.fillMaxWidth().background(color.copy(alpha = .16f)).clickable(onClick != null) { onClick?.invoke() }.padding(14.dp, 7.dp),
    color = color,
    fontSize = 13.sp,
)

/** The media and the chat. Both keep their place in the tree in every layout, so rotating or going full screen never restarts a video. */
@Composable
private fun Stage(room: Room, prefs: Prefs, full: Boolean, setFull: (Boolean) -> Unit, onWhisper: (String) -> Unit, view: (Album) -> Unit, tell: (String) -> Unit) {
    val app = LocalApp.current
    val density = LocalDensity.current
    var watching by rememberSaveable(room.id) { mutableStateOf(false) }

    // The TV loads the first time it is opened and then keeps playing behind the image.
    var tvOn by rememberSaveable(room.id) { mutableStateOf(false) }

    var draft by remember(room.id) { mutableStateOf<Draft?>(null) }
    var adding by remember { mutableStateOf(false) }
    var split by remember { mutableFloatStateOf(prefs.split) }
    var seenTv by rememberSaveable(room.id) { mutableStateOf(room.tv?.id) }
    BackHandler(full) { setFull(false) }
    if (full) HideSystemBars()

    // The room can lose its video while it is full screen, and then there would be no way out.
    LaunchedEffect(room.tv == null) { if (room.tv == null) setFull(false) }

    LaunchedEffect(watching, room.tv?.id) { if (watching) seenTv = room.tv?.id }

    fun watch() {
        watching = true
        tvOn = true
        app.prefs.update { it.copy(showMedia = true) }
    }

    if (tvOn && room.tv != null) {
        val screen = LocalView.current

        DisposableEffect(Unit) {
            screen.keepScreenOn = true
            onDispose { screen.keepScreenOn = false }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxWidth > 560.dp
        val typing = WindowInsets.ime.getBottom(density) > 0
        val showing = prefs.showMedia || full
        val mediaWidth = if (wide && !full && showing) maxWidth * .58f else maxWidth

        val mediaHeight = when {
            full -> maxHeight
            !showing -> 0.dp
            wide -> maxHeight - BAR
            typing -> maxHeight * split.coerceAtMost(.28f)
            else -> maxHeight * split
        }

        val height = with(density) { maxHeight.toPx() }

        Box(Modifier.size(mediaWidth, mediaHeight).clipToBounds().background(Color.Black)) {
            val tv = room.tv
            if (tvOn && tv != null && showing) TvPlayer(tv, prefs.server, room.id)

            if (!watching) {
                val image = room.image
                var failed by remember(image?.id) { mutableStateOf(false) }

                Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
                    if (image == null) Text("No image yet", color = T.dim)
                    else AsyncImage(image.address(prefs.server, room.id, Kind.IMAGE), image.comment.ifBlank { "Image from ${image.username}" }, Modifier.fillMaxSize().clickable(onClickLabel = "View") { view(room.album(prefs.server, image.id)) }, contentScale = ContentScale.Fit, onError = { failed = true })

                    if (failed) Text("Couldn't load this image", color = T.dim)
                }
            } else if (tv == null) Text("Nothing on TV", Modifier.align(Alignment.Center), color = T.dim)

            if (full) IconButton({ setFull(false) }, Modifier.align(Alignment.TopEnd).safeDrawingPadding()) { Icon(Icons.Rounded.FullscreenExit, "Leave full screen", tint = Color.White) }
        }

        if (!full) {
            val drag = rememberDraggableState { split = (split + it / height).coerceIn(.15f, .7f) }

            MediaBar(
                room, prefs.showMedia, watching,
                fresh = room.tv != null && room.tv?.id != seenTv,
                Modifier.offset(y = mediaHeight).width(mediaWidth).height(BAR)
                    .draggable(drag, Orientation.Vertical, enabled = prefs.showMedia && !wide, onDragStopped = { app.prefs.update { it.copy(split = split) } }),
                onImage = { watching = false; app.prefs.update { it.copy(showMedia = true) } },
                onTv = ::watch,
                onHide = {
                    tvOn = false
                    watching = false
                    app.prefs.update { it.copy(showMedia = !it.showMedia) }
                },
                onFull = { setFull(true) },
                tell = tell,
            )

            val beside = wide && prefs.showMedia

            Column(
                Modifier.offset(if (beside) mediaWidth else 0.dp, if (beside) 0.dp else mediaHeight + BAR)
                    .size(if (beside) maxWidth - mediaWidth else maxWidth, if (beside) maxHeight else maxHeight - mediaHeight - BAR),
            ) {
                Chat(room, prefs.server, Modifier.weight(1f), { draft = Draft.Reply(it) }, { draft = Draft.Edit(it) }, onWhisper, ::watch, view)
                UploadBar()
                InputBar(room, draft, { draft = it }, { adding = true }, tell)
            }
        }
    }

    if (adding) AddSheet({ adding = false }, tell)
}

@Composable
private fun MediaBar(room: Room, shown: Boolean, watching: Boolean, fresh: Boolean, modifier: Modifier, onImage: () -> Unit, onTv: () -> Unit, onHide: () -> Unit, onFull: () -> Unit, tell: (String) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val now = if (watching) room.tv else room.image
    val others = room.users.filter { it.user_id != room.me.user_id }
    var choosing by remember { mutableStateOf(false) }

    fun sync(username: String) {
        val tv = room.tv ?: return

        scope.launch {
            app.connection.send("sync_tv", "username" to username, "tv_source" to tv.address(app.prefs.value.server, room.id, Kind.TV))
            if (withTimeoutOrNull(5_000) { app.connection.progress.first() } == null) tell("$username didn't answer. They need this video playing on the website")
        }
    }

    Row(modifier.background(MaterialTheme.colorScheme.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onImage) { Icon(Icons.Rounded.Image, "Image", tint = if (shown && !watching) T.orange else T.dim) }
        IconButton(onTv) { BadgedBox({ if (fresh) Badge(containerColor = T.orange) }) { Icon(Icons.Rounded.Tv, "TV", tint = if (shown && watching) T.orange else T.dim) } }

        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            if (now != null) {
                Text(now.title.ifBlank { now.comment }.ifBlank { if (watching) "Video" else "Image" }, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now.username, color = T.dim, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (shown && watching && now != null) {
            if (now.canSync && others.isNotEmpty()) IconButton({ if (others.size == 1) sync(others[0].username) else choosing = true }) { Icon(Icons.Rounded.Sync, "Sync with someone", tint = T.dim) }
            IconButton(onFull) { Icon(Icons.Rounded.Fullscreen, "Full screen", tint = T.dim) }
        }

        IconButton(onHide) { Icon(if (shown) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (shown) "Hide media" else "Show media", tint = T.dim) }
    }

    if (choosing) Sheet({ choosing = false }) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp)) {
            Text("Jump to where they are in the video", Modifier.padding(16.dp, 4.dp), color = T.dim)

            // Whoever put the video on is the likeliest to be watching it.
            for (user in others.sortedByDescending { it.user_id == room.tv?.user_id }.take(12)) Action(Icons.Rounded.Person, user.username, T.user(user.user_id)) { choosing = false; sync(user.username) }
        }
    }
}

@Composable
private fun UploadBar() {
    val connection = LocalApp.current.connection
    val upload by connection.upload.collectAsState()
    val now = upload ?: return

    Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Uploading ${now.name}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator({ now.done }, Modifier.fillMaxWidth().padding(top = 4.dp), drawStopIndicator = {})
        }

        IconButton(connection::cancelUpload) { Icon(Icons.Rounded.Close, "Cancel upload", Modifier.size(18.dp)) }
    }
}

/** Changes the image or the TV, with a file or a link. */
@Composable
private fun AddSheet(close: () -> Unit, tell: (String) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<Picked?>(null) }
    var linking by remember { mutableStateOf<Kind?>(null) }
    var text by remember { mutableStateOf("") }

    fun take(uri: Uri?) {
        if (uri == null) return
        scope.launch { picked = app.prepareUpload(uri); if (picked == null) tell("Hue doesn't support that kind of file") }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), ::take)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), ::take)

    Sheet({ picked?.file?.delete(); close() }) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp).imePadding()) {
            val file = picked
            val kind = linking

            if (file == null && kind == null) {
                Action(Icons.Rounded.PhotoLibrary, "Upload a picture or video", T.green) { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                Action(Icons.Rounded.AudioFile, "Upload music", T.aqua) { files.launch("audio/*") }
                Action(Icons.Rounded.Image, "Change the image with a link", T.blue) { linking = Kind.IMAGE }
                Action(Icons.Rounded.Tv, "Change the TV with a link or a search", T.purple) { linking = Kind.TV }
                return@Column
            }

            if (file != null) AsyncImage(file.file, null, Modifier.fillMaxWidth().heightIn(max = 220.dp).padding(bottom = 10.dp))

            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                label = { Text(if (file != null) "Comment (optional)" else if (kind == Kind.TV) "YouTube, Twitch or video link, or words to search" else "Image link") },
                maxLines = 3,
            )

            Button({
                val typed = text.replace(Regex("\\s+"), " ").trim()

                val sent = if (file != null) app.connection.upload(file.name, file.file, file.tv, typed)
                else app.connection.send(if (kind == Kind.TV) "change_tv_source" else "change_image_source", "src" to typed)

                if (sent) close() else tell(if (app.connection.upload.value != null) "Another upload is still going" else "Not connected")
            }, Modifier.fillMaxWidth().padding(8.dp, 14.dp), enabled = file != null || text.isNotBlank()) { Text(if (file != null) "Upload" else "Change") }
        }
    }
}
