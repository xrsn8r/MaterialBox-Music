package app.materialbox.music.data

import app.materialbox.common.attempt
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** A song as it's asked for. [seconds] is 0 when it isn't known. */
class LyricsQuery(val artist: String, val title: String, val album: String, val seconds: Double)

/** One text in a collection, and the song it's filed under. */
class LyricsEntry(val title: String, val artist: String, val album: String, val seconds: Double, val timed: Lyrics?, val plain: Lyrics?, val instrumental: Boolean = false) {
    /** Its words and how often each is sung. */
    val words: Map<String, Int> by lazy { WORD.findAll((plain ?: timed)?.lines?.joinToString("\n") { it.text }.orEmpty().lowercase()).groupingBy { it.value }.eachCount() }

    fun away(from: Double) = if (from > 0) abs(seconds - from) else 0.0
    fun fits(length: Double) = away(length) <= CLOSE_SECONDS
    fun runsOver(length: Double) = length > 0 && (timed?.lines?.last()?.ms ?: 0) > length * 1000 + 1500
    fun isOf(song: LyricsQuery) = CoverSearch.plain(CoverSearch.core(title)) == CoverSearch.plain(CoverSearch.core(song.title)) && CoverSearch.same(artist, song.artist)

    private companion object { const val CLOSE_SECONDS = 3.0; val WORD = Regex("""[\p{L}\p{N}']+""") }
}

/** A public collection of lyrics that needs no account. Both questions throw when it can't be reached. */
interface LyricsCollection {
    val name: String
    suspend fun find(song: LyricsQuery): List<LyricsEntry>
    suspend fun search(query: String): List<LyricsEntry>
}

/** Null when there's nothing at this address. */
private suspend fun OkHttpClient.json(url: String, vararg query: Pair<String, String>): JsonElement? = runInterruptible(Dispatchers.IO) {
    val address = url.toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> if (v.isNotEmpty()) addQueryParameter(k, v) } }.build()
    newCall(Request.Builder().url(address).header("User-Agent", "MaterialBox-Music").build()).execute().use {
        if (it.code == 404) return@use null
        if (!it.isSuccessful) throw IOException("The lyrics service answered ${it.code}")
        Json.parseToJsonElement(it.body.string())
    }
}
private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0

/** lrclib.net: the largest, with times for whole lines. */
class LrcLib(private val http: OkHttpClient, private val base: String = "https://lrclib.net/api") : LyricsCollection {
    override val name = "LRCLIB"

    override suspend fun find(song: LyricsQuery): List<LyricsEntry> {
        val exact = http.json("$base/get", "artist_name" to song.artist, "track_name" to song.title, "album_name" to song.album, "duration" to if (song.seconds > 0) Math.round(song.seconds).toString() else "") as? JsonObject
        val all = listOfNotNull(exact?.entry()) + list("artist_name" to song.artist, "track_name" to song.title)
        // That search stops at 20, which can all be the wrong ones.
        return if (all.any { it.isOf(song) && it.words.isNotEmpty() && it.fits(song.seconds) && !it.runsOver(song.seconds) }) all
        else all + list("q" to "${song.artist} ${CoverSearch.core(song.title)}")
    }

    override suspend fun search(query: String) = list("q" to query)

    private suspend fun list(vararg query: Pair<String, String>) = (http.json("$base/search", *query) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().map { it.entry() }
    private fun JsonObject.entry() = LyricsEntry(
        text("trackName").orEmpty(), text("artistName").orEmpty(), text("albumName").orEmpty(), number("duration"),
        text("syncedLyrics")?.let(Lyrics::timed)?.copy(source = name), text("plainLyrics")?.let(Lyrics::plain)?.copy(source = name), (this["instrumental"] as? JsonPrimitive)?.booleanOrNull == true,
    )
}

/** unison.boidu.dev, by the people behind Better Lyrics: smaller, but often with a time for every word. */
class Unison(private val http: OkHttpClient, private val base: String = "https://unison.boidu.dev") : LyricsCollection {
    override val name = "Unison"

    override suspend fun find(song: LyricsQuery) = list("song" to CoverSearch.core(song.title), "artist" to song.artist).mapNotNull { it.entry(it.text("lyrics")) }

    /** Searching by words only brings the names, so the first few are fetched. */
    override suspend fun search(query: String): List<LyricsEntry> = coroutineScope {
        val all = list("q" to query); val best = all.maxOfOrNull { it.number("matchScore") } ?: 0.0
        all.filter { it.number("matchScore") >= maxOf(0.5, best - 0.2) }.take(FETCHED).map { o ->
            async { attempt { (http.json("$base/lyrics/${o.text("id")}") as? JsonObject)?.get("data") as? JsonObject }.getOrNull()?.let { o.entry(it.text("lyrics")) } }
        }.awaitAll().filterNotNull()
    }

