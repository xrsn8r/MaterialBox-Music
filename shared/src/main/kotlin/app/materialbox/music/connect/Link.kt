package app.materialbox.music.connect

import app.materialbox.common.Account
import app.materialbox.music.connect.ConnectState.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** A device that has MB Music open right now. */
data class ConnectDevice(val id: String, val name: String, val phone: Boolean, val self: Boolean = false)

/** What comes in over the [Link]. */
internal sealed interface Heard {
    class Devices(val all: List<ConnectDevice>) : Heard
    /** Without a [state] nothing is shared yet. Without a [queue] it's still the same one. */
    class Shared(val host: String?, val state: String?, val queue: String?, val ageMs: Long) : Heard
    class Message(val from: String, val body: String) : Heard
    /** The device a message was meant for isn't there. */
    class Gone(val device: String) : Heard
    data object Lost : Heard
}

/** What [Connect] talks through. Tests put pretend devices together without a server. */
internal interface Wire {
    /** Stays connected until it's cancelled. [refused] is told when the account isn't let in any more. */
    suspend fun run(account: Account, kind: String, status: (ConnectState.Status) -> Unit, refused: () -> Unit, heard: suspend (Heard) -> Unit)
    /** False when there's no connection. */
    fun say(what: String, about: JsonObjectBuilder.() -> Unit = {}): Boolean
    /** Tries again right away, and checks that the connection still works. */
    fun nudge()
}

/** The connection to the sync server, whose side is MusicLive.kt in the MaterialBox repository. */
internal class Link(http: OkHttpClient, private val online: () -> Boolean, /** Rarely heard from, to save battery. */ private val quiet: () -> Boolean) : Wire {
    private enum class End { LOST, FAILED, OLD_SERVER, REFUSED }

    private val http = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
    @Volatile private var socket: WebSocket? = null
    private val nudges = Channel<Unit>(Channel.CONFLATED)
    private val beats = Channel<Unit>(Channel.CONFLATED)

    override fun nudge() { nudges.trySend(Unit) }

    override fun say(what: String, about: JsonObjectBuilder.() -> Unit): Boolean = socket?.send(buildJsonObject { put("t", what); about() }.toString()) == true

    override suspend fun run(account: Account, kind: String, status: (Status) -> Unit, refused: () -> Unit, heard: suspend (Heard) -> Unit) {
        var wait = SOON_MS
        try {
            while (true) {
                if (!online()) { status(Status.OFFLINE); pause(if (quiet()) 60_000 else 3_000); continue }
                status(Status.CONNECTING)
                val began = System.nanoTime()
                when (once(account, kind, status, heard)) {
                    // Back at once, unless it keeps happening.
                    End.LOST -> { wait = if (System.nanoTime() - began > STEADY_NANOS) SOON_MS else (wait * 2).coerceAtMost(30_000); status(Status.CONNECTING) }
                    End.FAILED -> { wait = (wait * 2).coerceAtMost(if (quiet()) 300_000 else 30_000); status(Status.OFFLINE) }
                    End.OLD_SERVER -> { wait = 600_000; status(Status.OLD_SERVER) }
                    End.REFUSED -> { wait = 60_000; status(Status.OFFLINE); refused() }
                }
                pause(wait)
            }
        } finally { status(Status.OFF) }
    }

    private suspend fun pause(ms: Long) { withTimeoutOrNull(ms) { nudges.receive() } }

    private suspend fun once(account: Account, kind: String, status: (Status) -> Unit, heard: suspend (Heard) -> Unit): End = coroutineScope {
        val texts = Channel<String>(Channel.UNLIMITED)
        var opened = false; var end = End.FAILED
        val request = runCatching { Request.Builder().url("${account.server}/api/music/live?profile=${account.profile}").header("Authorization", "Bearer ${account.token}").build() }.getOrNull() ?: return@coroutineScope End.FAILED
        val ws = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket; texts.trySend("") }
            override fun onMessage(webSocket: WebSocket, text: String) { texts.trySend(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { if (code == NO_PROFILE) end = End.REFUSED; webSocket.close(1000, null); texts.close() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                when (response?.code) { 401 -> end = End.REFUSED; 404, 405 -> end = End.OLD_SERVER }
                texts.close()
            }
        })
        val beating = launch(start = CoroutineStart.LAZY) {
            while (true) {
                val next = if (quiet()) QUIET_S else NEXT_S
                beats.tryReceive()
                say("beat") { put("next", next) }
                // No answer: the network changed or went away without a word.
                if (withTimeoutOrNull(ANSWER_MS) { beats.receive() } == null) { ws.cancel(); texts.close(); break }
                pause(next * 1000L)
            }
        }
        try {
            for (text in texts) {
                if (text.isEmpty()) { opened = true; status(Status.ONLINE); say("hello") { put("kind", kind) }; beating.start(); continue }
                val o = withContext(Dispatchers.Default) { runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() } ?: continue
                if (o.text("t") == "beat") beats.trySend(Unit) else read(o)?.let { heard(it) }
            }
        } finally {
            socket = null; beating.cancel()
            // Said goodbye to when it's this app that leaves, so the others know at once.
            if (!ws.close(1000, null)) ws.cancel()
        }
        if (opened) heard(Heard.Lost)
        if (opened && end == End.FAILED) End.LOST else end
    }

    private fun read(o: JsonObject): Heard? = try {
        when (o.text("t")) {
            "devices" -> Heard.Devices(o["devices"]!!.jsonArray.map { it.jsonObject }.map { d -> ConnectDevice(d.text("id")!!, name(d.text("name").orEmpty()), d.text("kind") != "desktop", d.text("self") == "true") })
            "shared" -> Heard.Shared(o.text("host"), o.text("state"), o.text("queue"), (o["age"] as? JsonPrimitive)?.longOrNull ?: 0)
            "msg" -> Heard.Message(o.text("from")!!, o.text("body")!!)
            "gone" -> Heard.Gone(o.text("to")!!)
            else -> null
        }
    } catch (e: CancellationException) { throw e } catch (_: RuntimeException) { null }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Signed in as "Pixel 9 Pro · MB Music", as the same phone can have MaterialBox too. */
        private fun name(full: String) = full.substringBefore(" · ").ifBlank { "Device" }

        private const val NO_PROFILE = 4404
        private const val SOON_MS = 1_000L
        private const val STEADY_NANOS = 20_000_000_000L
        private const val ANSWER_MS = 10_000L
        private const val NEXT_S = 45
        private const val QUIET_S = 240
    }
}
