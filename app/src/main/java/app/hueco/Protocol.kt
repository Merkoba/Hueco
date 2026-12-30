package app.hueco

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
@Serializable data class Like(val user_id: String = "", val username: String = "")

@Serializable
data class User(
    val user_id: String = "",
    val username: String = "",
    val role: String = "",
    val profilepic_version: Int = 0,
    val bio: String = "",
)

/** What the server stores for a chat message or a media change. Each kind only fills in its own fields. */
@Serializable
data class Post(
    val id: String = "",
    val user_id: String = "",
    val username: String = "",
    val date: Long = 0,
    val likes: List<Like> = emptyList(),
    val message: String = "",
    val edited: Boolean = false,
    val quote: String = "",
    val quote_username: String = "",
    val quote_user_id: String = "",
    val quote_id: String = "",
    val link_title: String = "",
    val link_description: String = "",
    val link_image: String = "",
    val link_url: String = "",
    val source: String = "",
    val type: String = "",
    val title: String = "",
    val comment: String = "",
)

@Serializable data class LogItem(val type: String = "", val data: Post = Post())

@Serializable
data class Joined(
    val room_locked: Boolean = false,
    val room_name: String = "",
    val username: String = "",
    val topic: String = "",
    val role: String = "",
    val limited: Boolean = false,
    val superuser: Boolean = false,
    val log_messages: List<LogItem> = emptyList(),
    val userlist: List<User> = emptyList(),
)

@Serializable data class Listed(val id: String, val name: String = "", val topic: String = "", val modified: Long = 0)
@Serializable data class RoomList(val roomlist: List<Listed> = emptyList())
data class Whisper(val with: String, val mine: Boolean, val text: String, val date: Long)
data class Station(val name: String, val url: String)
const val MAIN_ROOM = "main"

// The server rejects anything larger than these.
const val SLICE = 500_000

const val MAX_MESSAGE = 2000
const val MAX_QUOTE = 200
val IMAGE_TYPES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
val TV_TYPES = setOf("mp4", "webm", "mp3", "ogg", "wav", "flac", "m4a")

/** Copied from Hue's default config, because the server only sends its stations to the website. */
val STATIONS = listOf(
    Station("Rekt Network", "https://stream.rekt.network/rekt.mp3"),
    Station("Nightride", "https://stream.nightride.fm/nightride.ogg"),
    Station("Channel 1", "http://stream.tilos.hu/karolyi-chill-eclectic"),
    Station("Le Son Parisien", "http://stream.lesonparisien.com/mid"),
    Station("Anima Trip Hop Lounge", "http://amoris.sknt.ru/triphop.mp3"),
    Station("Anima Dub Techno", "http://amoris.sknt.ru/dubtechno.mp3"),
    Station("Anima Electronic Styles", "http://amoris.sknt.ru/electronic.mp3"),
    Station("Anima Goa Psy Trance", "http://amoris.sknt.ru/goa.mp3"),
    Station("Anima Dub Step", "http://amoris.sknt.ru/dubstep.mp3"),
    Station("Anima Drum and Bass", "http://amoris.sknt.ru/dnb.mp3"),
    Station("Anima Minimal Deep Techno", "http://amoris.sknt.ru/minimal.mp3"),
    Station("Anima Deep Tech House", "http://amoris.sknt.ru/deeptech.mp3"),
    Station("Anima Ambient", "http://amoris.sknt.ru/ambient.mp3"),
    Station("Anima IDM", "http://amoris.sknt.ru/idm.mp3"),
    Station("Anima New Age", "http://amoris.sknt.ru/newage.mp3"),
    Station("Anima Techno", "http://amoris.sknt.ru/techno.mp3"),
)

/** The 11-character id of a YouTube video, or null for playlists and anything else. */
fun youtubeId(url: String) = Regex("(?:v=|/v/|youtu\\.be/|/embed/|/live/|/shorts/|/watch/)([0-9A-Za-z_-]{11})(?![0-9A-Za-z_-])").find(url)?.groupValues?.get(1)

fun youtubeList(url: String) = Regex("[?&]list=([0-9A-Za-z_-]+)").find(url)?.groupValues?.get(1)
fun twitchChannel(url: String) = Regex("twitch\\.tv/(\\w+)").find(url)?.groupValues?.get(1)
fun extension(name: String) = name.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()

/** Accepts what people type, such as "hue.example.com/", and defaults to a secure address. */
fun cleanServer(typed: String): String {
    val text = typed.trim().trimEnd('/')
    return if (text.isEmpty() || "://" in text) text else "https://$text"
}
