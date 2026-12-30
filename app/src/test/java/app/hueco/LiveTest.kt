package app.hueco

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Runs against a real Hue server when HUE_SERVER is set. See the README. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LiveTest {
    private val server = System.getenv("HUE_SERVER").orEmpty()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ack = Connection(OkHttpClient(), scope)
    private val bob = Connection(OkHttpClient(), scope)
    private fun login(name: String, password: String = "pass1234") = Login(server, name, password)
    private fun live(test: suspend () -> Unit) = runBlocking { withTimeout(15_000) { test() } }
    private suspend fun Connection.until(check: (Room) -> Boolean) = room.first { it != null && check(it) }!!

    @Before
    fun needsServer() = assumeTrue(server.isNotEmpty())

    @After
    fun hangUp() {
        ack.close()
        bob.close()
        scope.cancel()
    }

    private suspend fun joinBoth() {
        ack.open(login("ack"), MAIN_ROOM, trusted = false)
        ack.status.first { it == Status.Online }
        bob.open(login("bob"), MAIN_ROOM, trusted = false)
        bob.status.first { it == Status.Online }
        ack.until { r -> r.users.any { it.username == "bob" } }
    }

    @Test
    fun chatWhispersAndLikes() = live {
        joinBoth()
        assertTrue(bob.room.value!!.me.user_id.isNotEmpty())
        ack.send("create_room", "name" to "Side room", "public" to true)
        delay(500)
        ack.send("get_roomlist")
        ack.rooms.first { list -> list.any { it.name == "Side room" } }
        val text = "hello ${System.nanoTime()}"
        ack.send("sendchat", "message" to text)
        val post = bob.until { r -> r.lines.any { it.post.message == text } }.lines.last { it.post.message == text }.post
        bob.send("sendchat", "message" to "reply to $text", "quote" to quoteOf(post), "quote_username" to post.username, "quote_user_id" to post.user_id, "quote_id" to post.id)
        ack.until { r -> r.lines.any { it.post.quote == text && it.post.quote_username == "ack" } }
        bob.send("like_message", "id" to post.id, "type" to "like")
        ack.until { r -> r.lines.any { it.post.id == post.id && it.post.likes.any { l -> l.username == "bob" } } }
        ack.send("sendchat", "message" to "$text edited", "edit_id" to post.id)
        bob.until { r -> r.lines.any { it.post.id == post.id && it.post.edited } }
        ack.send("whisper", "type" to "user", "usernames" to listOf("bob"), "message" to "psst")
        assertEquals(Whisper("ack", false, "psst", 0), bob.whispers.first { it.isNotEmpty() }.last().copy(date = 0))
        assertTrue(ack.whispers.first { it.isNotEmpty() }.last().mine)
        ack.send("delete_message", "id" to post.id)
        bob.until { r -> r.lines.none { it.post.id == post.id } }
    }

    @Test
    fun uploadsInSlices() = live {
        joinBoth()

        // Padding after the picture data pushes it over one slice without breaking it.
        val png = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==", 0)

        val file = File.createTempFile("live", ".png").apply { writeBytes(png + ByteArray(SLICE * 2 + 1000)) }
        val before = bob.room.value!!.image?.id
        assertTrue(ack.upload("live.png", file, tv = false, comment = "from the test"))
        val image = bob.until { it.image != null && it.image!!.id != before }.image!!
        assertEquals("from the test", image.comment)
        assertEquals("upload", image.type)
        ack.upload.first { it == null }
        assertFalse(file.exists())
        val address = image.address(server, MAIN_ROOM, Kind.IMAGE)
        OkHttpClient().newCall(okhttp3.Request.Builder().url(address).build()).execute().use { assertEquals(200, it.code) }
    }

    @Test
    fun tvChangesAndMissingRooms() = live {
        joinBoth()
        val url = "https://example.com/${System.nanoTime()}.mp4"
        ack.send("change_tv_source", "src" to url)
        assertEquals("ack", bob.until { it.tv?.source == url }.tv!!.username)

        // A room that doesn't exist should land us in the main one.
        bob.open(login("bob"), "nowhere", trusted = true)

        bob.status.first { it == Status.Online }
        assertEquals(MAIN_ROOM, bob.room.value!!.id)
    }

    @Test
    fun comesBackAfterADrop() = live {
        ack.open(login("ack"), MAIN_ROOM, trusted = true)
        ack.status.first { it == Status.Online }
        ack.close()
        assertEquals(Status.Closed, ack.status.value)
        assertNotNull(ack.room.value)
        ack.open(login("ack"), MAIN_ROOM, trusted = true)
        ack.status.first { it == Status.Online }
    }

    @Test
    fun unreachableServerFailsOnce() = live {
        ack.open(Login("http://localhost:1", "ack", "x"), MAIN_ROOM, trusted = false)
        assertTrue((ack.status.first { it is Status.Failed } as Status.Failed).login)
    }
}
