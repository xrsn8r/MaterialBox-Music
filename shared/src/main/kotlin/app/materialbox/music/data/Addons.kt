package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import app.materialbox.music.data.AddonJson.list
import app.materialbox.music.data.AddonJson.names
import app.materialbox.music.data.AddonJson.number
import app.materialbox.music.data.AddonJson.picture
import app.materialbox.music.data.AddonJson.text
import app.materialbox.music.data.AddonJson.web
import app.materialbox.music.player.Links
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** A music source on the web that you added by its link. The link can hold a private key, so only [host] is ever shown. */
@Serializable
data class Addon(
    val key: String, val name: String, val manifest: String, val description: String? = null, val browsable: Boolean = false, val on: Boolean = true,
    /** It speaks Sheem's format, which says what it [can] do and which [lists] it has. */
    val sheem: Boolean = false, val can: List<String> = emptyList(), val lists: List<AddonList> = emptyList(), /** Its page for changing settings. */ val setUp: String? = null,
    /** Only in the older format: the qualities it can be asked for, or null when that isn't known yet. */ val qualities: List<AddonOption>? = null,
    /** Where it stands in your order. Null until you change that. */ val place: Int? = null,
) {
    /** Some addons only have lyrics. */
    val plays get() = !sheem || "stream" in can
    val sings get() = sheem && "lyrics" in can
    val host: String get() = manifest.toHttpUrlOrNull()?.host.orEmpty()
}

@Serializable data class AddonOption(val value: String, val label: String = "")

/** [gone]: the addon answered, and it doesn't have the song. [broken]: it can't answer now, but another one may. [setUp]: where it's set up first. [slow]: it was given up on before it answered. */
class AddonException(message: String, val gone: Boolean = false, val broken: Boolean = false, val setUp: String? = null, val code: Int = 0, val slow: Boolean = false) : IOException(message)

/** What an addon found, or what's in one of its albums. */
data class AddonPage(val songs: List<Song> = emptyList(), val albums: List<AddonAlbum> = emptyList(), /** Its lists by name, only when browsing. */ val rows: List<DiscoverRow> = emptyList()) {
    val isEmpty get() = songs.isEmpty() && albums.isEmpty()
}

/** An album or playlist whose songs still have to be asked for. */
@Serializable
data class AddonAlbum(val addon: String, val kind: String, val id: String, val title: String, val artist: String?, val year: Int?, val coverUrl: String?)

/** Where an addon's song can be played from just now. */
class AddonStream(
    val url: String, val headers: Map<String, String>, val until: Long, /** Tells versions of a song apart: format, quality and so on. */ val what: String = "",
    val lossless: Boolean = false, val kbps: Int? = null, val rare: Boolean = false, /** Surely not lossless. When nobody says, neither of the two is true. */ val lossy: Boolean = false,
)

/** The file a song was begun with: which [copy] of the song, and [what] file of it. */
data class Begun(val copy: String, val what: String) {
    override fun toString() = "$copy $what"
    companion object { fun parse(s: String) = Begun(s.substringBefore(' '), s.substringAfter(' ', "")) }
}

/**
 * Addons are web servers that answer three questions with JSON: /search?q=, /album/ID and /stream/ID.
 * The format is the one BeatBoss and Eclipse Music describe; [Sheem] has the other one. Their songs are streamed, and can
 * be downloaded to play in the app without a connection. They're never added to TorBox.
 */
class Addons(private val http: OkHttpClient, private val dir: File, private val scope: CoroutineScope, private val keep: () -> Set<String> = { emptySet() }, private val now: () -> Long = System::currentTimeMillis, hasteMs: Long = 12_000, catalogue: CoverSearch = CoverSearch(http)) {
    /** For a better file of a song that could already play. */
    private val patient = http.newBuilder().callTimeout(BETTER_S, TimeUnit.SECONDS).build()
    /** For a song that another addon may have right away. */
    private val hasty = http.newBuilder().callTimeout(hasteMs, TimeUnit.MILLISECONDS).build()
    private val quick = http.newBuilder().callTimeout(Sheem.PATIENCE_S, TimeUnit.SECONDS).build()
    private val sheem = Sheem(catalogue, { a, path -> address(a, *path) }, { a, url -> askNow(url, a) })
    private val json = Json { ignoreUnknownKeys = true }
    /** In your order: the first one's copy of a song goes before the others'. */
    private val _installed = MutableStateFlow<List<Addon>>(emptyList())
    val installed: StateFlow<List<Addon>> = _installed

