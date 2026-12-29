package app.materialbox.music.data

import app.materialbox.music.data.AddonJson.list
import app.materialbox.music.data.AddonJson.names
import app.materialbox.music.data.AddonJson.number
import app.materialbox.music.data.AddonJson.text
import app.materialbox.music.data.AddonJson.web
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** A named list an addon offers without a search. [type] is what's in it: album, playlist, artist or track. */
@Serializable
data class AddonList(val id: String, val type: String, val name: String)

/**
 * Addons in Sheem's format (docs.sheem.co, version 1). What sets them apart: a song can be asked for by
 * describing it, so an addon needs no search of its own. For those, songs are looked up on Deezer.
 *
 * Ids here begin with "=" for the addon's own songs, and with "?" for descriptions.
 */
internal class Sheem(private val catalogue: CoverSearch, private val address: (Addon, Array<out String>) -> HttpUrl.Builder, private val ask: (Addon, HttpUrl) -> Any?) {

    fun addon(m: JsonObject, key: String, name: String, link: String): Addon {
        if ((m.number("sheem") ?: 0.0) > VERSION) throw AddonException("\"$name\" is made for a newer version of this app.")
        val setUp = web(m.text("configure"))
        if ((m["needsConfig"] as? JsonPrimitive)?.contentOrNull == "true") throw AddonException("\"$name\" has to be set up first. Its page gives you a link of your own to paste here.", setUp = setUp)
        val can = m.names("resources").filter { it in KNOWN }.distinct()
        if ("stream" !in can && "lyrics" !in can) throw AddonException("\"$name\" offers neither songs nor lyrics.")
        val lists = if ("catalog" !in can) emptyList() else m.list("catalogs").mapNotNull { AddonList(it.text("id") ?: return@mapNotNull null, it.text("type")?.takeIf { t -> t in TYPES } ?: return@mapNotNull null, it.text("name")?.take(60) ?: return@mapNotNull null) }.distinctBy { it.id }.take(MAX_LISTS)
        return Addon(key, name, link, m.text("description")?.take(200), "stream" in can && lists.isNotEmpty(), sheem = true, can = can, lists = lists, setUp = setUp)
    }

    fun search(a: Addon, query: String): AddonPage {
        if (!a.plays) return AddonPage()
        if ("search" !in a.can) return lookUp { AddonPage(catalogue.listed(query).map { song(a, it) }, catalogue.listedAlbums(query).map { AddonAlbum(a.key, "album", "$DEEZER${it.id}", it.title, it.artist, null, it.cover) }) }
        val o = ask(a, address(a, arrayOf("search")).addQueryParameter("q", query).build()).asObject()
        return AddonPage(songs(a, o), cards(a, o.list("albums"), "album") + cards(a, o.list("playlists"), "playlist") + cards(a, o.list("artists"), "artist"))
    }

    /** Each of its lists as a row. One made of songs is a card that opens like a playlist. */
    fun browse(a: Addon): AddonPage {
        val (ofSongs, others) = a.lists.partition { it.type == "track" }
        var failed: AddonException? = null; var failures = 0
        val rows = others.take(MAX_ROWS).mapNotNull { l ->
            if (failures > 1) return@mapNotNull null
            try { DiscoverRow(l.name, cards(a, list(a, l.id, 0).list("items"), l.type)) } catch (e: AddonException) { failed = e; failures++; null }
        }.filter { it.albums.isNotEmpty() }
        failed?.let { if (rows.isEmpty() && ofSongs.isEmpty()) throw it }
        return AddonPage(albums = ofSongs.map { AddonAlbum(a.key, "catalog", it.id, it.name, a.name, null, null) }, rows = rows)
    }

