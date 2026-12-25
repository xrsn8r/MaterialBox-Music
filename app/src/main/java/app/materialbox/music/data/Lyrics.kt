package app.materialbox.music.data

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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

/** A line of a song. An empty [text] is a stretch without words. */
@Serializable
data class LyricLine(val ms: Long, val text: String)

@Serializable
data class Lyrics(val lines: List<LyricLine>, /** Whether the lines know when they're sung. */ val timed: Boolean, val instrumental: Boolean = false) {
    /** The line being sung at [ms], or -1 before the first. */
    fun at(ms: Long) = lines.indexOfLast { it.ms <= ms }

    companion object {
        private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
        private val WORD_TIME = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
        /** Shorter pauses than this aren't worth showing. */
        private const val BREAK_MS = 4_000L

        /** Reads the LRC format: "[01:23.45] words". Null when no line has a time. */
        fun timed(lrc: String): Lyrics? {
            val offset = OFFSET.find(lrc)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val all = lrc.lines().flatMap { raw ->
                var rest = raw.trim(); val times = ArrayList<Long>()
                while (true) {
                    val m = TIME.matchAt(rest, 0) ?: break
                    val (min, sec, part) = m.destructured
                    times += min.toLong() * 60_000 + sec.toLong() * 1000 + (if (part.isEmpty()) 0 else part.padEnd(3, '0').toLong())
                    rest = rest.substring(m.value.length).trimStart()
                }
                times.map { LyricLine((it - offset).coerceAtLeast(0), rest.replace(WORD_TIME, "").replace(Regex(" {2,}"), " ").trim()) }
            }.sortedBy { it.ms }
            if (all.none { it.text.isNotEmpty() }) return null
            val withStart = if (all.first().ms >= BREAK_MS && all.first().text.isNotEmpty()) listOf(LyricLine(0, "")) + all else all
            val lines = withStart.filterIndexed { i, l ->
                val next = withStart.drop(i + 1).firstOrNull { it.text.isNotEmpty() }
                l.text.isNotEmpty() || next != null && next.ms - l.ms >= BREAK_MS && withStart.getOrNull(i - 1)?.text != ""
            }
            return Lyrics(lines, timed = true)
        }

        fun plain(text: String): Lyrics? = text.lines().map { it.trim() }.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
            .ifEmpty { null }?.let { l -> Lyrics(l.map { LyricLine(0, it) }, timed = false) }
    }
}

/** What a look at the lyrics service brought. [unsure]: there was something, but it may well be another song's. */
class FoundLyrics(val lyrics: Lyrics?, val unsure: Boolean = false)

/** One of the lyrics to choose from by hand. */
class LyricsHit(val title: String, val artist: String, val album: String, val durationMs: Long, val lyrics: Lyrics) {
    /** How it starts, to recognise it by. */
    val start = lyrics.lines.map { it.text }.filter { it.isNotEmpty() }.take(3).joinToString(" / ")
}

/**
 * Finds lyrics on LRCLIB, a free public collection, and keeps what it found on the phone.
 * Anyone can add to it, and words sometimes end up under another song with the same name. So they're only
 * shown without asking when name, artist and length fit, no line comes after the song's end, and everything
 * else that fits has the same words.
 */
class LyricsFinder(private val http: OkHttpClient, private val dir: File, private val base: String = "https://lrclib.net/api", private val now: () -> Long = System::currentTimeMillis) {

    @Serializable
    private data class Kept(val lyrics: Lyrics?, val at: Long, val unsure: Boolean = false, /** Picked by hand, so it stays. */ val chosen: Boolean = false, val rules: Int = 0)

    private val _changes = MutableStateFlow(0)
    /** Goes up when other lyrics were chosen. */
    val changes: StateFlow<Int> = _changes

    /** Throws when LRCLIB can't be reached. [durationMs] tells different recordings apart; 0 when it isn't known. */
    suspend fun find(artist: String, title: String, album: String, durationMs: Long): FoundLyrics = runInterruptible(Dispatchers.IO) {
        val file = file(artist, title, album)
        val kept = if (file.exists()) runCatching { Json.decodeFromString(Kept.serializer(), file.readText()) }.getOrNull() else null
        if (kept != null && (kept.chosen || kept.rules == RULES && (kept.lyrics != null || now() - kept.at < TRY_AGAIN_MS))) return@runInterruptible FoundLyrics(kept.lyrics, kept.unsure)
        val found = ask(main(artist), title, album, durationMs / 1000.0)
        // Without the length less can be ruled out, so it's looked at again once that's known.
        if (durationMs > 0 || !found.unsure) keep(file, Kept(found.lyrics, now(), found.unsure, rules = RULES))
        found
    }

    /** Everything there is for these words, each text once, the ones that fit the song first. */
    suspend fun search(query: String, durationMs: Long): List<LyricsHit> = runInterruptible(Dispatchers.IO) {
        val seconds = durationMs / 1000.0
        val all = list("q" to query).filter { !it.flag("instrumental") }.sortedWith(compareBy({ !it.fits(seconds) }, { it.runsOver(seconds) }, { it.text("syncedLyrics") == null }, { it.away(seconds) }))
        val texts = ArrayList<Map<String, Int>>()
        all.mapNotNull { o ->
            val words = o.words()
            if (words.isEmpty() || texts.any { alike(it, words) > 0.9 }) return@mapNotNull null
            texts += words
            // Timed lines of a much longer or shorter version would run off, so then it's only the words.
            val timed = o.timed().takeIf { (seconds <= 0 || o.away(seconds) <= LOOSE_SECONDS) && !o.runsOver(seconds) }
            val lyrics = timed ?: o.text("plainLyrics")?.let(Lyrics::plain) ?: o.timed()?.let { l -> Lyrics(l.lines.map { LyricLine(0, it.text) }, timed = false) } ?: return@mapNotNull null
            LyricsHit(o.text("trackName").orEmpty(), o.text("artistName").orEmpty(), o.text("albumName").orEmpty(), (o.length() * 1000).toLong(), lyrics)
        }
    }

