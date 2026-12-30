package app.hueco

import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

data class Login(val server: String, val username: String, val password: String)

sealed interface Status {
    data object Closed : Status
    data object Connecting : Status
    data object Online : Status

    /** Had a working connection and is trying to get it back. */
    data object Lost : Status

    /** Stopped for good until someone acts. [login] is true when the credentials may be the problem. */
    data class Failed(val reason: String, val login: Boolean = false) : Status
}

data class Upload(val name: String, val done: Float)

/** Talks to a Hue server, one room at a time, and keeps the state of that room. */
class Connection(private val http: OkHttpClient, private val scope: CoroutineScope) {
    private val _status = MutableStateFlow<Status>(Status.Closed)
    private val _room = MutableStateFlow<Room?>(null)
    private val _rooms = MutableStateFlow<List<Listed>>(emptyList())
    private val _whispers = MutableStateFlow<List<Whisper>>(emptyList())
    private val _upload = MutableStateFlow<Upload?>(null)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val _progress = MutableSharedFlow<Float>(extraBufferCapacity = 1)
    val status = _status.asStateFlow()
    val room = _room.asStateFlow()
    val rooms = _rooms.asStateFlow()
    val whispers = _whispers.asStateFlow()
    val upload = _upload.asStateFlow()

    /** Short texts to show once. */
    val messages = _messages.asSharedFlow()

    /** Seconds into the video, as told by someone who is watching it. */
    val progress = _progress.asSharedFlow()

    private var socket: Socket? = null
    private var login: Login? = null
    private var sending: Sending? = null

    private class Sending(val name: String, val file: File, val action: String, val comment: String) {
        val date = System.currentTimeMillis()
        var sent = 0L
    }

    /** [trusted]: this login has worked before, so an unreachable server is worth retrying. */
    @Synchronized
    fun open(login: Login, room: String, trusted: Boolean) {
        close()
        this.login = login
        if (_room.value?.id != room) _room.value = null
        _status.value = Status.Connecting

        val options = IO.Options().apply {
            forceNew = true
            transports = arrayOf("websocket")
            reconnection = true
            reconnectionDelay = 1_000
            reconnectionDelayMax = 20_000
            callFactory = http
            webSocketFactory = http
        }

        val socket = runCatching { IO.socket(login.server, options) }.getOrElse {
            _status.value = Status.Failed("That server address doesn't look right", login = true)
            return
        }

        this.socket = socket
        var joined = false

        // Callbacks from a socket we already replaced must not touch the new state.
        fun ifCurrent(act: () -> Unit) = synchronized(this) { if (this.socket === socket) act() }

        socket.on(Socket.EVENT_CONNECT) {
            ifCurrent {
                joined = false
                socket.request("join_room", "alternative" to true, "room_id" to room, "username" to login.username, "password" to login.password, "no_message_board_posts" to true)
            }
        }

        socket.on(Socket.EVENT_CONNECT_ERROR) {
            ifCurrent {
                if (trusted || _room.value != null) _status.value = Status.Lost
                else fail("Couldn't reach the server", login = true)
            }
        }

        socket.on(Socket.EVENT_DISCONNECT) { args ->
            ifCurrent {
                _upload.value = null
                sending = null

                // The server hung up on purpose. A wrong password blocks our address for two minutes, so never retry here.
                if (args.firstOrNull() == "io server disconnect") fail(
                    if (joined) "The server closed the connection. You may have been kicked"
                    else "The server didn't let you in. Check your username and password, then wait two minutes before trying again",
                    login = !joined,
                ) else _status.value = Status.Lost
            }
        }

        socket.on("update") { args ->
            val update = (args.firstOrNull() as? JSONObject)?.let { json.parseToJsonElement(it.toString()) as? JsonObject } ?: return@on
            val type = (update["type"] as? JsonPrimitive)?.contentOrNull ?: return@on
            val data = update["data"] as? JsonObject ?: JsonObject(emptyMap())

            ifCurrent {
                if (type == "joined") joined = true

                // One odd event must not take the whole connection down.
                runCatching { receive(room, type, data) }
            }
        }

        socket.connect()
    }

    @Synchronized
    fun close() {
        socket?.off()
        socket?.disconnect()
        socket = null
        sending = null
        _upload.value = null
        _status.value = Status.Closed
    }

