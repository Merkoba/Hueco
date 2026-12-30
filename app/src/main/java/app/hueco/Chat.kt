package app.hueco

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Messages this close together from the same person share one header, like on the website. */
private const val SAME_GROUP = 300_000L

/** What the input box is doing besides writing a new message. */
sealed interface Draft {
    val post: Post
    data class Reply(override val post: Post) : Draft
    data class Edit(override val post: Post) : Draft
}

/** What a typed line asks for. */
sealed interface Command {
    data class Say(val text: String) : Command
    data class Change(val kind: Kind, val what: String) : Command
    data class Unknown(val name: String) : Command
}

/** Hue runs commands on the client, so an unknown one must not end up in the chat for everyone to read. */
fun command(text: String): Command {
    if (!text.startsWith("/") || text.startsWith("//") || '\n' in text) return Command.Say(text)
    val name = text.substringBefore(' ')
    val rest = text.substringAfter(' ', "").trim()

    return when {
        name == "/me" && rest.isNotEmpty() -> Command.Say(text)
        name == "/image" && rest.isNotEmpty() -> Command.Change(Kind.IMAGE, rest)
        name == "/tv" && rest.isNotEmpty() -> Command.Change(Kind.TV, rest)
        else -> Command.Unknown(name)
    }
}

@Composable
fun Chat(room: Room, server: String, modifier: Modifier, onReply: (Post) -> Unit, onEdit: (Post) -> Unit, onWhisper: (String) -> Unit, onTv: () -> Unit, view: (Album) -> Unit) {
    val app = LocalApp.current
    val prefs by app.prefs.flow.collectAsState()
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<Line?>(null) }

    // Newest first, because the list is laid out from the bottom and stays there as messages arrive.
    val lines = remember(room.lines, prefs.showComings) { room.lines.filter { prefs.showComings || it.post.type != COMING }.asReversed() }

    val away by remember { derivedStateOf { list.firstVisibleItemIndex > 2 } }
    val newest = lines.firstOrNull()

    LaunchedEffect(newest?.post?.id) {
        val mine = newest != null && newest.kind != Kind.NOTICE && newest.post.user_id == room.me.user_id
        if (mine || list.firstVisibleItemIndex <= 2) list.scrollToItem(0)
    }

    Box(modifier) {
        if (lines.isEmpty()) Empty("Nothing here yet", "Say something to get the room going.")

        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(vertical = 8.dp), reverseLayout = true) {
            items(lines.size, key = { lines[it].post.id.ifEmpty { "line_$it" } }, contentType = { lines[it].kind }) { i ->
                val line = lines[i]
                val before = lines.getOrNull(i + 1)
                val grouped = line.kind == Kind.CHAT && before?.kind == Kind.CHAT && before.post.user_id == line.post.user_id && line.post.date - before.post.date < SAME_GROUP

                when (line.kind) {
                    Kind.NOTICE -> Notice(line.post)
                    Kind.CHAT -> Message(room, server, line.post, grouped, { menu = line }, view)
                    else -> Change(line, server, room, { menu = line }, onTv, view)
                }
            }
        }

        if (away) SmallFloatingActionButton({ scope.launch { list.animateScrollToItem(0) } }, Modifier.align(Alignment.BottomEnd).padding(12.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = T.fg) {
            Icon(Icons.Rounded.KeyboardArrowDown, "Go to the latest message")
        }
    }

    menu?.let { MessageMenu(room, it, { menu = null }, onReply, onEdit, onWhisper) }
}

@Composable
private fun MessageMenu(room: Room, line: Line, close: () -> Unit, onReply: (Post) -> Unit, onEdit: (Post) -> Unit, onWhisper: (String) -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val post = line.post
    val mine = post.user_id == room.me.user_id
    val liked = post.likes.any { it.user_id == room.me.user_id }
    val text = if (line.kind == Kind.CHAT) shown(post.message) else post.source

    Sheet(close) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp)) {
            if (line.kind == Kind.CHAT && room.canPost) Action(Icons.AutoMirrored.Rounded.Reply, "Reply", T.blue) { close(); onReply(post) }
            if (room.canPost) Action(if (liked) Icons.Rounded.FavoriteBorder else Icons.Rounded.Favorite, if (liked) "Remove like" else "Like", T.red) { close(); app.like(post, !liked) }

            Action(Icons.Rounded.ContentCopy, if (line.kind == Kind.CHAT) "Copy text" else "Copy link", T.aqua) {
                close()
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", text))
            }

            if (!mine && room.user(post.user_id) != null) Action(Icons.Rounded.Mail, "Whisper to ${post.username}", T.purple) { close(); onWhisper(post.username) }
            if (mine && line.kind == Kind.CHAT) Action(Icons.Rounded.Edit, "Edit", T.yellow) { close(); onEdit(post) }
            if (mine || room.staff) Action(Icons.Rounded.Delete, "Delete", T.red) { close(); app.connection.send("delete_message", "id" to post.id) }
        }
    }
}

