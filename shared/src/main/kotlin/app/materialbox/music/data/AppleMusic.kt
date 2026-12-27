package app.materialbox.music.data

import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Finds a song's or an album's page on Apple Music, to send to someone. The public catalogue knows each release's
 * barcode, and Apple's own lookup turns that into the exact page. No account or key is needed.
 */
class AppleMusic(private val http: OkHttpClient, private val catalogue: CoverSearch, private val base: String = "https://itunes.apple.com") {
    /** [exact] is false for a page of search results. */
    data class Link(val url: String, val exact: Boolean)

    private val found = ConcurrentHashMap<String, Link>()

    /** Throws when there's no connection. */
    suspend fun song(title: String, artist: String?, album: String?, durationMs: Long): Link = remembered("s/$artist/$title/$album/$durationMs", title, artist) {
        fun right(name: String, by: String, ms: Long) = Matching.key(name) == Matching.key(title) && Matching.versions(name) == Matching.versions(title) &&
            (artist == null || CoverSearch.same(by, artist)) && (durationMs <= 0 || ms <= 0 || abs(ms - durationMs) <= CLOSE_MS)
        fun pick(answers: List<JsonObject>) = answers.filter { it.text("wrapperType") == "track" && right(it.text("trackName").orEmpty(), it.text("artistName").orEmpty(), it.text("trackTimeMillis")?.toLongOrNull() ?: 0) }
            .minWithOrNull(compareBy({ it.text("trackExplicitness") == "cleaned" }, { !onAlbum(it.text("collectionName"), album) }))
            ?.let { t -> page(t.text("collectionId"), t.text("trackId")) }

        search(
            { catalogue.releasesWith(artist, title).filter { right(it.song, it.artist, it.durationMs) }.sortedBy { !onAlbum(it.album, album) }.map { it.albumId } },
            ::pick, "song", listOfNotNull(artist, title).joinToString(" "),
        )
    }

    suspend fun album(title: String, artist: String?, songs: Int): Link = remembered("a/$artist/$title/$songs", title, artist) {
        fun pick(answers: List<JsonObject>) = answers.filter { it.text("wrapperType") == "collection" && onAlbum(it.text("collectionName"), title) && (artist == null || CoverSearch.same(it.text("artistName").orEmpty(), artist)) }
            .minWithOrNull(compareBy({ it.text("collectionExplicitness") == "cleaned" }, { CoverSearch.plain(it.text("collectionName").orEmpty()) != CoverSearch.plain(title) }, { abs((it.text("trackCount")?.toIntOrNull() ?: 0) - songs) }))
            ?.let { page(it.text("collectionId"), null) }

        search(
            // The edition with the same name comes first, then the one with as many songs.
            { catalogue.albumsCalled(artist, title).filter { onAlbum(it.title, title) && (artist == null || CoverSearch.same(it.artist, artist)) }
                .sortedWith(compareBy({ CoverSearch.plain(it.title) != CoverSearch.plain(title) }, { abs(it.songs - songs) })).map { it.id } },
            ::pick, "album", listOfNotNull(artist, title).joinToString(" "),
        )
    }

    private suspend fun remembered(key: String, title: String, artist: String?, look: () -> String?): Link = found[key] ?: runInterruptible(Dispatchers.IO) {
        look()?.let { Link(it, true) } ?: Link("https://music.apple.com/search".toHttpUrl().newBuilder().addQueryParameter("term", listOfNotNull(artist, title).joinToString(" ")).build().toString(), false)
    }.also { if (it.exact) found[key] = it }

    /** By barcode first. Apple's search by name comes last, as it's sometimes too busy to answer. */
    private fun search(releases: () -> List<String>, pick: (List<JsonObject>) -> String?, kind: String, words: String): String? {
        var trouble: IOException? = null
        try {
            for (id in releases().distinct().take(TRIES)) {
                val barcode = catalogue.barcode(id) ?: continue
                pick(ask("lookup", "upc" to barcode, "entity" to "song"))?.let { return it }
            }
        } catch (e: IOException) { trouble = e } catch (e: IllegalArgumentException) { trouble = IOException("Not an answer", e) }
        return try { pick(ask("search", "term" to words, "media" to "music", "entity" to kind, "limit" to "25")) } catch (e: IOException) { if (trouble != null) throw e else null }
    }

    private fun ask(path: String, vararg with: Pair<String, String>): List<JsonObject> {
        val url = "$base/$path".toHttpUrl().newBuilder().apply { with.forEach { (k, v) -> addQueryParameter(k, v) }; country()?.let { addQueryParameter("country", it) } }.build()
        return http.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("Apple Music answered ${it.code}")
            runCatching { (Json.parseToJsonElement(it.body.string()).jsonObject["results"] as? JsonArray)?.filterIsInstance<JsonObject>() }.getOrNull().orEmpty()
        }
    }

    /** Without a country in it, so that Apple can pick the reader's own. */
    private fun page(album: String?, song: String?) = album?.let { "https://music.apple.com/album/$it" + (song?.let { s -> "?i=$s" } ?: "") }

    /** Any edition will do, but a live album or a new recording is another album. */
    private fun onAlbum(name: String?, wanted: String?) = wanted != null && name != null && sameTitle(name, wanted) && Matching.versions(name) == Matching.versions(wanted)
    private fun country() = Locale.getDefault().country.takeIf { it.length == 2 && it.all(Char::isLetter) }
    private fun JsonObject.text(key: String) = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private companion object {
        const val CLOSE_MS = 4_000L
        const val TRIES = 4
    }
}
