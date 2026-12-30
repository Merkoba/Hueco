package app.hueco

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Autoplay(val label: String) { ALWAYS("Always"), WIFI("On Wi-Fi"), NEVER("Never") }

@Serializable
data class Prefs(
    val server: String = "",
    val username: String = "",
    val room: String = MAIN_ROOM,
    val black: Boolean = false,
    val textScale: Float = 1f,
    val autoplay: Autoplay = Autoplay.WIFI,
    val showComings: Boolean = true,
    val split: Float = .38f,
    val showMedia: Boolean = true,
    val secret: String = "",
)

/** A value kept in memory and written to disk in the background, newest state wins. */
class Store<T>(file: File, private val serializer: KSerializer<T>, default: T, scope: CoroutineScope) {
    private val atomic = AtomicFile(file)

    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(serializer, atomic.readFully().decodeToString()) }.getOrDefault(default)
    )

    private val dirty = Channel<Unit>(Channel.CONFLATED)
    val flow = state.asStateFlow()
    val value get() = state.value

    init {
        scope.launch(Dispatchers.IO) {
            for (x in dirty) {
                val out = runCatching { atomic.startWrite() }.getOrNull() ?: continue

                try {
                    out.write(json.encodeToString(serializer, state.value).encodeToByteArray())
                    atomic.finishWrite(out)
                } catch (e: Exception) { atomic.failWrite(out) }

                delay(300)
            }
        }
    }

    fun update(f: (T) -> T) { state.update(f); dirty.trySend(Unit) }
}

/**
 * Encrypts the password with a key that never leaves the phone's secure storage.
 * It has to be recoverable, because the server wants the password on every reconnection.
 */
object Vault {
    private const val ALIAS = "login"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_SIZE = 12

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }

        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    fun lock(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.encodeToByteArray()), Base64.NO_WRAP)
    }

    /** Null when the key is gone, for example after moving to another phone. */
    fun open(secret: String): String? = runCatching {
        val bytes = Base64.decode(secret, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE)) }
        cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).decodeToString()
    }.getOrNull()
}
