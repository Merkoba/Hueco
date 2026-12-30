package app.hueco

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.imageDecoderEnabled
import coil3.request.allowHardware
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Walks through the app on a real Hue server and leaves pictures in build/screens. Needs HUE_SERVER. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class ScreensTest {
    @get:Rule
    val ui = createEmptyComposeRule()

    private val server = System.getenv("HUE_SERVER").orEmpty()
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    @Before
    fun needsServer() {
        assumeTrue(server.isNotEmpty())

        // Android's newer decoder doesn't exist here, and drawing by hand can't show pictures that live in graphics memory.
        SingletonImageLoader.setSafe { ImageLoader.Builder(it).imageDecoderEnabled(false).allowHardware(false).build() }
    }

    private fun shoot(name: String) {
        // Pictures load on their own threads, which the test clock doesn't wait for.
        repeat(8) { Thread.sleep(100); ui.waitForIdle() }

        val root = ui.onAllNodes(isRoot()).fetchSemanticsNodes().last().root as ViewRootForTest

        // Drawn by hand, because the usual capture waits for a frame that never comes here.
        val bitmap = ui.runOnIdle { root.view.rootView.let { view -> createBitmap(view.width, view.height).also { view.draw(Canvas(it)) } } }

        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The rule's own waiting runs on the test clock, which is over long before the server answers. */
    private fun waitFor(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000

        while (!check()) {
            assertTrue("Took too long", System.currentTimeMillis() < end)
            Thread.sleep(50)
            ui.waitForIdle()
        }
    }

    private fun signIn() {
        app.signIn(Login(server, "bob", "pass1234"))
        waitFor { app.connection.status.value == Status.Online }
        ui.waitForIdle()
    }

    @Test
    fun tour() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Sign in").assertIsNotEnabled()
            shoot("1-login")
            signIn()
            shoot("2-room")
            ui.onNodeWithText("Message").performTextInput("typed on the phone")
            ui.onNodeWithContentDescription("Send").performClick()
            waitFor { app.connection.room.value!!.lines.any { it.post.message == "typed on the phone" } }
            ui.onAllNodesWithText("typed on the phone").onLast().performTouchInput { longClick() }
            ui.onNodeWithText("Edit").assertExists()
            shoot("3-menu")
            ui.onNodeWithText("Delete").performClick()
            waitFor { app.connection.room.value!!.lines.none { it.post.message == "typed on the phone" } }
            ui.onNodeWithContentDescription("Rooms, users, whispers and radio").performClick()
            shoot("4-rooms")
            ui.onNodeWithText("Users").performClick()
            shoot("5-users")
            ui.onNodeWithText("Radio").performClick()
            shoot("6-radio")
            ui.onNodeWithText("Settings").performClick()
            shoot("7-settings")
        }
    }

    @Test
    fun media() {
        ActivityScenario.launch(MainActivity::class.java).use {
            signIn()
            ui.onNodeWithContentDescription("TV").performClick()
            shoot("8-tv")
            ui.onNodeWithContentDescription("Full screen").performClick()
            ui.onNodeWithContentDescription("Leave full screen").performClick()
            ui.onNodeWithContentDescription("Hide media").performClick()
            shoot("9-chat-only")
            ui.onNodeWithContentDescription("Image").performClick()
            ui.onNodeWithContentDescription("Add an image or video").performClick()
            shoot("10-add")
        }
    }

    @Test
    fun viewer() {
        ActivityScenario.launch(MainActivity::class.java).use {
            signIn()
            ui.onNodeWithContentDescription("a comment on the picture").performClick()
            ui.onNodeWithContentDescription("Save").assertExists()
            shoot("11-viewer")
        }
    }

    @Test
    @Config(qualifiers = "w860dp-h400dp-land-xhdpi")
    fun sideways() {
        ActivityScenario.launch(MainActivity::class.java).use {
            signIn()
            shoot("12-sideways")
        }
    }
}
