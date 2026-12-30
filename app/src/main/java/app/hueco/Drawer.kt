package app.hueco

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Tab(val label: String, val icon: ImageVector) {
    ROOMS("Rooms", Icons.Rounded.MeetingRoom),
    USERS("Users", Icons.Rounded.People),
    WHISPERS("Whispers", Icons.Rounded.Mail),
    RADIO("Radio", Icons.Rounded.Radio),
}

@Composable
fun DrawerContent(room: Room?, server: String, tab: Tab, unread: Int, setTab: (Tab) -> Unit, onWhisper: (String) -> Unit, close: () -> Unit) {
    var settings by remember { mutableStateOf(false) }

    ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surface) {
        PrimaryTabRow(tab.ordinal, containerColor = Color.Transparent) {
            for (t in Tab.entries) Tab(
                tab == t, { setTab(t) },
                icon = { BadgedBox({ if (t == Tab.WHISPERS && unread > 0) Badge { Text("$unread") } }) { Icon(t.icon, null) } },
                text = { Text(t.label, fontSize = 12.sp, maxLines = 1) },
                unselectedContentColor = T.dim,
            )
        }

        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.ROOMS -> Rooms(room, close)
                Tab.USERS -> Users(room, server, onWhisper)
                Tab.WHISPERS -> Whispers(onWhisper)
                Tab.RADIO -> Stations()
            }
        }

        HorizontalDivider()

        Row(Modifier.fillMaxWidth().clickable { settings = true }.padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Settings, null, tint = T.dim)
            Text("Settings", Modifier.padding(start = 14.dp))
        }
    }

    if (settings) SettingsSheet { settings = false }
}