    fun album(a: Addon, of: AddonAlbum, id: String): Album {
        if (of.id.startsWith(DEEZER)) {
            val all = lookUp { catalogue.listedOn(of.id.removePrefix(DEEZER), of.title) }
            return Album(id, of.title, of.artist, of.year, all.map { song(a, it).copy(albumId = id, disc = it.disc, track = it.track, coverUrl = of.coverUrl) }, coverUrl = of.coverUrl)
        }
        if (of.kind == "catalog") {
            val all = ArrayList<Song>()
            while (all.size < MAX_ITEMS) {
                val o = list(a, of.id, all.size); val more = songs(a, o); all += more
                if (more.isEmpty() || (o["more"] as? JsonPrimitive)?.contentOrNull != "true") break
            }
            return Album(id, of.title, of.artist, null, all.distinctBy { it.id }.mapIndexed { i, s -> s.copy(track = i + 1) }, coverUrl = of.coverUrl)
        }
        val o = ask(a, address(a, arrayOf(of.kind, of.id)).build()).asObject()
        val item = o["item"] as? JsonObject; val title = item?.text("title") ?: of.title; val cover = web(item?.text("cover")) ?: of.coverUrl
        return Album(id, title, item?.text("subtitle") ?: of.artist, of.year, songs(a, o).mapIndexed { i, s -> s.copy(albumId = id, album = title, track = i + 1, coverUrl = s.coverUrl ?: cover) }, coverUrl = cover)
    }

    fun artist(a: Addon, of: AddonAlbum): AddonPage {
        val o = ask(a, address(a, arrayOf("artist", of.id)).build()).asObject()
        return AddonPage(songs(a, o), cards(a, o.list("albums"), "album"))
    }

    /** Where the song can be played from, as the addon lists them: the best first. */
    fun streams(a: Addon, id: String): List<AddonStream> {
        val o = ask(a, about(a, "stream", id)).asObject()
        return o.list("streams").take(MAX_STREAMS).mapNotNull { s ->
            val format = s.text("format").orEmpty().lowercase()
            val what = listOf(format, s.text("bitrate"), s.text("bitDepth"), s.text("sampleRate"), s.text("atmos"), s.text("label")).joinToString("/") { it.orEmpty() }
            AddonStream(web(s.text("url")) ?: return@mapNotNull null, emptyMap(), s.number("expires")?.let { (it * 1000).toLong() } ?: Long.MAX_VALUE, what,
                lossless = format in LOSSLESS, kbps = s.number("bitrate")?.toInt()?.takeIf { it > 0 }?.let { if (it > 10_000) it / 1000 else it }, rare = format == "alac" || s.text("atmos") == "true", lossy = format in LOSSY)
        }.ifEmpty { throw AddonException("\"${a.name}\" doesn't have this song.", gone = true) }
    }