    /** Closes the connection and drops everything the last account could see. */
    @Synchronized
    fun forget() {
        close()
        login = null
        _room.value = null
        _rooms.value = emptyList()
        _whispers.value = emptyList()
    }

    private fun fail(reason: String, login: Boolean = false) {
        close()
        _status.value = Status.Failed(reason, login)
    }

    private fun receive(id: String, type: String, data: JsonObject) {
        fun text(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

        when (type) {
            "joined" -> {
                val answer = json.decodeFromJsonElement<Joined>(data)
                if (answer.room_locked) return fail("You are banned from this room")
                if (_room.value?.id != id) _whispers.value = emptyList()
                _room.value = Room.of(id, answer)
                _status.value = Status.Online
                send("get_roomlist")
            }
            "receive_roomlist" -> _rooms.value = json.decodeFromJsonElement<RoomList>(data).roomlist.sortedByDescending { it.modified }
            "redirect" -> redirect(id, text("location"))
            "whisper" -> if (text("username") != _room.value?.me?.username) whisper(text("username"), false, text("message"))
            "whisper_sent" -> (data["users"] as? kotlinx.serialization.json.JsonArray)?.forEach { whisper(json.decodeFromJsonElement<User>(it).username, true, text("message")) }
            "request_slice_upload" -> if (text("date") == sending?.date.toString()) slice()
            "upload_ended" -> finishUpload()
            "receive_tv_progress" -> text("progress").toFloatOrNull()?.let { _progress.tryEmit(it) }
            else -> {
                if (type == "upload_error") finishUpload()
                complaint(type)?.let { _messages.tryEmit(it) }
                _room.update { it?.on(type, data) }
            }
        }
    }

    /** The website changes pages here. For us it means the room is gone, or that we are banned. */
    private fun redirect(from: String, location: String) {
        val login = login ?: return

        if ("message=" in location) fail(java.net.URLDecoder.decode(location.substringAfter("message="), "UTF-8"))
        else if (from == MAIN_ROOM) fail("This room isn't available")
        else {
            _messages.tryEmit("That room isn't available")
            open(login, MAIN_ROOM, trusted = true)
        }
    }

    private fun whisper(with: String, mine: Boolean, text: String) = _whispers.update { (it + Whisper(with, mine, text, System.currentTimeMillis())).takeLast(MAX_LINES) }

    /** Null values are left out. Returns false when there is no connection to send through. */
    fun send(method: String, vararg fields: Pair<String, Any?>): Boolean {
        val open = socket?.takeIf { _status.value == Status.Online } ?: return false
        open.request(method, *fields)
        return true
    }

    // Not called "send", because the socket has its own method with that name and it would win.
    private fun Socket.request(method: String, vararg fields: Pair<String, Any?>) {
        val body = JSONObject().put("server_method_name", method)
        for ((key, value) in fields) body.put(key, if (value is List<*>) JSONArray(value) else value)
        emit("server_method", body)
    }

    /** Sends [file] in slices, each one when the server asks for it. The file is deleted afterwards. */
    @Synchronized
    fun upload(name: String, file: File, tv: Boolean, comment: String): Boolean {
        if (sending != null || _status.value != Status.Online) return false
        sending = Sending(name, file, if (tv) "tv_upload" else "image_upload", comment)
        _upload.value = Upload(name, 0f)
        slice()
        return true
    }

    private fun slice() {
        val now = sending ?: return

        scope.launch(Dispatchers.IO) {
            val size = now.file.length()

            val bytes = runCatching {
                RandomAccessFile(now.file, "r").use { f ->
                    f.seek(now.sent)
                    ByteArray(minOf(SLICE.toLong(), size - now.sent).toInt()).also { f.readFully(it) }
                }
            }.getOrNull()

            if (bytes == null || bytes.isEmpty()) return@launch finishUpload()

            synchronized(this@Connection) {
                if (sending !== now) return@launch
                now.sent += bytes.size
                _upload.value = Upload(now.name, now.sent / size.toFloat())
                send("slice_upload", "action" to now.action, "name" to now.name, "size" to size, "date" to now.date, "comment" to now.comment, "data" to bytes)
            }
        }
    }

    @Synchronized
    private fun finishUpload() {
        sending?.file?.delete()
        sending = null
        _upload.value = null
    }

    fun cancelUpload() {
        val now = sending ?: return
        send("cancel_upload", "date" to now.date)
        finishUpload()
    }
}
