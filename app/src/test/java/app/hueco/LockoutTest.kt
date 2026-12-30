package app.hueco

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Kept apart from the other live tests because the server blocks our address for two minutes afterwards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LockoutTest {
    @Test
    fun wrongPasswordIsNeverRetried() = runBlocking {
        val server = System.getenv("HUE_LOCKOUT_SERVER").orEmpty()
        assumeTrue(server.isNotEmpty())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val connection = Connection(OkHttpClient(), scope)
        connection.open(Login(server, "bob", "wrong"), MAIN_ROOM, trusted = false)
        val failure = withTimeout(15_000) { connection.status.first { it is Status.Failed } as Status.Failed }
        assertTrue(failure.login)

        // Long enough for an automatic reconnection to show up.
        delay(3_000)

        assertEquals(failure, connection.status.value)
        scope.cancel()
    }
}