    /** Songs from addons that were played, queued or downloaded, so the app still knows them after a restart. */
    private val _songs = MutableStateFlow<Map<String, Song>>(emptyMap())
    val songs: StateFlow<Map<String, Song>> = _songs

    /** Tells that a song started coming from an addon. */
    val opened = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val listFile = File(dir, "addons.json")
    private val songsFile = File(dir, "addon-songs.json")
    private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    private val wholes = ConcurrentHashMap<String, Album>()
    private val streams = ConcurrentHashMap<String, List<AddonStream>>()
    /** Addresses that couldn't be opened, by song, until new ones are asked for. */
    private val bad = ConcurrentHashMap<String, Set<String>>()

    suspend fun load() = withContext(Dispatchers.IO) {
        dir.mkdirs()
        _installed.value = read(listFile, ListSerializer(Addon.serializer()))
        _songs.value = read(songsFile, ListSerializer(Song.serializer())).associateBy { it.id }
    }

    /** The list of addons couldn't be read, so an empty one here means nothing. */
    var unreadable = false; private set

    private fun <T> read(file: File, of: kotlinx.serialization.KSerializer<List<T>>): List<T> =
        if (file.exists()) runCatching { json.decodeFromString(of, file.readText()) }.getOrElse { if (file == listFile) unreadable = true; emptyList() } else emptyList()

    /** Takes over what was added or changed ([new]) and removed ([gone], by key) on another device. */
    suspend fun merge(new: List<Addon>, gone: Set<String>) {
        val theirs = new.associateBy { it.key }
        _installed.update { all -> all.filter { it.key !in gone }.map { a ->
            // An older version of the app sends an addon back without what it doesn't know.
            theirs[a.key]?.let { if (a.sheem && !it.sheem) a.copy(on = it.on) else it.copy(place = it.place ?: a.place) } ?: a
        }.let { mine -> mine + new.filter { n -> mine.none { it.key == n.key } } }.inOrder() }
        (gone + new.filter { !it.on }.map { it.key }).forEach(::forget)
        saveAddons()
    }

    /** Checks the link and adds what's behind it. The same link again updates that addon. */
    suspend fun install(link: String): Addon {
        var text = link.trim()
        if ("://" !in text) text = "https://$text"
        var url = text.toHttpUrlOrNull() ?: throw AddonException("That doesn't look like a link.")
        Sheem.behind(url)?.let { url = it }
        if (url.pathSegments.last() == "plugins.json" || url.encodedPath.endsWith(".js") || url.encodedPath.endsWith(".bbplugin")) throw AddonException(PLUGIN)
        if (!url.encodedPath.endsWith("manifest.json")) url = url.newBuilder().addPathSegment("").build().resolve("manifest.json")!!.newBuilder().encodedQuery(url.encodedQuery).build()
        if (!url.isHttps && url.host != "127.0.0.1" && url.host != "localhost") throw AddonException("Addon links have to start with https.")
        val m = ask(url) as? JsonObject ?: throw AddonException("There's no addon at that link.")
        val name = m.text("name") ?: throw AddonException("There's no addon at that link.")
        val key = hash(url.toString()).take(12)
        if ("sheem" in m) return sheem.addon(m, key, name.take(60), url.toString()).also { keepAddon(it) }
        val types = m.names("types"); val can = m.names("resources")
        if (m.text("main") != null) throw AddonException(PLUGIN)
        if (types.any { it in VIDEO } && "track" !in types) throw AddonException("\"$name\" is an addon for films and series. Add it in MaterialBox instead.")
        if (can.isNotEmpty() && ("stream" !in can || "search" !in can && "catalog" !in can)) throw AddonException("\"$name\" doesn't offer music to play.")
        val addon = Addon(key, name.take(60), url.toString(), m.text("description")?.take(200), "catalog" in can, qualities = options(m))
        keepAddon(addon)
        return addon
    }

    private suspend fun keepAddon(addon: Addon) {
        compared.clear()
        _installed.update { all -> if (all.any { it.key == addon.key }) all.map { if (it.key == addon.key) addon.copy(place = it.place) else it } else all + addon.copy(place = all.mapNotNull { it.place }.maxOrNull()?.plus(1)) }
        saveAddons()
    }

