package app.hueco

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private fun data(text: String): JsonObject = json.parseToJsonElement(text).jsonObject
    private val bob = User("1", "bob")
    private val room = Room("main", me = bob, users = listOf(bob))
    private fun Room.chat(id: String, by: String = "1") = on("chat_message", data("""{"id":"$id","user_id":"$by","username":"bob","message":"hi $id","date":1}"""))

    @Test
    fun joinedRoomKeepsKnownLinesOnly() {
        val joined = json.decodeFromString<Joined>(
            """{"username":"bob","role":"op","log_messages":[{"type":"chat","data":{"id":"a","message":"x","link_title":null}},{"type":"odd","data":{}},{"type":"image","data":{"id":"b","source":"b.jpg","type":"upload","size":1.5}}],"userlist":[{"user_id":"1","username":"bob"}]}"""
        )

        val made = Room.of("main", joined)
        assertEquals(listOf(Kind.CHAT, Kind.IMAGE), made.lines.map { it.kind })
        assertEquals("1", made.me.user_id)
        assertTrue(made.staff)
        assertEquals("https://h/static/room/main/image/b.jpg", made.image!!.address("https://h", "main", Kind.IMAGE))
    }

    @Test
    fun editsReplaceInPlace() {
        val after = room.chat("a").chat("b").on("chat_message", data("""{"id":"a","message":"new","edited":true}"""))
        assertEquals(listOf("new", "hi b"), after.lines.map { it.post.message })
    }

    @Test
    fun likesToggle() {
        val liked = room.chat("a").on("liked_message", data("""{"id":"a","type":"like","obj":{"user_id":"2","username":"ann"}}"""))
        assertEquals("ann", liked.lines[0].post.likes.single().username)
        assertTrue(liked.on("liked_message", data("""{"id":"a","type":"unlike","obj":{"user_id":"2","username":"ann"}}""")).lines[0].post.likes.isEmpty())
    }

    @Test
    fun deletions() {
        val all = room.chat("a").chat("b", "2").chat("c")
        assertEquals(listOf("a", "c"), all.on("message_deleted", data("""{"id":"b"}""")).lines.map { it.post.id })
        assertEquals(listOf("b", "c"), all.on("deleted_messages_above", data("""{"id":"b"}""")).lines.map { it.post.id })
        assertEquals(listOf("a", "b"), all.on("deleted_messages_below", data("""{"id":"b"}""")).lines.map { it.post.id })
        assertEquals(listOf("b"), all.on("deleted_messages_user", data("""{"user_id":"1"}""")).lines.map { it.post.id })
    }

    @Test
    fun usersComeAndGo() {
        val two = room.on("user_joined", data("""{"user_id":"2","username":"ann"}"""))
        assertEquals(2, two.users.size)
        assertEquals("eve", two.on("new_username", data("""{"user_id":"2","username":"eve","old_username":"ann"}""")).user("2")!!.username)
        assertEquals(1, two.on("user_disconnected", data("""{"user_id":"2","username":"ann"}""")).users.size)
    }

    @Test
    fun longChatsKeepTheCurrentMedia() {
        var now = room.on("image_source_changed", data("""{"id":"pic","source":"https://x/a.jpg"}"""))
        repeat(MAX_LINES + 20) { now = now.chat("m$it") }
        assertEquals(MAX_LINES, now.lines.size)
        assertEquals("pic", now.image!!.id)
    }

    @Test
    fun commandsNeverLeakIntoTheChat() {
        assertEquals(Command.Say("hello"), command("hello"))
        assertEquals(Command.Say("//slash"), command("//slash"))
        assertEquals(Command.Say("/me waves"), command("/me waves"))
        assertEquals(Command.Change(Kind.TV, "some song"), command("/tv some song"))
        assertEquals(Command.Unknown("/ban"), command("/ban bob"))
    }

    @Test
    fun formatting() {
        val opened = mutableListOf<String>()
        fun plain(text: String) = styled(text) { opened += it }
        assertEquals("a bold word", plain("a **bold** word").text)
        assertEquals("a bold word", plain("a *bold* word").text)
        assertEquals("2 * 3 * 4", plain("2 * 3 * 4").text)
        assertEquals("snake_case_name", plain("snake_case_name").text)
        assertEquals("see here", plain("see [anchor https://a.b]here[/anchor]").text)
        assertEquals("/slash", plain("//slash").text)
        assertEquals(listOf("https://a.b/c_d_e", "https://en.org/x_(y)"), urls("go https://a.b/c_d_e. (or https://en.org/x_(y))"))
        assertEquals("https://a.b/c_d_e.", plain("https://a.b/c_d_e.").text)
    }

    @Test
    fun mentionsAreWholeWords() {
        assertTrue(mentions("hey Bob!", "bob"))
        assertFalse(mentions("bobcat", "bob"))
    }

    @Test
    fun videoLinks() {
        assertEquals("dQw4w9WgXcQ", youtubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=3"))
        assertEquals("dQw4w9WgXcQ", youtubeId("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(youtubeId("https://www.youtube.com/playlist?list=PL123456789012"))
        assertEquals("PL123456789012", youtubeList("https://www.youtube.com/playlist?list=PL123456789012"))
        assertEquals("someone", twitchChannel("https://www.twitch.tv/someone"))
    }

    @Test
    fun serversAreSecureByDefault() {
        assertEquals("https://hue.example.com", cleanServer(" hue.example.com/ "))
        assertEquals("http://10.0.0.2:3210", cleanServer("http://10.0.0.2:3210"))
    }

    @Test
    fun quotesFitTheServerLimit() {
        val quote = quoteOf(Post(message = "a\nb " + "x".repeat(500)))
        assertFalse('\n' in quote)
        assertTrue(quote.length <= MAX_QUOTE + 10)
    }
}
