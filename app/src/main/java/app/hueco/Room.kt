package app.hueco

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

enum class Kind { CHAT, IMAGE, TV, NOTICE }
data class Line(val kind: Kind, val post: Post)
const val MAX_LINES = 500

/** Marks notices about people joining and leaving, which can be turned off. */
const val COMING = "coming"

data class Room(
    val id: String,
    val name: String = "",
    val topic: String = "",
    val me: User = User(),
    val limited: Boolean = false,
    val superuser: Boolean = false,
    val lines: List<Line> = emptyList(),
    val users: List<User> = emptyList(),
    val notices: Int = 0,
) {
    val images by lazy { lines.filter { it.kind == Kind.IMAGE }.map { it.post } }
    val image get() = images.lastOrNull()
    val tv by lazy { lines.lastOrNull { it.kind == Kind.TV }?.post }
    val staff get() = superuser || me.role == "admin" || me.role == "op"
    val canPost get() = !limited || staff
    fun user(id: String) = users.firstOrNull { it.user_id == id }

    private fun add(line: Line): Room {
        val all = lines + line
        if (all.size <= MAX_LINES) return copy(lines = all)

        // The current image and video must survive even when a lot of chat came after them.
        val keep = setOfNotNull(all.lastOrNull { it.kind == Kind.IMAGE }, all.lastOrNull { it.kind == Kind.TV })

        val old = all.indexOfFirst { it !in keep }
        return copy(lines = all.filterIndexed { i, _ -> i != old })
    }

    private fun note(text: String, type: String = "") = copy(notices = notices + 1)
        .add(Line(Kind.NOTICE, Post(id = "notice_$notices", date = System.currentTimeMillis(), message = text, type = type)))

    private fun edit(id: String, change: (Post) -> Post) = copy(lines = lines.map { if (it.post.id == id) it.copy(post = change(it.post)) else it })

    private fun editUser(match: (User) -> Boolean, change: (User) -> User) = copy(
        users = users.map { if (match(it)) change(it) else it },
        me = if (match(me)) change(me) else me,
    )

    /** The room after one server event. Unknown events change nothing. */
    fun on(type: String, data: JsonObject): Room {
        fun text(key: String) = (data[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
        val who = text("username")

        return when (type) {
            "chat_message" -> {
                val post = json.decodeFromJsonElement<Post>(data)
                if (post.edited && lines.any { it.post.id == post.id }) edit(post.id) { post } else add(Line(Kind.CHAT, post))
            }
            "image_source_changed" -> add(Line(Kind.IMAGE, json.decodeFromJsonElement<Post>(data)))
            "tv_source_changed" -> add(Line(Kind.TV, json.decodeFromJsonElement<Post>(data)))
            "edited_media_comment" -> edit(text("id")) { it.copy(comment = text("comment")) }
            "liked_message" -> {
                val like = data["obj"]?.let { json.decodeFromJsonElement<Like>(it) } ?: return this

                edit(text("id")) { post ->
                    val others = post.likes.filter { it.user_id != like.user_id }
                    post.copy(likes = if (text("type") == "like") others + like else others)
                }
            }
            "message_deleted" -> copy(lines = lines.filter { it.post.id != text("id") })
            "deleted_messages_above" -> after(text("id"), above = true)
            "deleted_messages_below" -> after(text("id"), above = false)
            "deleted_messages_user" -> copy(lines = lines.filter { it.kind == Kind.NOTICE || it.post.user_id != text("user_id") })
            "log_cleared" -> copy(lines = emptyList()).note("$who cleared the log")
            "user_joined" -> {
                val user = json.decodeFromJsonElement<User>(data)
                copy(users = users.filter { it.user_id != user.user_id } + user).note("${user.username} joined", COMING)
            }
            "user_disconnected" -> {
                val how = when (text("disconnection_type")) {
                    "kicked" -> "was kicked by ${text("info1")}"
                    "banned" -> "was banned by ${text("info1")}"
                    "pinged" -> "lost the connection"
                    else -> "left"
                }

                copy(users = users.filter { it.user_id != text("user_id") }).note("$who $how", COMING)
            }
            "new_username" -> editUser({ it.user_id == text("user_id") || it.username == text("old_username") }) { it.copy(username = who) }.note("${text("old_username")} is now $who")
            "user_role_changed" -> editUser({ it.username == text("username2") }) { it.copy(role = text("role")) }.note("${text("username1")} made ${text("username2")} ${roleName(text("role"))}")
            "profilepic_changed" -> editUser({ it.user_id == text("user_id") }) { it.copy(profilepic_version = data["profilepic_version"]?.jsonPrimitive?.intOrNull ?: it.profilepic_version) }
            "bio_changed" -> editUser({ it.user_id == text("user_id") }) { it.copy(bio = text("bio")) }
            "topic_changed" -> copy(topic = text("topic")).note("$who changed the topic to: ${text("topic")}")
            "room_name_changed" -> copy(name = text("name")).note("$who renamed the room to ${text("name")}")
            "limited_changed" -> {
                val on = data["limited"]?.jsonPrimitive?.booleanOrNull == true
                copy(limited = on).note(if (on) "$who limited the room to admins and ops" else "$who opened the room to everyone")
            }
            "user_banned" -> note("${text("username1")} banned ${text("username2")}")
            "user_unbanned" -> note("${text("username1")} unbanned ${text("username2")}")
            "notification" -> note("$who ${text("message")}")
            "system_broadcast" -> note("System: ${text("message")}")
            else -> this
        }
    }

    private fun after(id: String, above: Boolean): Room {
        val at = lines.indexOfFirst { it.post.id == id }
        return if (at < 0) this else copy(lines = if (above) lines.drop(at) else lines.take(at + 1))
    }

    companion object {
        fun of(id: String, data: Joined): Room {
            val lines = data.log_messages.mapNotNull { item ->
                when (item.type) {
                    "chat" -> Line(Kind.CHAT, item.data)
                    "image" -> Line(Kind.IMAGE, item.data).takeIf { item.data.source.isNotEmpty() }
                    "tv" -> Line(Kind.TV, item.data).takeIf { item.data.source.isNotEmpty() }
                    else -> null
                }
            }

            // The server doesn't send our own id, but we are always in the user list.
            val me = data.userlist.firstOrNull { it.username == data.username } ?: User(username = data.username)

            return Room(id, data.room_name, data.topic, me.copy(role = data.role), data.limited, data.superuser, lines.distinctBy { it.post.id }, data.userlist)
        }
    }
}

fun roleName(role: String) = when (role) {
    "admin" -> "an admin"
    "op" -> "an op"
    else -> "a regular user"
}

/** Problems the server reports to us alone, in words. Null for everything else. */
fun complaint(type: String) = when (type) {
    "image_not_found" -> "Couldn't find that image"
    "video_not_found" -> "Couldn't find that video"
    "same_image" -> "That image is already showing"
    "same_tv" -> "That video is already on"
    "image_cooldown_wait", "tv_cooldown_wait" -> "It was just changed. Try again in a moment"
    "edit_failed" -> "That message is gone or too old to edit"
    "forbidden_user" -> "You can't do that to this user"
    "user_not_in_room" -> "That user isn't in the room"
    "upload_error" -> "The server rejected the file"
    else -> null
}