fun App.like(post: Post, on: Boolean) = connection.send("like_message", "id" to post.id, "type" to if (on) "like" else "unlike")

@Composable
private fun Notice(post: Post) = Text(
    post.message,
    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
    color = T.dim,
    fontSize = 13.sp,
    lineHeight = 17.sp,
    textAlign = TextAlign.Center,
)

@Composable
private fun Message(room: Room, server: String, post: Post, grouped: Boolean, onHold: () -> Unit, view: (Album) -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val mine = post.user_id == room.me.user_id
    val called = !mine && (mentions(post.message, room.me.username) || post.quote_user_id == room.me.user_id && post.quote.isNotEmpty())
    val action = post.message.startsWith("/me ") && '\n' !in post.message
    val picture = remember(post.message) { urls(post.message).firstOrNull { extension(it) in IMAGE_TYPES } }

    Row(
        Modifier.fillMaxWidth()
            .background(if (called) T.orange.copy(alpha = .10f) else Color.Transparent)
            .combinedClickable(interactionSource = null, indication = null, onLongClickLabel = "More", onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onHold() }) {}
            .padding(start = 12.dp, end = 12.dp, top = if (grouped) 2.dp else 10.dp, bottom = 2.dp),
    ) {
        if (grouped) Spacer(Modifier.width(36.dp)) else Avatar(room.user(post.user_id) ?: User(post.user_id, post.username), server)
        Spacer(Modifier.width(10.dp))

        Column(Modifier.weight(1f)) {
            if (!grouped) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(post.username, Modifier.weight(1f, fill = false), color = T.user(post.user_id), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(clock(post.date), Modifier.padding(start = 8.dp), color = T.dim, fontSize = 12.sp)
            }

            if (post.quote.isNotEmpty()) Row(Modifier.padding(vertical = 3.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainer).height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(T.user(post.quote_user_id)))
                Text("${post.quote_username}: ${post.quote}", Modifier.padding(8.dp, 5.dp), color = T.dim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }

            val text = remember(post.message) { styled(if (action) "${post.username} ${post.message.drop(4)}" else post.message, context::openWeb) }
            Text(text, style = MaterialTheme.typography.bodyLarge, fontStyle = if (action) FontStyle.Italic else null)
            if (post.edited) Text("edited", color = T.dim, fontSize = 11.sp, lineHeight = 14.sp)

            if (picture != null) AsyncImage(
                picture, "Picture from ${post.username}",
                Modifier.padding(top = 6.dp).heightIn(max = 200.dp).widthIn(max = 280.dp).clip(RoundedCornerShape(10.dp))
                    .clickable { view(Album(listOf(Shot(picture, "", "${post.username}  ·  ${clock(post.date)}")), 0)) },
                contentScale = ContentScale.Fit,
            ) else if (post.link_title.isNotBlank() || post.link_description.isNotBlank()) LinkCard(post)

            Likes(room, post)
        }
    }
}