@Composable
private fun Rooms(room: Room?, close: () -> Unit) {
    val app = LocalApp.current
    val listed by app.connection.rooms.collectAsState()

    // Private rooms are missing from the server's list, but the one we are in should always show.
    val rooms = if (room == null || listed.any { it.id == room.id }) listed else listOf(Listed(room.id, room.name, room.topic)) + listed

    LazyColumn(contentPadding = PaddingValues(8.dp)) {
        items(rooms, key = { it.id }) { r ->
            val here = r.id == room?.id

            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (here) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                    .clickable { if (!here) app.enter(r.id); close() }.padding(14.dp, 10.dp),
            ) {
                Text(r.name.ifEmpty { r.id }, color = if (here) T.orange else T.fg, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (r.topic.isNotBlank()) Text(r.topic, color = T.dim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Users(room: Room?, server: String, onWhisper: (String) -> Unit) {
    val users = remember(room?.users) { room?.users.orEmpty().sortedBy { it.username.lowercase() } }

    LazyColumn(contentPadding = PaddingValues(8.dp)) {
        items(users, key = { it.user_id }) { user ->
            val me = user.user_id == room?.me?.user_id

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(!me, onClickLabel = "Whisper") { onWhisper(user.username) }.padding(12.dp, 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(user, server, 40.dp)

                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(if (me) "${user.username} (you)" else user.username, color = T.user(user.user_id), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (user.bio.isNotBlank()) Text(user.bio, color = T.dim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }

                if (user.role == "admin" || user.role == "op") Text(user.role, color = T.orange, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Whispers(onWhisper: (String) -> Unit) {
    val whispers by LocalApp.current.connection.whispers.collectAsState()
    val latest = remember(whispers) { whispers.groupBy { it.with }.map { it.value.last() }.sortedByDescending { it.date } }
    if (latest.isEmpty()) return Empty("No whispers", "Tap someone in Users to write to them privately. Whispers disappear when you change rooms or close the app.")

    LazyColumn(contentPadding = PaddingValues(8.dp)) {
        items(latest, key = { it.with }) { w ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onWhisper(w.with) }.padding(14.dp, 10.dp)) {
                Row {
                    Text(w.with, Modifier.weight(1f), color = T.purple, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(clock(w.date), color = T.dim, fontSize = 12.sp)
                }

                Text(if (w.mine) "You: ${w.text}" else w.text, color = T.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Stations() {
    val radio = LocalApp.current.radio
    val tuned by radio.state.collectAsState()

    LazyColumn(contentPadding = PaddingValues(8.dp)) {
        items(STATIONS, key = { it.name }) { station ->
            val now = tuned?.takeIf { it.station == station.name }
            val on = now != null && !now.failed

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { if (on) radio.stop() else radio.play(station) }.padding(14.dp, 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(station.name, color = if (on) T.orange else T.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (now?.failed == true) Text("This station isn't answering. Tap to try again", color = T.red, fontSize = 13.sp)
                }

                if (now?.loading == true) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                else Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, if (on) "Stop" else "Play", tint = if (on) T.orange else T.dim)
            }
        }
    }
}

@Composable
private fun SettingsSheet(close: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val prefs by app.prefs.flow.collectAsState()

    Sheet(close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), Arrangement.spacedBy(6.dp)) {
            Text("Play videos automatically", fontWeight = FontWeight.SemiBold)

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                for (a in Autoplay.entries) SegmentedButton(prefs.autoplay == a, { app.prefs.update { it.copy(autoplay = a) } }, SegmentedButtonDefaults.itemShape(a.ordinal, Autoplay.entries.size), icon = {}) { Text(a.label) }
            }

            Text("Text size, ${(prefs.textScale * 100).toInt()}%", fontWeight = FontWeight.SemiBold)
            Slider(prefs.textScale, { v -> app.prefs.update { it.copy(textScale = v) } }, valueRange = .8f..1.5f, steps = 6)
            Toggle("Pure black background", prefs.black) { on -> app.prefs.update { it.copy(black = on) } }
            Toggle("Show people joining and leaving", prefs.showComings) { on -> app.prefs.update { it.copy(showComings = on) } }
            Text("Signed in as ${prefs.username} on ${prefs.server.substringAfter("://")}", Modifier.padding(top = 12.dp), color = T.dim, fontSize = 13.sp)
            Action(Icons.Rounded.Language, "Open the website", T.blue) { context.openWeb(prefs.server) }
            Action(Icons.AutoMirrored.Rounded.Logout, "Sign out", T.red) { close(); app.signOut() }
        }
    }
}

@Composable
private fun Toggle(text: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { set(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f))
    Switch(on, set)
}

/** The conversation with one person. */
@Composable
fun WhisperSheet(with: String, tell: (String) -> Unit, close: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val all by app.connection.whispers.collectAsState()
    val whispers = remember(all, with) { all.filter { it.with == with }.asReversed() }
    var text by remember { mutableStateOf("") }

    Sheet(close) {
        Column(Modifier.padding(horizontal = 16.dp).imePadding()) {
            Text("Whisper to $with", Modifier.padding(bottom = 8.dp), color = T.purple, style = MaterialTheme.typography.titleMedium)

            LazyColumn(Modifier.heightIn(max = 320.dp).fillMaxWidth(), reverseLayout = true, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(whispers.size) { i ->
                    val w = whispers[i]

                    Box(Modifier.fillMaxWidth(), if (w.mine) Alignment.CenterEnd else Alignment.CenterStart) {
                        Text(
                            remember(w) { styled(w.text, context::openWeb) },
                            Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(12.dp)).background(if (w.mine) T.purple.copy(alpha = .25f) else MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp, 8.dp),
                        )
                    }
                }
            }

            OutlinedTextField(
                text, { if (it.length <= MAX_MESSAGE) text = it }, Modifier.fillMaxWidth().padding(vertical = 12.dp),
                placeholder = { Text("Only $with will see this") },
                maxLines = 4,
                trailingIcon = {
                    TextButton({
                        if (app.connection.send("whisper", "type" to "user", "usernames" to listOf(with), "message" to text.trim())) text = ""
                        else tell("Not connected")
                    }, enabled = text.isNotBlank()) { Text("Send") }
                },
            )
        }
    }
}
