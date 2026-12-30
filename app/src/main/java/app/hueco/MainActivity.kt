package app.hueco

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        val app = application as App
        setContent { Root(app) }
    }

    override fun onStart() {
        super.onStart()
        (application as App).entered()
    }

    override fun onStop() {
        super.onStop()
        (application as App).left()
    }
}

@Composable
fun Root(app: App) {
    val prefs by app.prefs.flow.collectAsState()
    val status by app.connection.status.collectAsState()
    val room by app.connection.room.collectAsState()

    CompositionLocalProvider(LocalApp provides app) {
        HuecoTheme(prefs) {
            val failure = status as? Status.Failed

            // Until a login has worked once there is no room to show.
            if (prefs.secret.isEmpty() && room == null || failure?.login == true) LoginScreen()
            else RoomScreen()
        }
    }
}
