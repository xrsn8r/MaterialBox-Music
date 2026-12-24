package app.materialbox.music.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** [error] is TorBox's own name for the problem, such as BAD_TOKEN. The message is fit to show. */
class TorBoxException(message: String, val status: Int, val error: String? = null) : IOException(message) {
    val signedOut get() = status == 401 || error == "BAD_TOKEN" || error == "NO_AUTH"
}

data class SignInCode(val deviceCode: String, val code: String, val page: String, val everySeconds: Int, val expiresInSeconds: Int)

/** The parts of TorBox's API the app uses: signing in, listing files and getting a link to one. */
class TorBox(
    private val http: OkHttpClient,
    private val base: String = "https://api.torbox.app/v1/api",
    private val token: () -> String?,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun startSignIn(): SignInCode {
        val d = io { call(url("user/auth/device/start") { addQueryParameter("app", "MaterialBoxMusic") }) }.jsonObject
        return SignInCode(
            d.text("device_code")!!, d.text("code")!!, d.text("verification_url_complete") ?: d.text("verification_url")!!,
            (d["interval"] as? JsonPrimitive)?.intOrNull?.coerceIn(2, 30) ?: 5,
            (d["expires_in"] as? JsonPrimitive)?.intOrNull ?: 600,
        )
    }

    /** The account's token once the code was entered; null while it hasn't been. */
    suspend fun finishSignIn(code: SignInCode): String? = try {
        io { call(url("user/auth/device/token"), buildJsonObject { put("device_code", code.deviceCode) }) }.jsonObject.text("access_token")
    } catch (e: TorBoxException) {
        if (e.error == "DEVICE_CODE_NOT_USED") null else throw e
    }

    /** Everything in the account that has finished, with its files. */
    suspend fun downloads(): List<Download> {
        val all = LinkedHashMap<String, Download>()
        var offset = 0
        while (true) {
            val page = io {
                call(url("downloads/mylist") {
                    addQueryParameter("files", "true"); addQueryParameter("offset", "$offset"); addQueryParameter("limit", "$PAGE")
                }, auth = true)
            } as? JsonArray ?: break
            page.mapNotNull { download(it as? JsonObject ?: return@mapNotNull null) }.forEach { all["${it.type}:${it.id}"] = it }
            if (page.size < PAGE) break
            offset += PAGE
        }
        return all.values.toList()
    }

    private fun download(d: JsonObject): Download? {
        fun flag(key: String) = (d[key] as? JsonPrimitive)?.booleanOrNull == true
        val done = flag("cached") || flag("download_finished") || ((d["progress"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) >= 1.0
        val files = d["files"] as? JsonArray ?: return null
        if (!done) return null
        return Download(
            d.text("download_type") ?: return null, d.long("id") ?: return null, d.text("name").orEmpty(), d.text("created_at").orEmpty(),
            files.mapNotNull { f -> (f as? JsonObject)?.let { RemoteFile(it.long("id") ?: return@mapNotNull null, it.text("name") ?: it.text("short_name") ?: return@mapNotNull null, it.long("size") ?: 0) } },
        )
    }

    /**
     * A direct link to one file. TorBox opens it for three hours, so it's asked for just before it's
     * needed. Blocking: the player calls it from its own loading thread.
     */
    fun link(ref: FileRef): String {
        val key = token() ?: throw TorBoxException("Sign in to TorBox first", 401)
        val (path, id) = when (ref.type) {
            "usenet" -> "usenet" to "usenet_id"
            "webdl" -> "webdl" to "web_id"
            else -> "torrents" to "torrent_id"
        }
        val out = call(url("$path/requestdl") {
            addQueryParameter("token", key); addQueryParameter(id, "${ref.download}"); addQueryParameter("file_id", "${ref.file}")
        })
        return (out as? JsonPrimitive)?.contentOrNull ?: throw TorBoxException("TorBox didn't give a link for this song", 200)
    }

    private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO, block)

    private fun url(path: String, block: HttpUrl.Builder.() -> Unit = {}): HttpUrl = "$base/$path".toHttpUrl().newBuilder().apply(block).build()

    /** Returns the answer's `data`. */
    private fun call(url: HttpUrl, body: JsonObject? = null, auth: Boolean = false): JsonElement {
        val request = Request.Builder().url(url)
        if (auth) request.header("Authorization", "Bearer ${token() ?: throw TorBoxException("Sign in to TorBox first", 401)}")
        if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
        val (status, text) = try {
            http.newCall(request.build()).execute().use { it.code to it.body.string() }
        } catch (e: IOException) {
            // Never pass the original on: its message can hold the address, and that holds the token.
            throw TorBoxException("Can't reach TorBox. Check your connection.", 0)
        }
        val answer = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (answer == null || status !in 200..299 || (answer["success"] as? JsonPrimitive)?.booleanOrNull != true) {
            val error = answer?.text("error")
            throw TorBoxException(
                when {
                    error == "DAILY_BANDWIDTH_LIMIT_EXCEEDED" -> "You've reached TorBox's daily limit."
                    status == 429 -> "TorBox is getting too many requests. Try again in a minute."
                    else -> answer?.text("detail") ?: "TorBox isn't answering properly (error $status)."
                }, status, error,
            )
        }
        return answer["data"] ?: JsonNull
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.ifEmpty { null }
    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull

    private companion object { const val PAGE = 1000 }
}
