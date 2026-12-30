package app.materialbox.music.data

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
import java.io.IOException

/** Finds covers for music that came without one, by artist and title, in Deezer's public catalogue. */
class CoverSearch(private val http: OkHttpClient, private val base: String = "https://api.deezer.com") {

    /** The picture, or null when there's no close match. A wrong cover is worse than none. Throws when it can't be reached. */
    suspend fun find(artist: String, title: String, single: Boolean): ByteArray? = runInterruptible(Dispatchers.IO) {
        val name = core(title)
        val (path, field) = if (single) "search" to "track" else "search/album" to "album"
        val queries = listOf("""artist:"${quoted(artist)}" $field:"${quoted(name)}"""", "$artist $name") + listOfNotNull(mainArtist(artist).takeIf { it != artist }?.let { "$it $name" })
        val url = queries.firstNotNullOfOrNull { q -> results(path, q).firstNotNullOfOrNull { match(it, artist, name) } } ?: return@runInterruptible null
        get(url).use { it.body.bytes() }
    }

    /** A picture to choose from: small to look at, and large to keep. */
    class Picture(val title: String, val artist: String, val small: String, val large: String)

    /** Covers that could be meant. It's you who picks one, so they don't have to match closely. */
    suspend fun pictures(artist: String, title: String, single: Boolean): List<Picture> = runInterruptible(Dispatchers.IO) {
        results(if (single) "search" else "search/album", "$artist ${core(title)}".trim(), 24).mapNotNull { r ->
            val album = r["album"] as? JsonObject ?: r
            Picture(album.text("title").orEmpty(), (r["artist"] as? JsonObject)?.text("name").orEmpty(), album.cover("cover_medium") ?: return@mapNotNull null, album.cover("cover_xl") ?: album.cover("cover_big") ?: return@mapNotNull null)
        }.distinctBy { it.large }
    }

    /** Full albums whose name has these words in it, with everything that's in their name. */
    suspend fun albumsNamed(query: String): List<Release> = runInterruptible(Dispatchers.IO) {
        results("search/album", query, 50).mapNotNull { a ->
            // Singles by people covering the theme are called the same.
            Release(a.text("title") ?: return@mapNotNull null, (a["artist"] as? JsonObject)?.text("name") ?: return@mapNotNull null, a.text("record_type") == "album" && (a.text("nb_tracks")?.toIntOrNull() ?: 0) > 4, null, a.cover("cover_big"))
        }
    }

    suspend fun picture(address: String): ByteArray = runInterruptible(Dispatchers.IO) { get(address).use { it.body.bytes() } }

    /** A song as it's in the catalogue. */
    class Listed(val id: String, val title: String, val artist: String, val album: String, val seconds: Long, val isrc: String?, val explicit: Boolean, val cover: String?, val disc: Int?, val track: Int?)
    class ListedAlbum(val id: String, val title: String, val artist: String, val cover: String?)

    /** These three block. */
    fun listed(query: String): List<Listed> = results("search", query, 40).mapNotNull { it.listed(null) }.distinctBy { plain(it.title) + "/" + plain(it.artist) + "/" + it.isrc }
    fun listedAlbums(query: String): List<ListedAlbum> = results("search/album", query, 25).mapNotNull { a ->
        ListedAlbum(a.text("id") ?: return@mapNotNull null, a.text("title") ?: return@mapNotNull null, (a["artist"] as? JsonObject)?.text("name") ?: return@mapNotNull null, a.cover("cover_big"))
    }
    fun listedOn(album: String, title: String): List<Listed> = results("album/$album/tracks", null, 500).mapNotNull { it.listed(title) }

    private fun JsonObject.listed(on: String?): Listed? {
        val album = this["album"] as? JsonObject
        return Listed(
            text("id") ?: return null, text("title") ?: return null, (this["artist"] as? JsonObject)?.text("name") ?: return null, on ?: album?.text("title").orEmpty(), text("duration")?.toLongOrNull() ?: 0,
            text("isrc")?.ifEmpty { null }, text("explicit_lyrics") == "true", album?.cover("cover_big"), text("disk_number")?.toIntOrNull(), text("track_position")?.toIntOrNull(),
        )
    }

    class OnRelease(val song: String, val artist: String, val album: String, val albumId: String, val durationMs: Long)
    class Called(val id: String, val title: String, val artist: String, val songs: Int)

    /** These three block. The releases a song could be on, those that could be an album, and a release's barcode. */
    fun releasesWith(artist: String?, title: String): List<OnRelease> = results("search", listOfNotNull(artist?.let(::mainArtist), core(title)).joinToString(" "), 25).mapNotNull { t ->
        val album = t["album"] as? JsonObject
        OnRelease(t.text("title") ?: return@mapNotNull null, (t["artist"] as? JsonObject)?.text("name").orEmpty(), album?.text("title").orEmpty(), album?.text("id") ?: return@mapNotNull null, (t.text("duration")?.toLongOrNull() ?: 0) * 1000)
    }
    fun albumsCalled(artist: String?, title: String): List<Called> = results("search/album", listOfNotNull(artist?.let(::mainArtist), core(title)).joinToString(" "), 25).mapNotNull { a ->
        Called(a.text("id") ?: return@mapNotNull null, a.text("title") ?: return@mapNotNull null, (a["artist"] as? JsonObject)?.text("name").orEmpty(), a.text("nb_tracks")?.toIntOrNull() ?: 0)
    }
    fun barcode(album: String): String? = Json.parseToJsonElement(get("$base/album/$album").use { it.body.string() }).jsonObject.text("upc")?.ifEmpty { null }

    class Edition(val id: String, val songs: Int)
    /** The album in each form it came out in. */
    suspend fun editions(artist: String, title: String): List<Edition> = runInterruptible(Dispatchers.IO) {
        results("search/album", """artist:"${quoted(artist)}" album:"${quoted(core(title))}"""", 50).mapNotNull { a ->
            if (!same((a["artist"] as? JsonObject)?.text("name").orEmpty(), artist) || !sameTitle(a.text("title").orEmpty(), title)) return@mapNotNull null
            Edition(a.text("id") ?: return@mapNotNull null, a.text("nb_tracks")?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null)
        }
    }
    suspend fun songsOf(edition: String): List<String> = runInterruptible(Dispatchers.IO) { results("album/$edition/tracks", null, 500).mapNotNull { it.text("title") } }

    /** The albums a song is on, by its artist and title. Which is which can be the wrong way round in a file name, so both are tried. */
    suspend fun albumsOf(artist: String, title: String): List<Tags> = runInterruptible(Dispatchers.IO) {
        listOf(artist to title, title to artist).firstNotNullOfOrNull { (by, name) ->
            fun List<JsonObject>.fitting() = mapNotNull { t ->
                val found = (t["artist"] as? JsonObject)?.text("name")?.takeIf { same(it, by) } ?: return@mapNotNull null
                val called = t.text("title")?.takeIf { sameTitle(it, name) } ?: return@mapNotNull null
                Tags(called, found, (t["album"] as? JsonObject)?.text("title") ?: return@mapNotNull null, found, durationMs = (t.text("duration")?.toLongOrNull() ?: 0) * 1000, guessed = true)
            }.ifEmpty { null }
            results("search", """artist:"${quoted(by)}" track:"${quoted(core(name))}"""").fitting() ?: results("search", "$by ${core(name)}").fitting()
        }.orEmpty()
    }

    /** Artists that people who play [artist] play too. */
    suspend fun similar(artist: String): List<String> = runInterruptible(Dispatchers.IO) {
        val id = results("search/artist", artist).firstOrNull { same(it.text("name").orEmpty(), artist) }?.text("id") ?: return@runInterruptible emptyList()
        results("artist/$id/related", null).mapNotNull { it.text("name") }
    }

    class ArtistHit(val id: String, val name: String, val photo: String?)

    /** Everyone called exactly this, the best known first. */
    suspend fun artists(name: String): List<ArtistHit> = runInterruptible(Dispatchers.IO) {
        results("search/artist", name).filter { plain(it.text("name").orEmpty()).removePrefix("the") == plain(name).removePrefix("the") && plain(name).isNotEmpty() }
            .sortedByDescending { it.text("nb_fan")?.toLongOrNull() ?: 0 }.mapNotNull { ArtistHit(it.text("id") ?: return@mapNotNull null, it.text("name")!!, it.photo()) }
    }

    /** The newest first, each once even when it came out several times. */
    suspend fun releases(of: ArtistHit): List<Release> = runInterruptible(Dispatchers.IO) {
        results("artist/${of.id}/albums", null, 500).mapNotNull { a ->
            val date = a.text("release_date").orEmpty()
            date to Release(core(a.text("title") ?: return@mapNotNull null), of.name, a.text("record_type").let { it != "single" && it != "ep" }, date.take(4).toIntOrNull()?.takeIf { it > 1000 }, a.cover("cover_big"), date.takeIf { it.take(4) > "1000" })
        }.groupBy { (_, r) -> plain(r.title) to r.full }.values.map { same -> same.minBy { it.first } }.sortedByDescending { it.first }.map { it.second }
    }

    suspend fun top(of: ArtistHit): List<TopSong> = runInterruptible(Dispatchers.IO) {
        results("artist/${of.id}/top", null).mapNotNull { t ->
            val album = t["album"] as? JsonObject
            TopSong(t.text("title") ?: return@mapNotNull null, of.name, album?.text("title").orEmpty(), (t.text("duration")?.toLongOrNull() ?: 0) * 1000, album?.cover("cover_medium"))
        }.distinctBy { plain(core(it.title)) }
    }

    suspend fun related(to: ArtistHit): List<OtherArtist> = runInterruptible(Dispatchers.IO) {
        results("artist/${to.id}/related", null, 12).mapNotNull { a -> OtherArtist(a.text("name") ?: return@mapNotNull null, a.photo("picture_medium")) }
    }

    /** A mix of songs by [artist] and by others who go with them, different every time. */
    suspend fun mix(artist: String): List<TopSong> {
        val hit = artists(artist).firstOrNull() ?: mainArtist(artist).takeIf { it != artist }?.let { artists(it).firstOrNull() } ?: return emptyList()
        return runInterruptible(Dispatchers.IO) {
            results("artist/${hit.id}/radio", null, 40).mapNotNull { t ->
                TopSong(t.text("title") ?: return@mapNotNull null, (t["artist"] as? JsonObject)?.text("name") ?: return@mapNotNull null, (t["album"] as? JsonObject)?.text("title").orEmpty(), (t.text("duration")?.toLongOrNull() ?: 0) * 1000, null)
            }
        }
    }

    /** Without a picture of its own, the address leads to a grey stand-in. */
    private fun JsonObject.photo(size: String = "picture_xl") = text(size)?.takeIf { "/artist//" !in it }
    private fun JsonObject.cover(size: String) = if (text("md5_image").isNullOrEmpty()) null else text(size)

    private fun results(path: String, query: String?, limit: Int = 10): List<JsonObject> {
        val url = "$base/$path".toHttpUrl().newBuilder().apply { if (query != null) addQueryParameter("q", query) }.addQueryParameter("limit", "$limit").build()
        val answer = Json.parseToJsonElement(get(url.toString()).use { it.body.string() }).jsonObject
        if ("error" in answer) throw IOException("The cover search is busy")
        return (answer["data"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    }

    private fun match(found: JsonObject, artist: String, title: String): String? {
        val by = (found["artist"] as? JsonObject)?.text("name") ?: return null
        if (!(same(by, artist) || same(by, mainArtist(artist))) || plain(core(found.text("title") ?: return null)) != plain(title)) return null
        val album = found["album"] as? JsonObject ?: found
        // Without a picture of its own, the address leads to a grey stand-in.
        if (album.text("md5_image").isNullOrEmpty()) return null
        return album.text("cover_xl") ?: album.text("cover_big")
    }

    private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().also {
        if (!it.isSuccessful) { it.close(); throw IOException("The cover search answered ${it.code}") }
    }

    private fun JsonObject.text(key: String) = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    companion object {
        private val EXTRA = Regex("""\s*[(\[][^)\]]*(?:remaster|deluxe|edition|expanded|anniversary|bonus|version|feat|ft\.|explicit|mono|stereo|vinyl|flac|reissue)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
        private val TAIL = Regex("""\s+-\s+(?:\d{4}\s+)?(?:remaster(?:ed)?|deluxe|single|ep)\b.*$""", RegexOption.IGNORE_CASE)
        private val MARKS = Regex("\\p{Mn}+")

        /** The title without "(Deluxe Edition)", "- 2011 Remaster" and the like. */
        fun core(title: String) = title.replace(EXTRA, "").replace(TAIL, "").trim().ifEmpty { title }
        fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace("&", "and").filter(Char::isLetterOrDigit)

        internal fun same(a: String, b: String): Boolean {
            val x = plain(a).removePrefix("the"); val y = plain(b).removePrefix("the")
            if (x.isEmpty() || y.isEmpty()) return a.trim().equals(b.trim(), ignoreCase = true)
            // "Ivy Lane feat. Saltwind" is still Ivy Lane.
            return x == y || (minOf(x.length, y.length) >= 4 && (x.startsWith(y) || y.startsWith(x)))
        }

        private fun quoted(s: String) = s.replace('"', ' ')
    }
}
