package app.hueco

import android.app.Application
import android.content.ContentValues
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class App : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http by lazy { OkHttpClient() }

    // Kept out of backups because it holds the encrypted password.
    val prefs by lazy { Store(File(noBackupFilesDir, "prefs.json"), Prefs.serializer(), Prefs(), scope) }

    // A socket that says nothing is normal, so it must not time out like a download would.
    val connection by lazy { Connection(http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build(), scope) }

    val radio by lazy { Radio(this) }
    private var leaving: Job? = null

    /** Kept only in memory, for the first login and for phones where the secure key fails. */
    private var password: String? = null

    /** The saved login, or null when someone has to sign in. */
    fun login(): Login? {
        val p = prefs.value
        val secret = password ?: p.secret.takeIf { it.isNotEmpty() }?.let(Vault::open) ?: return null
        return Login(p.server, p.username, secret).also { password = secret }
    }

    fun signIn(login: Login) {
        val same = prefs.value.server == login.server
        password = login.password
        val room = if (same) prefs.value.room else MAIN_ROOM
        prefs.update { it.copy(server = login.server, username = login.username, room = room, secret = "") }
        connection.forget()
        connection.open(login, room, trusted = false)

        // Only remember a password that worked.
        scope.launch {
            val result = connection.status.first { it is Status.Online || it is Status.Failed || it is Status.Closed }
            if (result == Status.Online && password == login.password) runCatching { Vault.lock(login.password) }.onSuccess { s -> prefs.update { it.copy(secret = s) } }
        }
    }

    fun signOut() {
        password = null
        prefs.update { it.copy(secret = "", room = MAIN_ROOM) }
        connection.forget()
        radio.stop()
    }

    fun enter(room: String) {
        val login = login() ?: return
        prefs.update { it.copy(room = room) }
        connection.open(login, room, trusted = prefs.value.secret.isNotEmpty())
    }

    /** On screen again. A connection that failed for a reason stays that way until someone retries. */
    fun entered() {
        leaving?.cancel()
        val status = connection.status.value
        if (status == Status.Closed || status == Status.Lost) enter(prefs.value.room)
    }

    /** Stays connected for a minute, so picking a file or answering a message elsewhere doesn't leave the room. */
    fun left() {
        leaving?.cancel()

        leaving = scope.launch {
            delay(60_000)
            if (connection.status.value !is Status.Failed) connection.close()
        }
    }

    /** Whether the connection counts as mobile data. Follows the phone as it moves between networks. */
    val metered by lazy {
        val manager = getSystemService(ConnectivityManager::class.java)
        val state = MutableStateFlow(manager.isActiveNetworkMetered)

        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) {
                state.value = !now.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
        })

        state.asStateFlow()
    }

    fun autoplay() = when (prefs.value.autoplay) {
        Autoplay.ALWAYS -> true
        Autoplay.WIFI -> !metered.value
        Autoplay.NEVER -> false
    }

    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })); add(AnimatedImageDecoder.Factory()) }
        .diskCache { DiskCache.Builder().directory(File(cacheDir, "images")).maxSizeBytes(300L shl 20).build() }
        .crossfade(150)
        .build()

    /** Saves a picture to the Hueco album. Returns whether it worked. */
    suspend fun savePicture(url: String): Boolean = withContext(Dispatchers.IO) {
        val name = extension(url).let { ext -> "hueco_${System.currentTimeMillis()}.${ext.ifEmpty { "jpg" }}" }

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension(name)) ?: "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Hueco")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val target = runCatching { contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return@withContext false

        val saved = runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                contentResolver.openOutputStream(target)!!.use { r.body!!.byteStream().copyTo(it) }
            }

            contentResolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }.isSuccess

        if (!saved) contentResolver.delete(target, null, null)
        saved
    }

    /** Copies a picked file so it stays readable for the whole upload. Null if it can't be read or has the wrong type. */
    suspend fun prepareUpload(uri: Uri): Picked? = withContext(Dispatchers.IO) {
        runCatching {
            var name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
            val types = IMAGE_TYPES + TV_TYPES

            // The server goes by the extension, which some apps leave out of the name.
            if (extension(name) !in types) name = "${name.ifEmpty { "file" }}.${MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri))}"

            if (extension(name) !in types) return@runCatching null
            val file = File.createTempFile("upload", null, cacheDir)
            contentResolver.openInputStream(uri)!!.use { from -> file.outputStream().use { from.copyTo(it) } }
            Picked(name, file, extension(name) in TV_TYPES)
        }.getOrNull()
    }
}

class Picked(val name: String, val file: File, val tv: Boolean)