    /** From now on these are the song's lyrics; null for none at all. */
    suspend fun choose(artist: String, title: String, album: String, lyrics: Lyrics?) {
        withContext(Dispatchers.IO) { keep(file(artist, title, album), Kept(lyrics, now(), chosen = true, rules = RULES)) }
        _changes.update { it + 1 }
    }

    private fun main(artist: String) = artist.replace(GUESTS, "").trim().ifEmpty { artist }
    private fun file(artist: String, title: String, album: String) = File(dir, hash("$artist\n$title\n$album"))
    private fun keep(file: File, what: Kept) {
        dir.mkdirs()
        runCatching { file.writeWhole(Json.encodeToString(Kept.serializer(), what).toByteArray()) }
    }

    private fun ask(artist: String, title: String, album: String, seconds: Double): FoundLyrics {
        val exact = get("get", "artist_name" to artist, "track_name" to title, "album_name" to album, "duration" to if (seconds > 0) Math.round(seconds).toString() else "") as? JsonObject
        val name = CoverSearch.core(title)
        fun List<JsonObject>.named() = filter { CoverSearch.plain(CoverSearch.core(it.text("trackName").orEmpty())) == CoverSearch.plain(name) && CoverSearch.same(it.text("artistName").orEmpty(), artist) }
        var all = listOfNotNull(exact) + list("artist_name" to artist, "track_name" to name).named()
        fun fitting() = all.filter { it.fits(seconds) && !it.runsOver(seconds) && (it.flag("instrumental") || it.words().isNotEmpty()) }
        // The first search stops at 20, which can all be the wrong ones.
        if (fitting().none { !it.flag("instrumental") }) all = all + list("q" to "$artist $name").named()
        val fit = fitting()
        val sung = fit.filter { !it.flag("instrumental") }
        if (sung.isEmpty()) return if (fit.isNotEmpty()) FoundLyrics(SILENT) else FoundLyrics(null, unsure = all.any { it.words().isNotEmpty() })
        val best = sung.sortedWith(compareBy({ it.text("syncedLyrics") == null }, { it.away(seconds) }))
        val words = best.first().words()
        if (sung.any { alike(it.words(), words) < SAME_WORDS }) return FoundLyrics(null, unsure = true)
        return FoundLyrics(best.firstNotNullOfOrNull { it.timed() } ?: best.firstNotNullOfOrNull { it.text("plainLyrics")?.let(Lyrics::plain) })
    }

    private fun list(vararg query: Pair<String, String>) = (get("search", *query) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    private fun JsonObject.timed() = text("syncedLyrics")?.let(Lyrics::timed)
    private fun JsonObject.away(seconds: Double) = if (seconds > 0) abs(length() - seconds) else 0.0
    private fun JsonObject.fits(seconds: Double) = away(seconds) <= CLOSE_SECONDS
    private fun JsonObject.runsOver(seconds: Double) = seconds > 0 && (timed()?.lines?.last()?.ms ?: 0) > seconds * 1000 + 1500
    /** Its words and how often each is sung. */
    private fun JsonObject.words(): Map<String, Int> {
        val text = text("plainLyrics") ?: timed()?.lines?.joinToString("\n") { it.text } ?: return emptyMap()
        return WORD.findAll(text.lowercase()).groupingBy { it.value }.eachCount()
    }
    /** 1 for the same words, 0 for nothing in common. */
    private fun alike(a: Map<String, Int>, b: Map<String, Int>) = 2.0 * a.entries.sumOf { (w, n) -> minOf(n, b[w] ?: 0) } / (a.values.sum() + b.values.sum()).coerceAtLeast(1)

    private fun get(path: String, vararg query: Pair<String, String>): JsonElement? {
        val url = "$base/$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> if (v.isNotEmpty()) addQueryParameter(k, v) } }.build()
        http.newCall(Request.Builder().url(url).header("User-Agent", "MaterialBox-Music").build()).execute().use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw IOException("The lyrics service answered ${it.code}")
            return Json.parseToJsonElement(it.body.string())
        }
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.length() = (this["duration"] as? JsonPrimitive)?.doubleOrNull ?: 0.0

    private companion object {
        const val TRY_AGAIN_MS = 7 * 86_400_000L
        const val CLOSE_SECONDS = 3.0
        const val LOOSE_SECONDS = 10.0
        const val SAME_WORDS = 0.7
        /** Goes up when the rules get stricter, so older finds are checked again. */
        const val RULES = 1
        val WORD = Regex("""[\p{L}\p{N}']+""")
        val SILENT = Lyrics(emptyList(), timed = false, instrumental = true)
        val GUESTS = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s.*$|\s*;.*$""", RegexOption.IGNORE_CASE)
        fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.lowercase().toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }
}