    suspend fun remove(key: String) {
        _installed.update { all -> all.filter { it.key != key } }
        forget(key)
        saveAddons()
    }

    /** Puts an addon at another place in your order. */
    suspend fun move(key: String, to: Int) {
        _installed.update { all ->
            val one = all.firstOrNull { it.key == key } ?: return
            (all - one).toMutableList().apply { add(to.coerceIn(0, size), one) }.mapIndexed { i, a -> a.copy(place = i) }
        }
        wholes.clear()
        saveAddons()
    }

    /** Two devices can give the same place to different addons, and still have to agree. */
    private fun List<Addon>.inOrder() = if (all { it.place == null }) this else sortedWith(compareBy({ it.place ?: Int.MAX_VALUE }, { it.key }))

    /** An addon that's off stays in the list, but isn't asked for anything. */
    suspend fun turn(key: String, on: Boolean) {
        _installed.update { all -> all.map { if (it.key == key) it.copy(on = on) else it } }
        if (!on) forget(key)
        saveAddons()
    }

    private fun forget(key: String) {
        streams.keys.removeAll { it.startsWith("$PREFIX$key:") }
    }

    private suspend fun saveAddons() = withContext(oneAtATime) { listFile.writeWhole(json.encodeToString(ListSerializer(Addon.serializer()), _installed.value).toByteArray()) }

    /** Called with whatever is about to be played or queued; songs from TorBox are left alone. */
    fun remember(songs: List<Song>) {
        val mine = songs.filter { it.id.startsWith(PREFIX) }.ifEmpty { return }
        // The newest go last, and the oldest are forgotten first.
        val new = mine.map { it.id }.toSet(); val kept = keep()
        _songs.update { before ->
            val all = before - new + mine.map { it.copy(standIn = it.standIn ?: before[it.id]?.standIn, savedAs = it.savedAs ?: before[it.id]?.savedAs) }.associateBy { it.id }
            all - all.keys.filter { it !in kept && it !in new }.take((all.size - MAX_SONGS).coerceAtLeast(0)).toSet()
        }
        saveSongs()
    }

    private fun saveSongs() {
        scope.launch(oneAtATime) { runCatching { songsFile.writeWhole(json.encodeToString(ListSerializer(Song.serializer()), _songs.value.values.toList()).toByteArray()) } }
    }

    suspend fun search(addon: Addon, query: String): AddonPage = if (addon.sheem) inBackground { sheem.search(addon, query) } else page(addon, ask(address(addon, "search").addQueryParameter("q", query).build()))

    /** What the addon shows without a search, if it has something. */
    suspend fun browse(addon: Addon): AddonPage =
        if (!addon.browsable) AddonPage() else if (addon.sheem) inBackground { sheem.browse(addon) } else page(addon, ask(address(addon, "catalog").build()))

    /** What an artist's card leads to. */
    suspend fun artist(of: AddonAlbum): AddonPage = addon(of.addon).let { a -> inBackground { sheem.artist(a, of) } }

    /** Where lyrics can be asked for besides the public collections. */
    fun lyrics(): List<LyricsCollection> = _installed.value.filter { it.on && it.sings }.map(sheem::lyrics)

