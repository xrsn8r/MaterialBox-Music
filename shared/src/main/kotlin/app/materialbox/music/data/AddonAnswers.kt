package app.materialbox.music.data

import app.materialbox.music.data.AddonJson.list
import app.materialbox.music.data.AddonJson.number
import app.materialbox.music.data.AddonJson.picture
import app.materialbox.music.data.AddonJson.text
import app.materialbox.music.data.AddonJson.web
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Asks addons, and reads what those in the format of BeatBoss and Eclipse Music say. [Sheem] reads the other format.
 * Everything here blocks.
 */
internal class AddonAnswers(private val http: OkHttpClient, private val now: () -> Long) {
    private val quick = http.newBuilder().callTimeout(Sheem.PATIENCE_S, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    fun file(addon: Addon, id: String, quality: String?, by: OkHttpClient = http): AddonStream {
        val s = askNow(address(addon, "stream", Addons.unpack(id)).apply { if (quality != null) addQueryParameter("quality", quality) }.build(), client = by) as? JsonObject ?: throw AddonException(Addons.ODD)
        val url = web(s.text("url")) ?: throw AddonException("\"${addon.name}\" doesn't have this song right now.", gone = true)
        if (s.text("decryptionKey", "decryption_key") != null) throw AddonException("This song is copy-protected.")
        if (s.text("manifest").let { it != null && it != "none" }) throw AddonException("\"${addon.name}\" sent a kind of stream this app can't play.")
        val headers = (s["headers"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
            .filter { (k, v) -> k.isNotEmpty() && k.all { it in '!'..'~' && it != ':' } && v.all { it in ' '..'~' } }.toMap()
        // Seconds or milliseconds: both are around.
        val ends = s.number("expiresAt")?.toLong()?.let { if (it < 100_000_000_000L) it * 1000 else it }
        val codec = (s.text("codec") ?: s.text("format"))?.lowercase().orEmpty(); val said = s.text("quality")
        val which = listOfNotNull(codec.ifEmpty { null }, said).joinToString("/")
        return AddonStream(url, headers, minOf(ends?.minus(60_000) ?: Long.MAX_VALUE, now() + Addons.GOOD_FOR_MS), Addons.ASKED + quality.orEmpty() + if (which.isEmpty()) "" else "#$which",
            codec in Sheem.LOSSLESS, said?.let(KBPS::find)?.groupValues?.get(1)?.toIntOrNull(), lossy = codec in Sheem.LOSSY)
    }

    fun options(manifest: JsonObject): List<AddonOption> = manifest.list("settings").firstOrNull { it.text("key") == "quality" }?.let { s ->
        (s["options"] as? JsonArray)?.mapNotNull { o -> if (o is JsonObject) o.text("value")?.let { AddonOption(it, o.text("label").orEmpty()) } else (o as? JsonPrimitive)?.contentOrNull?.let { AddonOption(it) } }
    }.orEmpty().take(20)

    /** The addon's address with [path] in place of "manifest.json". A key after the question mark stays. */
    fun address(addon: Addon, vararg path: String): HttpUrl.Builder {
        val m = addon.manifest.toHttpUrlOrNull() ?: throw AddonException(Addons.ODD)
        return m.newBuilder().removePathSegment(m.pathSize - 1).apply { path.forEach(::addPathSegment) }
    }

    fun page(addon: Addon, answer: Any?): AddonPage {
        val a = answer as? JsonObject ?: throw AddonException(Addons.ODD)
        fun albums(field: String, kind: String) = a.list(field).mapNotNull { o ->
            AddonAlbum(addon.key, kind, o.text("id") ?: return@mapNotNull null, o.text("title", "name") ?: return@mapNotNull null, o.text("artist", "creator"), o.text("year", "releaseDate")?.take(4)?.toIntOrNull(), o.picture())
        }
        return AddonPage(
            a.list("tracks").mapNotNull { song(addon, it, "${Addons.PREFIX}${addon.key}", it.text("album").orEmpty(), it.picture(), null) }.distinctBy { it.id }.take(MAX_FOUND),
            (albums("albums", "album") + albums("playlists", "playlist")).distinctBy { it.kind to it.id }.take(MAX_FOUND),
        )
    }

    fun song(addon: Addon, t: JsonObject, albumId: String, album: String, cover: String?, track: Int?): Song? {
        val id = t.text("id") ?: return null
        return Song(
            "${Addons.PREFIX}${addon.key}:${Addons.pack(id)}", t.text("title", "name") ?: return null, t.text("artist"), albumId, t.text("album") ?: album, null, track,
            t.text("format")?.uppercase().orEmpty(), 0, ((t.number("duration") ?: 0.0) * 1000).toLong().coerceIn(0, 86_400_000), t.picture() ?: cover, web(t.text("streamURL", "streamUrl")),
        )
    }

    /** Errors never include the address: it can hold the addon's key. */
    fun askNow(url: HttpUrl, by: Addon? = null, client: OkHttpClient = if (by == null) http else quick): Any? {
        val text = try {
            client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { a ->
                if (a.code == 404) throw AddonException("The addon at ${url.host} doesn't have this.", gone = true, code = 404)
                if (by != null && (a.code == 401 || a.code == 403)) throw AddonException("The login in the link of \"${by.name}\" doesn't work any more. Set it up again and add the new link.", broken = true)
                if (a.code == 429) throw AddonException("The addon at ${url.host} is getting too many requests. Try again in a minute.", broken = by != null)
                if (!a.isSuccessful) throw AddonException("The addon at ${url.host} isn't working right now (error ${a.code}).", broken = by != null, code = a.code)
                val source = a.body.source()
                if (source.request((if (by == null) MAX_ANSWER else Sheem.MAX_ANSWER) + 1)) throw AddonException(Addons.ODD)
                source.readUtf8()
            }
        } catch (e: AddonException) { throw e } catch (e: IOException) {
            if (Addons.cancelled(e)) throw e
            if (e is InterruptedIOException) throw AddonException("The addon at ${url.host} takes too long to answer.", broken = false, slow = true)
            throw AddonException("Can't reach the addon at ${url.host}.", broken = by != null)
        }
        return runCatching { json.parseToJsonElement(text) }.getOrNull()
    }

    private companion object {
        private val KBPS = Regex("""(\d{2,4})\s*k""", RegexOption.IGNORE_CASE)
        private const val MAX_ANSWER = 4L * 1024 * 1024
        private const val MAX_FOUND = 100
    }
}
