package app.materialbox.music.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class SpotifyException(message: String) : IOException(message)

/** A song as a Spotify playlist names it. */
data class Listed(val track: String, val title: String, val artists: List<String>, val durationMs: Long)

/** [total] is how many songs the playlist really has: Spotify only lists the first hundred. */
class SpotifyList(val id: String, val name: String, val cover: String?, val songs: List<Listed>, val total: Int)

/**
 * Reads public playlists from the page Spotify offers for showing them on other websites. That needs
 * no account and no key. Only names and lengths are read; the music itself never comes from Spotify.
 */
class Spotify(private val http: OkHttpClient, private val base: String = "https://open.spotify.com") {
    suspend fun read(link: String): SpotifyList = runInterruptible(Dispatchers.IO) {
        val at = LINK.find(link) ?: SHORT.find(link)?.let { LINK.find(follow(it.value)) } ?: throw SpotifyException("That isn't a link to a Spotify playlist.")
        val (kind, id) = at.destructured
        if (kind != "playlist") throw SpotifyException("Only playlist links work here, and this one is ${if (kind == "album" || kind == "artist") "an" else "a"} $kind.")
        val page = get("$base/embed/playlist/$id") ?: throw SpotifyException(HIDDEN)
        val props = runCatching { Json.parseToJsonElement(DATA.find(page)!!.groupValues[1]).at("props", "pageProps") }.getOrNull() ?: throw SpotifyException(ODD)
        if ((props["status"] as? JsonPrimitive)?.longOrNull == 404L) throw SpotifyException(HIDDEN)
        val list = props.at("state", "data", "entity") ?: throw SpotifyException(ODD)
        val songs = (list["trackList"] as? JsonArray ?: throw SpotifyException(ODD)).filterIsInstance<JsonObject>().mapNotNull { t ->
            if ((t.text("entityType") ?: "track") != "track") return@mapNotNull null
            // A comma inside one artist's name is followed by an ordinary space, one between artists isn't.
            val artists = t.text("subtitle").orEmpty().split(",\u00a0").map { it.replace('\u00a0', ' ').trim() }.filter { it.isNotEmpty() }
            Listed(t.text("uri")?.substringAfter("spotify:") ?: return@mapNotNull null, t.text("title") ?: return@mapNotNull null, artists, (t["duration"] as? JsonPrimitive)?.longOrNull ?: 0)
        }.distinctBy { it.track }
        if (songs.isEmpty()) throw SpotifyException("There are no songs in this playlist.")
        val total = if (songs.size < MOST) null else runCatching { get("$base/playlist/$id")?.let { COUNT.find(it) }?.groupValues?.get(1)?.toInt() }.getOrNull()
        val cover = (list.at("coverArt")?.get("sources") as? JsonArray)?.firstNotNullOfOrNull { (it as? JsonObject)?.text("url") }?.takeIf { it.startsWith("https://") }
        SpotifyList(id, list.text("name") ?: "Spotify playlist", cover, songs, maxOf(total ?: 0, songs.size))
    }

    /** Where a short link leads. Its page either sends you on, or has the real link in it. */
    private fun follow(short: String): String = ask(short) { "${it.request.url}\n${it.peekBody(MAX).string()}" } ?: ""
    private fun get(url: String): String? = ask(url) { it.peekBody(MAX).string() }

    private fun <T> ask(url: String, read: (okhttp3.Response) -> T): T? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { a ->
            when {
                a.code == 404 -> null
                a.code == 429 -> throw SpotifyException("Spotify is getting too many requests. Try again in a minute.")
                !a.isSuccessful -> throw SpotifyException("Spotify isn't answering right now (error ${a.code}).")
                else -> read(a)
            }
        }
    } catch (e: SpotifyException) { throw e } catch (_: IOException) { throw SpotifyException("Can't reach Spotify.") }

    companion object {
        private val LINK = Regex("""(?:open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(?:user/[^/\s]+/)?|spotify:)(playlist|album|track|artist|episode|show)[/:]([A-Za-z0-9]{22})""")
        private val SHORT = Regex("""https://(?:spotify\.link|spotify\.app\.link|spoti\.fi)/\S+""")
        private val DATA = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        private val COUNT = Regex("""music:song_count" content="(\d+)"""")
        private const val MOST = 100
        private const val MAX = 4L * 1024 * 1024
        private const val HIDDEN = "Spotify doesn't show this playlist to others. If it's yours, make it public in Spotify and try again."
        private const val ODD = "Spotify sent a page this app doesn't understand."

        /** Whether some pasted or shared text is about Spotify, so it isn't mistaken for something to download. */
        fun isLink(text: String) = LINK.containsMatchIn(text) || SHORT.containsMatchIn(text)

        private fun kotlinx.serialization.json.JsonElement.at(vararg path: String): JsonObject? = path.fold(this as? JsonObject) { o, key -> o?.get(key) as? JsonObject }
        private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    }
}