    private val recents = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Album>(16, 0.75f, true) { override fun removeEldestEntry(e: Map.Entry<String, Album>) = size > 20 })
    private fun openedKey(of: AddonAlbum) = "${of.addon}:${of.kind}:${of.id}"
    /** An album opened a moment ago, so its page is whole again right away. */
    fun recent(of: AddonAlbum): Album? = recents[openedKey(of)]

    suspend fun album(of: AddonAlbum): Album = load(of).also { if (it.songs.isNotEmpty()) recents[openedKey(of)] = it }

    private suspend fun load(of: AddonAlbum): Album {
        val addon = addon(of.addon)
        if (addon.sheem) return inBackground { sheem.album(addon, of, "$PREFIX${addon.key}:${of.kind}:${pack(of.id)}") }
        val answer = ask(address(addon, of.kind, of.id).build()) as? JsonObject ?: throw AddonException(ODD)
        val a = answer[of.kind] as? JsonObject ?: answer
        val id = "$PREFIX${addon.key}:${of.kind}:${pack(of.id)}"
        val title = a.text("title", "name") ?: of.title
        val cover = a.picture() ?: of.coverUrl
        val artist = a.text("artist") ?: of.artist
        val songs = a.list("tracks").mapIndexedNotNull { i, t -> song(addon, t, id, title, cover, i + 1)?.let { it.copy(artist = it.artist ?: artist) } }.distinctBy { it.id }
        return Album(id, title, artist, a.text("year", "releaseDate")?.take(4)?.toIntOrNull() ?: of.year, songs, coverUrl = cover)
    }

    /** The same album from the addons that are on, when one of them has more of it. */
    suspend fun whole(mine: Album): Album? {
        val artist = mine.artist ?: return null
        val on = _installed.value.filter { it.on }
        wholes[mine.id]?.takeIf { w -> on.any { w.id.startsWith("$PREFIX${it.key}:") } }?.let { return it }
        return on.mapNotNull { a ->
            attempt { search(a, "$artist ${CoverSearch.core(mine.title)}").albums.firstOrNull { it.kind == "album" && mine.isSameAs(it.title, it.artist) }?.let { album(it) } }.getOrNull()
        }.filter { mine.filledFrom(it) != null }.maxByOrNull { it.songs.size }?.also { wholes[mine.id] = it }
    }

    /**
     * Opens a song with [open], which gets the copy it's from and the addresses to try. When its own addon can't play it, for
     * whatever reason, the others are asked in your order. Blocks; for the player's own thread. [refused] tells the code
     * a server answered with, if that's what went wrong. [halfway], only the file it began with will do, and with [same] it's that one.
     */
    fun <T> play(songId: String, quality: Quality, halfway: Boolean, same: Begun?, refused: (IOException) -> Int?, open: (String, List<AddonStream>) -> T): T {
        fun fatal(e: IOException) = refused(e) == 416 || cancelled(e)
        fun from(copy: String, fresh: Boolean = false, hurry: Boolean = false) = open(copy, streams(copy, quality, fresh, same?.what, hurry).let { if (halfway) it.take(1) else it })
        /** The link may just be old, so a new one is asked for, unless there was no answer at all. */
        fun twice(copy: String, hurry: Boolean, said: IOException? = null): T {
            val first = said ?: try { return from(copy, hurry = hurry) } catch (e: IOException) { e }
            if (fatal(first) || refused(first) == null && !(first is AddonException && (first.gone || first.broken || first.code != 0))) throw first
            try { return from(copy, true, hurry) } catch (e: IOException) { throw if (fatal(e) || Links.gone(e) || refused(e)?.let(Links::gone) == true) e else first }
        }
        if (halfway || same != null) return twice(same?.copy ?: standIn(songId) ?: songId, false)

        val duds = duds[songId]?.takeIf { now() - it.at < DUD_FOR_MS }?.copies.orEmpty()
        val first = standIn(songId) ?: songId
        val hurry = _installed.value.any { it.on && it.plays && it.key != addonOf(first) }
        var why: IOException? = null
        if (first !in duds) {
            val said = try { streams(first, quality, hurry = hurry); null } catch (e: IOException) { e }
            try { return twice(if (said == null) copy(songId, quality, hurry) else first, hurry, said) } catch (e: IOException) { if (fatal(e)) throw e; why = e }
        }
        // One that doesn't answer isn't asked again.
        val silent = (why as? AddonException)?.takeIf { it.slow || !it.gone && it.code == 0 }?.let { addonOf(first) }
        for (other in listOf(songId) + others(songId, last = true, silent = silent)) if (other != first && other !in duds) try {
            return from(other).also { setStandIn(songId, other.takeIf { it != songId }) }
        } catch (e: IOException) { if (fatal(e)) throw e }
        // Nobody else has it, so the slow one gets its time.
        if (why == null || (why as? AddonException)?.slow == true) try { return from(first) } catch (e: IOException) { if (fatal(e)) throw e; why = e }
        throw verdict(songId, why)
    }

    private class Duds(val copies: Set<String>, val at: Long)
    /** Copies that weren't music after all or broke off halfway, by the song that was asked for. */
    private val duds = ConcurrentHashMap<String, Duds>()
    /** The copy of the song that's playing doesn't work. Whether it's worth playing it once more, from another one. */
    fun giveUpOn(songId: String): Boolean {
        val copy = standIn(songId) ?: songId; val before = duds[songId]?.takeIf { now() - it.at < DUD_FOR_MS }?.copies.orEmpty()
        if (songId !in _songs.value || copy in before) return false
        duds[songId] = Duds(before + copy, now())
        return true
    }

    /**
     * Other copies of the same recording, for when its own file can't be opened, in your order. Empty when that can't be told
     * for sure, but as the [last] way to play it a song without a length will do too. The addon that's [silent] isn't asked.
     */
    fun others(songId: String, last: Boolean = false, silent: String? = null): List<String> {
        val song = _songs.value[songId] ?: return emptyList()
        val artist = song.artist ?: return emptyList()
        // Without a length it's only looked for when it can't play any other way.
        val lost = last || missing(songId)
        if (song.durationMs <= 0 && !lost) return emptyList()
        var trouble: AddonException? = null
        val query = Matching.query(song.title, listOf(mainArtist(artist)))
        val asked = _installed.value.filter { it.on && it.key != silent }
        val found = asked.flatMap { a ->
            if (a.sheem && "search" !in a.can) emptyList()
            else try { if (a.sheem) sheem.search(a, query).songs else page(a, askNow(address(a, "search").addQueryParameter("q", query).build(), client = if (last) hasty else http)).songs } catch (e: AddonException) { if (!e.gone) trouble = e; emptyList() }
        }
        // Some can be asked for the very same song, without a search.
        val described = asked.filter { it.sheem && it.plays }.map { songId(it, Sheem.describe(song.title, listOf(mainArtist(artist)), song.album, song.durationMs / 1000)) }
            .filter { !songId.startsWith(it.substringBeforeLast(':')) || !unpack(songId.substringAfterLast(':')).startsWith("?") }
        val same = found.filter { it.id != songId && (last || it.durationMs > 0) && Matching.judge(song.title, listOf(mainArtist(artist)), song.durationMs, listOf(it)).sure != null }.map { it.id }
        val order = _installed.value.map { it.key }
        // Another addon goes first: the song's own just failed, and no more than three of each, so all get their turn.
        val all = (described + same).distinct().sortedWith(compareBy({ addonOf(it) == addonOf(songId) }, { order.indexOf(addonOf(it)) })).groupBy(::addonOf).values.flatMap { it.take(3) }.take(MAX_OTHERS)
        // Without a connection nobody answers, which doesn't mean that nobody has it.
        if (all.isEmpty() && missing(songId)) trouble?.let { throw it }
        return all
    }

    /** Whether the song's own addon was removed or is turned off. */
    private fun missing(songId: String) = _installed.value.none { it.on && it.key == addonOf(songId) }

    /** What to say when neither the song's own addon nor any other could play it. One that nobody has is skipped. */
    fun verdict(songId: String, why: IOException): IOException =
        if (missing(songId) && _installed.value.any { it.on && it.plays }) AddonException("None of your addons has this song.", gone = true) else why

    /** What plays when [songId] is asked for. Remembered, so a song is never pieced together from two files. */
    fun standIn(songId: String): String? = _songs.value[songId]?.standIn
    fun setStandIn(songId: String, other: String?) { _songs.value[songId]?.takeIf { it.standIn != other }?.let { s ->
        _songs.update { it + (songId to s.copy(standIn = other)) }
        saveSongs()
    } }

    /** The file a download was begun with. */
    fun savedAs(songId: String): Begun? = _songs.value[songId]?.savedAs?.let(Begun::parse)
    fun setSavedAs(songId: String, file: Begun?) { _songs.value[songId]?.takeIf { it.savedAs != file?.toString() }?.let {
        _songs.update { m -> m[songId]?.let { m + (songId to it.copy(savedAs = file?.toString())) } ?: m }
        saveSongs()
    } }

    fun stream(songId: String, fresh: Boolean = false): AddonStream = streams(songId, Quality.LOSSLESS, fresh).first()

    fun failed(songId: String, stream: AddonStream) { bad.merge(songId, setOf(stream.url)) { a, b -> a + b } }

    /**
     * Blocks; for the player's own thread. The addresses to try, in this order. [fresh] asks again after they were
     * refused. With [only], it's just the file that's called that: a song is never pieced together from two.
     */
    fun streams(songId: String, quality: Quality, fresh: Boolean = false, only: String? = null, hurry: Boolean = false): List<AddonStream> {
        val (key, id) = songId.removePrefix(PREFIX).split(':').takeIf { it.size == 2 } ?: throw AddonException(ODD)
        val addon = addon(key)
        val direct = _songs.value[songId]?.streamUrl
        if (!fresh && direct != null) return listOf(AddonStream(direct, emptyMap(), now() + GOOD_FOR_MS))
        if (addon.sheem) {
            val soon = now() + SHEEM_FOR_MS
            val all = streams[songId]?.takeIf { l -> !fresh && l.all { it.until > now() } }
                ?: sheem.streams(addon, unpack(id)).map { AddonStream(it.url, it.headers, minOf(it.until, soon), it.what, it.lossless, it.kbps, it.rare, it.lossy) }.also { streams[songId] = it; bad.remove(songId) }
            return (if (only == null) quality.order(all) else all.filter { it.what == only }.ifEmpty { throw AddonException("\"${addon.name}\" doesn't have this file of the song any more.", broken = true) })
                .sortedBy { it.url in bad[songId].orEmpty() }
        }
        streams["$songId ${only ?: quality.name}"]?.takeIf { !fresh && it.first().until > now() }?.let { return it }
        val by = if (hurry) hasty else http
        val best = if (only != null) file(addon, id, only.removePrefix(ASKED).substringBefore('#').ifEmpty { null }, by).also {
            // The same question can get another file by now.
            if ('#' in only && it.what != only) throw AddonException("\"${addon.name}\" doesn't have this file of the song any more.", broken = true)
        } else best(addon, id, quality, by)
        return listOf(best).also { streams["$songId ${only ?: quality.name}"] = it; streams["$songId ${best.what}"] = it }
    }

    /** What the addon gives first, or a lossless file it only gives when asked by another name. */
    private fun best(addon: Addon, id: String, quality: Quality, by: OkHttpClient): AddonStream {
        val asks = quality.asks(qualities(addon))
        var best = try { file(addon, id, asks.first(), by) } catch (e: AddonException) {
            // Not every addon knows about qualities.
            if (!e.gone && e.code !in 400..500 || e.code == 429) throw e
            return file(addon, id, null, by)
        }
        for (ask in asks.drop(1)) {
            if (!best.lossy) break
            val other = try { file(addon, id, ask, patient) } catch (e: AddonException) { if (e.gone) continue else break }
            if (other.lossless || (other.kbps ?: 0) > (best.kbps ?: 0)) best = other
        }
        return best
    }

    /**
     * Which copy of the song to play. When lossless is wanted and its own addon only has less, that's a lossless one of
     * the same recording from another addon, if there is one. Blocks, and never fails: at worst it's the song itself.
     */
    internal fun copy(songId: String, quality: Quality, hurry: Boolean = false): String {
        val first = standIn(songId) ?: songId
        if (quality != Quality.LOSSLESS || songId !in _songs.value || compared[songId]?.let { now() - it < COMPARE_MS } == true) return first
        try {
            if (!streams(first, quality, hurry = hurry).first().lossy) return first
            compared[songId] = now()
            if (_installed.value.none { it.on && it.plays && it.key != addonOf(first) }) return first
            for (other in others(songId)) if (addonOf(other) != addonOf(first)) try {
                if (streams(other, quality).first().lossless) { setStandIn(songId, other); return other }
            } catch (_: AddonException) {}
        } catch (_: AddonException) {}
        return first
    }
    /** When a song was last looked for elsewhere, so that isn't done each time it plays. */
    private val compared = ConcurrentHashMap<String, Long>()

    private fun file(addon: Addon, id: String, quality: String?, by: OkHttpClient = http): AddonStream {
        val s = askNow(address(addon, "stream", unpack(id)).apply { if (quality != null) addQueryParameter("quality", quality) }.build(), client = by) as? JsonObject ?: throw AddonException(ODD)
        val url = web(s.text("url")) ?: throw AddonException("\"${addon.name}\" doesn't have this song right now.", gone = true)
        if (s.text("decryptionKey", "decryption_key") != null) throw AddonException("This song is copy-protected.")
        if (s.text("manifest").let { it != null && it != "none" }) throw AddonException("\"${addon.name}\" sent a kind of stream this app can't play.")
        val headers = (s["headers"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
            .filter { (k, v) -> k.isNotEmpty() && k.all { it in '!'..'~' && it != ':' } && v.all { it in ' '..'~' } }.toMap()
        // Seconds or milliseconds: both are around.
        val ends = s.number("expiresAt")?.toLong()?.let { if (it < 100_000_000_000L) it * 1000 else it }
        val codec = (s.text("codec") ?: s.text("format"))?.lowercase().orEmpty(); val said = s.text("quality")
        val which = listOfNotNull(codec.ifEmpty { null }, said).joinToString("/")
        return AddonStream(url, headers, minOf(ends?.minus(60_000) ?: Long.MAX_VALUE, now() + GOOD_FOR_MS), ASKED + quality.orEmpty() + if (which.isEmpty()) "" else "#$which",
            codec in Sheem.LOSSLESS, said?.let(KBPS::find)?.groupValues?.get(1)?.toIntOrNull(), lossy = codec in Sheem.LOSSY)
    }

    /** What the addon can be asked for. One that was added before this was read is looked at once more. */
    private fun qualities(addon: Addon): List<AddonOption> {
        addon.qualities?.let { return it }
        looked[addon.key]?.let { return it }
        val found = try { options(askNow(addon.manifest.toHttpUrl()) as? JsonObject ?: JsonObject(emptyMap())) } catch (_: AddonException) { null }
        looked[addon.key] = found.orEmpty()
        if (found != null) {
            _installed.update { all -> all.map { if (it.key == addon.key) it.copy(qualities = found) else it } }
            scope.launch { saveAddons() }
        }
        return found.orEmpty()
    }
    private val looked = ConcurrentHashMap<String, List<AddonOption>>()

    private fun options(manifest: JsonObject): List<AddonOption> = manifest.list("settings").firstOrNull { it.text("key") == "quality" }?.let { s ->
        (s["options"] as? JsonArray)?.mapNotNull { o -> if (o is JsonObject) o.text("value")?.let { AddonOption(it, o.text("label").orEmpty()) } else (o as? JsonPrimitive)?.contentOrNull?.let { AddonOption(it) } }
    }.orEmpty().take(20)

    private fun addon(key: String): Addon {
        val a = _installed.value.firstOrNull { it.key == key } ?: throw AddonException("The addon this came from was removed.", broken = true)
        return if (a.on) a else throw AddonException("\"${a.name}\" is turned off in Settings.", broken = true)
    }

    /** The addon's address with [path] in place of "manifest.json". A key after the question mark stays. */
    private fun address(addon: Addon, vararg path: String): HttpUrl.Builder {
        val m = addon.manifest.toHttpUrlOrNull() ?: throw AddonException(ODD)
        return m.newBuilder().removePathSegment(m.pathSize - 1).apply { path.forEach(::addPathSegment) }
    }

    private fun page(addon: Addon, answer: Any?): AddonPage {
        val a = answer as? JsonObject ?: throw AddonException(ODD)
        fun albums(field: String, kind: String) = a.list(field).mapNotNull { o ->
            AddonAlbum(addon.key, kind, o.text("id") ?: return@mapNotNull null, o.text("title", "name") ?: return@mapNotNull null, o.text("artist", "creator"), o.text("year", "releaseDate")?.take(4)?.toIntOrNull(), o.picture())
        }
        return AddonPage(
            a.list("tracks").mapNotNull { song(addon, it, "$PREFIX${addon.key}", it.text("album").orEmpty(), it.picture(), null) }.distinctBy { it.id }.take(MAX_FOUND),
            (albums("albums", "album") + albums("playlists", "playlist")).distinctBy { it.kind to it.id }.take(MAX_FOUND),
        )
    }

    private fun song(addon: Addon, t: JsonObject, albumId: String, album: String, cover: String?, track: Int?): Song? {
        val id = t.text("id") ?: return null
        return Song(
            "$PREFIX${addon.key}:${pack(id)}", t.text("title", "name") ?: return null, t.text("artist"), albumId, t.text("album") ?: album, null, track,
            t.text("format")?.uppercase().orEmpty(), 0, ((t.number("duration") ?: 0.0) * 1000).toLong().coerceIn(0, 86_400_000), t.picture() ?: cover, web(t.text("streamURL", "streamUrl")),
        )
    }

    private suspend fun ask(url: HttpUrl) = inBackground { askNow(url) }
    private suspend fun <T> inBackground(block: () -> T): T = runInterruptible(Dispatchers.IO, block)

    /** Errors never include the address: it can hold the addon's key. */
    private fun askNow(url: HttpUrl, by: Addon? = null, client: OkHttpClient = if (by == null) http else quick): Any? {
        val text = try {
            client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { a ->
                if (a.code == 404) throw AddonException("The addon at ${url.host} doesn't have this.", gone = true, code = 404)
                if (by != null && (a.code == 401 || a.code == 403)) throw AddonException("The login in the link of \"${by.name}\" doesn't work any more. Set it up again and add the new link.", broken = true)
                if (a.code == 429) throw AddonException("The addon at ${url.host} is getting too many requests. Try again in a minute.", broken = by != null)
                if (!a.isSuccessful) throw AddonException("The addon at ${url.host} isn't working right now (error ${a.code}).", broken = by != null, code = a.code)
                val source = a.body.source()
                if (source.request((if (by == null) MAX_ANSWER else Sheem.MAX_ANSWER) + 1)) throw AddonException(ODD)
                source.readUtf8()
            }
        } catch (e: AddonException) { throw e } catch (e: IOException) {
            if (cancelled(e)) throw e
            if (e is InterruptedIOException) throw AddonException("The addon at ${url.host} takes too long to answer.", broken = false, slow = true)
            throw AddonException("Can't reach the addon at ${url.host}.", broken = by != null)
        }
        return runCatching { json.parseToJsonElement(text) }.getOrNull()
    }

    companion object {
        /** Downloaded songs in their albums. Songs that weren't downloaded from an album share one per addon. */
        fun albums(songs: Collection<Song>): List<Album> = songs.groupBy { it.albumId }.map { (id, all) ->
            val first = all.first(); val mixed = isMixed(id)
            Album(id, if (mixed) "Single songs" else first.album, all.mapNotNull { it.artist }.distinct().singleOrNull() ?: if (mixed || first.artist == null) null else "Various artists", null,
                if (mixed) all.sortedBy { it.title.lowercase() } else all.sortedBy { it.track }, coverUrl = first.coverUrl)
        }

        /** "addon:KEY" is where songs go that were found by themselves; an album has its own id after that. */
        fun isMixed(albumId: String) = albumId.startsWith(PREFIX) && ':' !in albumId.removePrefix(PREFIX)

        const val PREFIX = "addon:"
        /** The key of the addon a song comes from. */
        internal fun addonOf(songId: String) = songId.removePrefix(PREFIX).substringBefore(':')
        private const val PLUGIN = "That's a plugin that runs its own code. Only web addons work here for now."
        internal const val ODD = "The addon sent an answer this app doesn't understand."
        private const val ASKED = "quality="
        private val KBPS = Regex("""(\d{2,4})\s*k""", RegexOption.IGNORE_CASE)
        private const val BETTER_S = 20L
        private const val COMPARE_MS = 24 * 3_600_000L
        private const val GOOD_FOR_MS = 30 * 60_000L
        private const val SHEEM_FOR_MS = 10 * 60_000L
        private const val MAX_ANSWER = 4L * 1024 * 1024
        private const val MAX_SONGS = 1_000
        private const val MAX_FOUND = 100
        private val VIDEO = setOf("movie", "series", "channel", "tv")

        /** An addon's ids can hold any character; a song's id here can't. */
        private const val MAX_OTHERS = 6
        private const val DUD_FOR_MS = 10 * 60_000L
        /** Whether it only stopped because nobody waits for it any more. */
        fun cancelled(e: Throwable) = generateSequence(e) { it.cause }.any { it is InterruptedException || it is InterruptedIOException && it.message == "interrupted" }
        private fun pack(id: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray())
        private fun unpack(id: String) = String(Base64.getUrlDecoder().decode(id))
        internal fun songId(addon: Addon, id: String) = "$PREFIX${addon.key}:${pack(id)}"
        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Reads what addons send. */
internal object AddonJson {
    /** Only web addresses: an addon has no business pointing at files on the phone. */
    fun web(url: String?) = url?.takeIf { it.toHttpUrlOrNull() != null }

    fun JsonObject.text(vararg names: String) = names.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }
    fun JsonObject.number(name: String) = (this[name] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    fun JsonObject.names(name: String) = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull ?: (it as? JsonObject)?.text("name") }.orEmpty()
    fun JsonObject.picture() = web(text("artworkURL", "artworkUrl", "image", "cover", "albumCover", "coverUrl"))
}