    /** The lyrics [a] has, as one more collection to ask. */
    fun lyrics(a: Addon) = object : LyricsCollection {
        override val name = a.name
        override suspend fun find(song: LyricsQuery): List<LyricsEntry> = kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
            val o = try { ask(a, about(a, "lyrics", describe(song.title, listOf(song.artist), song.album, Math.round(song.seconds)))) as? JsonObject } catch (e: AddonException) { if (e.gone) null else throw e }
            val text = o?.text("text") ?: return@runInterruptible emptyList()
            val timed = when (o.text("format")) { "ttml" -> Ttml.read(text); "lrc" -> Lyrics.timed(text); else -> null }?.copy(source = name)
            val plain = if (o.text("format") == "text") Lyrics.plain(text)?.copy(source = name) else null
            // It answered for this song, so that's what they're filed under.
            if (timed == null && plain == null) emptyList() else listOf(LyricsEntry(song.title, song.artist, song.album, Ttml.seconds(text) ?: song.seconds, timed, plain))
        }
        /** There's no way to ask by a few words. */
        override suspend fun search(query: String) = emptyList<LyricsEntry>()
    }

    private fun list(a: Addon, id: String, skip: Int) = ask(a, address(a, arrayOf("catalog", id)).addQueryParameter("skip", "$skip").build()).asObject()

    private fun about(a: Addon, what: String, id: String): HttpUrl = address(a, arrayOf(what)).apply {
        if (id.startsWith("?")) "https://song/$id".toHttpUrl().let { d -> repeat(d.querySize) { addQueryParameter(d.queryParameterName(it), d.queryParameterValue(it)) } }
        else addQueryParameter("id", id.removePrefix("="))
    }.build()

    private fun songs(a: Addon, o: JsonObject) = o.list("tracks").take(MAX_ITEMS).mapNotNull { t ->
        val album = t["album"] as? JsonObject
        val by = (t["artists"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.text("name") }.orEmpty()
        Song(
            Addons.songId(a, "=${t.text("id") ?: return@mapNotNull null}"), t.text("title")?.take(MAX_TITLE) ?: return@mapNotNull null, by.joinToString(", ").take(MAX_TITLE).ifEmpty { null }, "${Addons.PREFIX}${a.key}",
            album?.text("title").orEmpty().take(MAX_TITLE), null, null, "", 0, ((t.number("duration") ?: 0.0) * 1000).toLong().coerceIn(0, 86_400_000), web(t.text("cover")),
        )
    }.distinctBy { it.id }

    private fun cards(a: Addon, all: List<JsonObject>, kind: String) = all.take(MAX_ITEMS).mapNotNull { c ->
        AddonAlbum(a.key, kind, c.text("id") ?: return@mapNotNull null, c.text("title")?.take(MAX_TITLE) ?: return@mapNotNull null, c.text("subtitle")?.take(MAX_TITLE), null, web(c.text("cover")))
    }.distinctBy { it.id }

    private fun song(a: Addon, l: CoverSearch.Listed) = Song(
        Addons.songId(a, describe(l.title, listOf(l.artist), l.album, l.seconds, l.isrc, l.id, l.explicit)), l.title, l.artist, "${Addons.PREFIX}${a.key}", l.album, null, null, "", 0, l.seconds * 1000, l.cover,
    )

    private fun <T> lookUp(block: () -> T): T = try { block() } catch (e: java.io.InterruptedIOException) { throw e } catch (_: IOException) { throw AddonException("Songs can't be looked up on Deezer right now.") }
    private fun Any?.asObject() = this as? JsonObject ?: throw AddonException(Addons.ODD)

    companion object {
        const val VERSION = 1
        const val MAX_ANSWER = 3L * 1024 * 1024
        const val PATIENCE_S = 9L
        /** An album from Deezer's catalogue instead of the addon's own. */
        private const val DEEZER = "?deezer="
        internal val LOSSY = setOf("aac", "mp3", "m4a", "mp4", "mp4a", "ogg", "opus", "vorbis", "webm", "wma")
        internal val LOSSLESS = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "ape", "wv", "dsf", "dff", "pcm")
        private const val MAX_LISTS = 20
        private const val MAX_ROWS = 8
        private const val MAX_ITEMS = 500
        private const val MAX_STREAMS = 10
        private const val MAX_TITLE = 300
        private val KNOWN = setOf("stream", "lyrics", "catalog", "search")
        private val TYPES = setOf("album", "playlist", "artist", "track")

        /** The same song always gives the same text, because it's part of the song's id. */
        fun describe(title: String, artists: List<String>, album: String, seconds: Long, isrc: String? = null, deezer: String? = null, explicit: Boolean? = null): String =
            "?" + "https://song/".toHttpUrl().newBuilder().addQueryParameter("title", title.take(MAX_TITLE)).apply {
                artists.forEach { addQueryParameter("artist", it.take(MAX_TITLE)) }
                if (album.isNotEmpty()) addQueryParameter("album", album.take(MAX_TITLE))
                if (seconds > 0) addQueryParameter("duration", "$seconds")
                isrc?.let { addQueryParameter("isrc", it) }; deezer?.let { addQueryParameter("deezer", it) }
                explicit?.let { addQueryParameter("explicit", if (it) "1" else "0") }
            }.build().encodedQuery

        /** Finds the addon's link in an "Add to Sheem" link. */
        fun behind(link: HttpUrl): HttpUrl? = if (link.host == "music.sheem.co" && link.pathSegments.first() == "addons") link.queryParameter("add")?.let { runCatching { it.toHttpUrl() }.getOrNull() } else null
    }
}
