package app.hueco

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val DEFAULT_SERVER = "https://hue.merkoba.com"

@Composable
fun LoginScreen() {
    val app = LocalApp.current
    val context = LocalContext.current
    val status by app.connection.status.collectAsState()
    var server by rememberSaveable { mutableStateOf(app.prefs.value.server.ifEmpty { DEFAULT_SERVER }) }
    var username by rememberSaveable { mutableStateOf(app.prefs.value.username) }

    // Not saveable, so the password is never written to disk in the clear.
    var password by remember { mutableStateOf("") }

    var visible by remember { mutableStateOf(false) }
    val busy = status == Status.Connecting
    val insecure = server.trim().startsWith("http://")
    val ready = !busy && server.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    fun submit() {
        if (ready) app.signIn(Login(cleanServer(server), username.trim(), password.trim()))
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 420.dp), Arrangement.spacedBy(14.dp)) {
            Text("Hueco", color = T.pink, fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
            Text("Sign in to a Hue server", Modifier.padding(bottom = 10.dp), color = T.dim)

            OutlinedTextField(
                server, { server = it }, Modifier.fillMaxWidth(),
                label = { Text("Server") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            )

            OutlinedTextField(
                username, { username = it }, Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                label = { Text("Username") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
            )

            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { IconButton({ visible = !visible }) { Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide password" else "Show password") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions { submit() },
            )

            if (insecure) Text("This address isn't encrypted, so Android will block it. Use https:// instead.", color = T.yellow, fontSize = 14.sp)
            (status as? Status.Failed)?.let { Text(it.reason, color = T.red, fontSize = 14.sp) }

            Button(::submit, Modifier.fillMaxWidth().padding(top = 6.dp).height(52.dp), enabled = ready) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text("Sign in", fontSize = 16.sp)
            }

            TextButton({ context.openWeb("${cleanServer(server)}/register") }, Modifier.align(Alignment.CenterHorizontally)) { Text("Create an account on the website") }
        }
    }
}