@Composable
private fun LinkCard(post: Post) {
    val context = LocalContext.current

    Row(
        Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { (post.link_url.ifEmpty { urls(post.message).firstOrNull() })?.let(context::openWeb) }.padding(10.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        if (post.link_image.startsWith("http")) AsyncImage(post.link_image, null, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)

        Column {
            Text(post.link_title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (post.link_description.isNotBlank()) Text(post.link_description, color = T.dim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Likes(room: Room, post: Post) {
    if (post.likes.isEmpty()) return
    val app = LocalApp.current
    val liked = post.likes.any { it.user_id == room.me.user_id }

    Row(
        Modifier.padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable { app.like(post, !liked) }.padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Remove like" else "Like", Modifier.size(14.dp), tint = T.red)
        Text(post.likes.joinToString(limit = 3) { it.username }, Modifier.padding(start = 5.dp), color = T.dim, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** Someone changed the image or the TV. */
@Composable
private fun Change(line: Line, server: String, room: Room, onHold: () -> Unit, onTv: () -> Unit, view: (Album) -> Unit) {
    val post = line.post
    val image = line.kind == Kind.IMAGE

    Row(
        Modifier.fillMaxWidth().padding(12.dp, 6.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .combinedClickable(onLongClickLabel = "More", onLongClick = onHold) { if (image) view(room.album(server, post.id)) else onTv() }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
            Icon(if (image) Icons.Rounded.Image else Icons.Rounded.Tv, null, tint = T.dim)
            if (image) AsyncImage(post.address(server, room.id, Kind.IMAGE), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }

        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(if (image) "${post.username} changed the image" else "${post.username} changed the TV", color = T.user(post.user_id), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
            val about = listOf(post.title, post.comment).filter { it.isNotBlank() }.distinct().joinToString("  ·  ")
            if (about.isNotEmpty()) Text(about, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(clock(post.date), color = T.dim, fontSize = 12.sp, lineHeight = 16.sp)
            Likes(room, post)
        }
    }
}

/** Every image the room still remembers, opened at [id]. */
fun Room.album(server: String, id: String) = Album(
    images.map { Shot(it.address(server, this.id, Kind.IMAGE), it.comment.ifBlank { it.title }, "${it.username}  ·  ${clock(it.date)}") },
    images.indexOfFirst { it.id == id }.coerceAtLeast(0),
)

@Composable
fun InputBar(room: Room, draft: Draft?, setDraft: (Draft?) -> Unit, onAdd: () -> Unit, tell: (String) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var text by remember(room.id) { mutableStateOf(TextFieldValue()) }

    LaunchedEffect(draft) {
        if (draft is Draft.Edit) text = TextFieldValue(draft.post.message, TextRange(draft.post.message.length))
        if (draft != null) focus.requestFocus()
    }

    /** Hue says nothing when it refuses a message for coming too fast, so the only sign is that it never shows up. */
    fun check(sent: String) = scope.launch {
        val last = room.lines.lastOrNull()?.post?.id
        val arrived = withTimeoutOrNull(12_000) { app.connection.room.first { now -> now != null && now.lines.takeLastWhile { it.post.id != last }.any { it.post.user_id == now.me.user_id && it.post.message == sent } } }

        if (arrived == null) {
            if (text.text.isEmpty()) text = TextFieldValue(sent, TextRange(sent.length))
            tell("Hue didn't take your message. Wait a moment and try again")
        }
    }

    fun send() {
        val typed = text.text.trim()
        if (typed.isEmpty()) return
        val what = command(typed)

        val sent = when (what) {
            is Command.Unknown -> return tell("Hueco doesn't know ${what.name}. It has /me, /image and /tv")
            is Command.Change -> app.connection.send(if (what.kind == Kind.IMAGE) "change_image_source" else "change_tv_source", "src" to what.what.replace(Regex("\\s+"), " "))
            is Command.Say -> when (draft) {
                is Draft.Edit -> app.connection.send("sendchat", "message" to what.text, "edit_id" to draft.post.id)
                is Draft.Reply -> app.connection.send("sendchat", "message" to what.text, "quote" to quoteOf(draft.post), "quote_username" to draft.post.username, "quote_user_id" to draft.post.user_id, "quote_id" to draft.post.id)
                null -> app.connection.send("sendchat", "message" to what.text)
            }
        }

        if (sent) {
            text = TextFieldValue()
            if (what is Command.Say && draft !is Draft.Edit) check(what.text)
            setDraft(null)
        } else tell("Not connected. Your message is still here")
    }

    if (!room.canPost) {
        Text("Only admins and ops can post here right now", Modifier.fillMaxWidth().padding(16.dp), color = T.dim, textAlign = TextAlign.Center)
        return
    }

    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        if (draft != null) Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (draft is Draft.Edit) "Editing your message" else "Replying to ${draft.post.username}: ${quoteOf(draft.post)}",
                Modifier.weight(1f), color = T.orange, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )

            IconButton({ if (draft is Draft.Edit) text = TextFieldValue(); setDraft(null) }) { Icon(Icons.Rounded.Close, "Cancel", Modifier.size(18.dp)) }
        }

        Row(verticalAlignment = Alignment.Bottom) {
            BarButton(Icons.Rounded.Add, "Add an image or video", T.fg, onAdd)

            TextField(
                text, { if (it.text.length <= MAX_MESSAGE) text = it },
                Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text("Message") },
                maxLines = 5,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )

            BarButton(Icons.AutoMirrored.Rounded.Send, "Send", if (text.text.isBlank()) T.dim else T.orange, ::send)
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) = IconButton(onClick, Modifier.padding(4.dp).size(48.dp)) { Icon(icon, label, tint = tint) }
