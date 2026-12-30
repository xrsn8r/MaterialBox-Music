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
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** [error] is TorBox's own name for the problem, such as BAD_TOKEN. The message is fit to show. */
class TorBoxException(message: String, val status: Int, val error: String? = null) : IOException(message) {
}

data class SignInCode(val deviceCode: String, val code: String, val page: String, val everySeconds: Int, val expiresInSeconds: Int)

/** The parts of TorBox's API the app uses: signing in, listing files, adding to them and getting a link to one. */
class TorBox(
    private val http: OkHttpClient,
    private val base: String = "https://api.torbox.app/v1/api",
    private val token: () -> String?,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun odd() = TorBoxException("TorBox sent an answer this app doesn't understand. Try again.", 200)

    suspend fun startSignIn(): SignInCode {
        val d = io { call(url("user/auth/device/start") { addQueryParameter("app", "MaterialBoxMusic") }) }.jsonObject
        return SignInCode(
            d.text("device_code") ?: throw odd(), d.text("code") ?: throw odd(), d.text("verification_url_complete") ?: d.text("verification_url") ?: throw odd(),
            (d["interval"] as? JsonPrimitive)?.intOrNull?.coerceIn(2, 30) ?: 5,
            (d["expires_in"] as? JsonPrimitive)?.intOrNull ?: 600,
        )
    }

    /** The account's token once the code was entered; null while it hasn't been. */
    suspend fun finishSignIn(code: SignInCode): String? = try {
        io { call(url("user/auth/device/token"), buildJsonObject { put("device_code", code.deviceCode) }.toString().toRequestBody("application/json".toMediaType())) }.jsonObject.text("access_token")
    } catch (e: TorBoxException) {
        if (e.error == "DEVICE_CODE_NOT_USED") null else throw e
    }

    /** What's in the account: finished downloads with their files, and those TorBox is still fetching. */
    class Listing(val done: List<Download>, val arriving: List<Arriving>)

    /** [fresh] skips TorBox's own copy of the list, which can be minutes old. */
    suspend fun list(fresh: Boolean = false): Listing {
        val all = LinkedHashMap<String, Download>()
        val arriving = LinkedHashMap<String, Arriving>()
        var offset = 0
        while (true) {
            val page = io {
                call(url("downloads/mylist") {
                    addQueryParameter("files", "true"); addQueryParameter("offset", "$offset"); addQueryParameter("limit", "$PAGE")
                    if (fresh) addQueryParameter("bypass_cache", "true")
                }, auth = true)
            } as? JsonArray ?: break
            page.filterIsInstance<JsonObject>().forEach { d ->
                val done = download(d)
                if (done != null) all["${done.type}:${done.id}"] = done else arriving(d)?.let { arriving[it.id] = it }
            }
            if (page.size < PAGE) break
            offset += PAGE
        }
        return Listing(all.values.toList(), arriving.values.toList())
    }

    private fun arriving(d: JsonObject): Arriving? {
        val id = "${d.text("download_type") ?: return null}:${d.long("id") ?: return null}"
        val state = d.text("download_state").orEmpty().lowercase()
        val problem = when {
            "fail" in state || "error" in state -> "TorBox couldn't fetch this"
            "stalled" in state -> "Waiting for someone to share it"
            else -> null
        }
        return Arriving(id, d.text("name").orEmpty(), (d["progress"] as? JsonPrimitive)?.doubleOrNull?.toFloat()?.takeIf { it > 0 }, problem)
    }

    /**
     * Has TorBox fetch something. Returns the new download as "type:id", or null when TorBox put it
     * in its queue, where it doesn't have one yet.
     */
    suspend fun add(what: Addition): String? = io {
        when (what) {
            is Addition.Web -> {
                if (what.url.substringBefore('?').endsWith(".torrent", ignoreCase = true)) return@io createTorrent { torrentFile(fetchTorrent(what.url)) }
                val form = FormBody.Builder().add("link", what.url).build()
                (call(url("webdl/createwebdownload"), form, auth = true) as? JsonObject)?.long("webdownload_id")?.let { "webdl:$it" }
            }
            is Addition.Magnet -> createTorrent { addFormDataPart("magnet", what.link) }
            is Addition.Torrent -> createTorrent { torrentFile(what.bytes) }
        }
    }

    /** Whether TorBox already has this torrent, so adding it takes no time. */
    suspend fun isReady(what: Addition): Boolean {
        val hash = what.hash ?: return false
        val found = io { call(url("torrents/checkcached") { addQueryParameter("hash", hash); addQueryParameter("format", "list") }, auth = true) }
        return (found as? JsonArray)?.isNotEmpty() == true
    }

    private fun MultipartBody.Builder.torrentFile(bytes: ByteArray) = addFormDataPart("file", "album.torrent", bytes.toRequestBody("application/x-bittorrent".toMediaType()))

    private fun createTorrent(content: MultipartBody.Builder.() -> Unit): String? {
        // TorBox zips torrents of a hundred files or more unless told not to, and songs in a zip can't be played.
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("allow_zip", "false").apply(content).build()
        return (call(url("torrents/createtorrent"), form, auth = true) as? JsonObject)?.long("torrent_id")?.let { "torrent:$it" }
    }

    private fun fetchTorrent(link: String): ByteArray {
        val bytes = try {
            http.newCall(Request.Builder().url(link).build()).execute().use { a -> if (a.isSuccessful && a.body.contentLength() <= Addition.MAX_TORRENT) a.body.bytes() else null }
        } catch (e: IOException) { null } catch (e: IllegalArgumentException) { null }
        return bytes?.takeIf(Addition::isTorrent) ?: throw TorBoxException("That link doesn't lead to a torrent file.", 0)
    }

    /** Puts a download into the Airlock, or takes it [out]. Only that is sent, unless its name and tags are to be put back. */
    suspend fun airlock(d: Download, restore: Boolean = false, out: Boolean = false) {
        val (path, id) = when (d.type) {
            "usenet" -> "usenet/editusenetdownload" to "usenet_download_id"
            "webdl" -> "webdl/editwebdownload" to "webdl_id"
            else -> "torrents/edittorrent" to "torrent_id"
        }
        val body = buildJsonObject {
            put(id, d.id); put("airlocked", !out)
            if (restore) { put("name", d.name); put("tags", JsonArray(d.tags.map(::JsonPrimitive))) }
        }
        io { call(url(path), body.toString().toRequestBody("application/json".toMediaType()), auth = true, put = true) }
    }

    /** Deletes one download from the account for good. */
    suspend fun delete(type: String, id: Long) {
        val (path, field) = when (type) {
            "usenet" -> "usenet/controlusenetdownload" to "usenet_id"
            "webdl" -> "webdl/controlwebdownload" to "webdl_id"
            "torrent" -> "torrents/controltorrent" to "torrent_id"
            else -> throw TorBoxException("This can't be removed.", 0)
        }
        // Never "all": that would empty the account.
        val body = buildJsonObject { put(field, id); put("operation", "delete"); put("all", false) }
        io { call(url(path), body.toString().toRequestBody("application/json".toMediaType()), auth = true) }
    }

    private fun download(d: JsonObject): Download? {
        fun flag(key: String) = (d[key] as? JsonPrimitive)?.booleanOrNull == true
        val done = flag("cached") || flag("download_finished") || ((d["progress"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) >= 1.0
        val files = d["files"] as? JsonArray ?: return null
        if (!done) return null
        return Download(
            d.text("download_type") ?: return null, d.long("id") ?: return null, d.text("name").orEmpty(), d.text("created_at").orEmpty(),
            files.mapNotNull { f -> (f as? JsonObject)?.let { RemoteFile(it.long("id") ?: return@mapNotNull null, it.text("name") ?: it.text("short_name") ?: return@mapNotNull null, it.long("size") ?: 0) } },
            flag("airlocked"), (d["tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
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
    private fun call(url: HttpUrl, body: RequestBody? = null, auth: Boolean = false, put: Boolean = false): JsonElement {
        val request = Request.Builder().url(url)
        if (auth) request.header("Authorization", "Bearer ${token() ?: throw TorBoxException("Sign in to TorBox first", 401)}")
        if (body != null) { if (put) request.put(body) else request.post(body) }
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
                    error == "AIRLOCK_LIMIT_REACHED" -> "Your Airlock is full."
                    error == "UPGRADE_REQUIRED" && put -> "The Airlock needs a paid TorBox plan."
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
