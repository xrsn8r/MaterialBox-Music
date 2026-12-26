package app.materialbox.music.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable data class Profile(val id: String, val name: String, val color: Long = 0, val locked: Boolean = false)
@Serializable data class Device(val id: String, val name: String, val lastSeen: Long = 0, val current: Boolean = false)
@Serializable internal data class Remote(val kind: String, val key: String, val value: String? = null, val updatedAt: Long, val deleted: Boolean = false)
@Serializable internal data class SyncBody(val profile: String, val since: Long, val changes: List<Remote>)
@Serializable internal data class SyncReply(val seq: Long, val changes: List<Remote>, val more: Boolean)
@Serializable internal data class LoginReply(val token: String, val profiles: List<Profile>, val box: String? = null)
@Serializable internal data class Ways(val passkeys: Boolean, val password: Boolean)
@Serializable internal data class PasskeyStart(val id: String, val publicKey: JsonObject)
@Serializable internal data class PasskeyAnswer(val id: String, val credential: JsonObject, val deviceName: String, val web: Boolean)
@Serializable internal data class PairStart(val deviceName: String, val key: String)
@Serializable internal data class PairCode(val code: String, val secret: String, val expiresInSeconds: Long, val intervalSeconds: Int)
@Serializable internal data class PairOffer(val direct: Boolean)
@Serializable internal data class PairClaim(val code: String, val deviceName: String, val key: String)
@Serializable internal data class PairSecret(val secret: String)
@Serializable internal data class PairApprove(val code: String, val box: String? = null)
@Serializable data class Waiting(val deviceName: String, val key: String? = null)
@Serializable internal data class Pin(val pin: String)
@Serializable private data class Refusal(val error: String)

/** Said in words for the screen. [code] is the server's answer, or 0 when there was none. */
class SyncException(message: String, val code: Int = 0) : IOException(message)

/** Requests to the MaterialBox sync server, whose API is described in the MaterialBox repository under server/. */
internal class SyncServer(private val http: OkHttpClient, val json: Json) {
    fun <T> body(of: SerializationStrategy<T>, value: T) = json.encodeToString(of, value)
    fun <T> read(of: DeserializationStrategy<T>, text: String): T = try { json.decodeFromString(of, text) } catch (_: IllegalArgumentException) { throw SyncException(NOT_ONE) }

    suspend fun raw(method: String, url: String, token: String? = null, body: String? = null): Pair<Int, String> = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(url).method(method, body?.toRequestBody(JSON) ?: if (method == "POST") "".toRequestBody(JSON) else null)
        token?.let { request.header("Authorization", "Bearer $it") }
        try { http.newCall(request.build()).execute().use { it.code to it.body.string() } } catch (_: IOException) {
            // Stopped by the app itself, which says nothing about the server.
            if (Thread.interrupted()) throw InterruptedException()
            throw SyncException("Can't reach the sync server.")
        }
    }

    suspend fun call(method: String, url: String, token: String? = null, body: String? = null): String {
        val (code, text) = raw(method, url, token, body)
        if (code == 401 && token != null) throw SyncException("This device was signed out of the sync server. Sign in again.", 401)
        if (code !in 200..299) throw refusal(code, text)
        return text
    }

    fun refusal(code: Int, text: String) = SyncException(runCatching { json.decodeFromString(Refusal.serializer(), text).error }.getOrNull() ?: "The sync server isn't working right now (error $code).", code)

    companion object {
        private val JSON = "application/json".toMediaType()
        const val NOT_ONE = "That isn't a MaterialBox server, or something on this network got in the way."

        /** "sync.example.com" becomes "https://sync.example.com". Plain http only reaches this device itself. */
        fun address(typed: String): String {
            val text = typed.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
            val url = text.toHttpUrlOrNull() ?: throw SyncException("Enter your server's address, such as sync.example.com.")
            if (!url.isHttps && url.host != "127.0.0.1") throw SyncException("The address has to start with https.")
            return url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
        }
    }
}