    private suspend fun list(vararg query: Pair<String, String>) = ((http.json("$base/lyrics/search", *query) as? JsonObject)?.get("data") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    private fun JsonObject.entry(lyrics: String?): LyricsEntry? {
        // Voted down by the people who use it.
        if (lyrics == null || number("effectiveScore") < 0) return null
        val timed = when { text("format") == "ttml" -> Ttml.read(lyrics); text("syncType") == "plain" -> null; else -> Lyrics.timed(lyrics) }?.copy(source = name)
        // Asked for one song, it leaves the length out, but most texts say it themselves.
        val length = number("duration").takeIf { it > 0 } ?: Ttml.seconds(lyrics) ?: 0.0
        val plain = if (timed == null && text("format") != "ttml") Lyrics.plain(lyrics)?.copy(source = name) else null
        return if (timed == null && plain == null) null else LyricsEntry(text("song").orEmpty(), text("artist").orEmpty(), text("album").orEmpty(), length, timed, plain)
    }

    private companion object { const val FETCHED = 5 }
}

/** Reads TTML, a subtitle format whose paragraphs are lines and whose spans are words. */
object Ttml {
    fun read(text: String): Lyrics? {
        // Lyrics need no document type, and one could point at other files.
        if ("<!DOCTYPE" in text) return null
        val found = Reader()
        runCatching { SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(text)), found) }.getOrElse { return null }
        // The format says when a line ends instead of marking the pauses.
        val sorted = found.lines.sortedBy { it.first.ms }
        // The one who begins is the main singer. What everyone sings together belongs to them too.
        val main = sorted.firstNotNullOfOrNull { (_, who) -> who?.takeIf { it !in found.groups } }
        var over = 0L
        val withPauses = sorted.flatMapIndexed { i, (l, who) ->
            val line = l.copy(guest = main != null && who != null && who != main && who !in found.groups)
            over = maxOf(over, l.end ?: 0)
            val next = sorted.getOrNull(i + 1)?.first
            if (next != null && over > l.ms && over < next.ms) listOf(line, LyricLine(over, "")) else listOf(line)
        }
        return Lyrics.arranged(withPauses)
    }

    /** How long the recording is that the times are for. */
    fun seconds(text: String): Double? = BODY.find(text)?.let { ms(it.groupValues[1]) }?.let { it / 1000.0 }
    private val BODY = Regex("""<body\b[^>]*\sdur=["']([^"']+)""")

    /** "1:02.345", "62.3s" or "00:01:02.3". */
    internal fun ms(time: String?): Long? {
        val parts = time?.trim()?.removeSuffix("s")?.split(':')?.map { it.toDoubleOrNull() ?: return null } ?: return null
        return Math.round(parts.fold(0.0) { sum, p -> sum * 60 + p } * 1000)
    }

    private class Reader : DefaultHandler() {
        /** Each line and who sings it. */
        val lines = ArrayList<Pair<LyricLine, String?>>()
        /** The names that stand for several singers at once. */
        val groups = HashSet<String>()
        private var start: Long? = null
        private var end: Long? = null
        private var who: String? = null
        private val text = StringBuilder()
        private val words = ArrayList<LyricWord>()
        private var allTimed = true
        /** For each open span: when it's sung, or null. */
        private val spans = ArrayDeque<Long?>()
        /** How deep inside the background singers' words, which are left out. */
        private var behind = 0

        override fun startElement(uri: String?, local: String?, name: String, a: Attributes) {
            when (name.substringAfter(':')) {
                "agent" -> if (a.getValue("type") == "group") a.getValue("xml:id")?.let(groups::add)
                "p" -> { start = ms(a.getValue("begin")); end = ms(a.getValue("end")); who = a.getValue("ttm:agent"); text.clear(); words.clear(); allTimed = true; spans.clear(); behind = 0 }
                "span" -> {
                    if (behind > 0 || a.getValue("ttm:role") == "x-bg") behind++
                    spans += ms(a.getValue("begin"))
                    if (behind == 0) spans.last()?.let { words += LyricWord(it, "", ms(a.getValue("end"))) }
                }
                "br" -> add(" ")
            }
        }

        override fun characters(ch: CharArray, from: Int, length: Int) = add(String(ch, from, length))

        private fun add(s: String) {
            if (start == null || behind > 0) return
            text.append(s)
            if (s.isNotBlank() && spans.lastOrNull() == null) allTimed = false
            words.lastOrNull()?.let { words[words.lastIndex] = it.copy(text = it.text + s) }
        }

        override fun endElement(uri: String?, local: String?, name: String) {
            when (name.substringAfter(':')) {
                "span" -> { spans.removeLastOrNull(); if (behind > 0) behind-- }
                "p" -> {
                    val at = start ?: return
                    val line = text.toString().replace(Regex("""\s+"""), " ").trim()
                    // Background voices alone aren't a line.
                    if (line.isNotEmpty()) lines += LyricLine(at, line, with(Lyrics.Companion) { if (allTimed && words.size > 1) words.toList().tidy() else emptyList() }, end?.takeIf { it > at }) to who
                    start = null
                }
            }
        }
    }
}
