package app.materialbox.music.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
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
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.abs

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

/** Finds lyrics on LRCLIB, a free public collection, and keeps what it found on the phone. */
class LyricsFinder(private val http: OkHttpClient, private val dir: File, private val base: String = "https://lrclib.net/api", private val now: () -> Long = System::currentTimeMillis) {

    @Serializable
    private data class Kept(val lyrics: Lyrics?, val at: Long)

    /** Null when there are none. Throws when LRCLIB can't be reached. [durationMs] tells different recordings apart; 0 when it isn't known. */
    suspend fun find(artist: String, title: String, album: String, durationMs: Long): Lyrics? = runInterruptible(Dispatchers.IO) {
        val file = File(dir, hash("$artist\n$title\n$album"))
        val kept = if (file.exists()) runCatching { Json.decodeFromString(Kept.serializer(), file.readText()) }.getOrNull() else null
        if (kept != null && (kept.lyrics != null || now() - kept.at < TRY_AGAIN_MS)) return@runInterruptible kept.lyrics
        val found = ask(artist.replace(GUESTS, "").trim().ifEmpty { artist }, title, album, durationMs / 1000.0)
        dir.mkdirs()
        runCatching { file.writeWhole(Json.encodeToString(Kept.serializer(), Kept(found, now())).toByteArray()) }
        found
    }

    private fun ask(artist: String, title: String, album: String, seconds: Double): Lyrics? {
        val exact = (get("get", "artist_name" to artist, "track_name" to title, "album_name" to album, "duration" to if (seconds > 0) Math.round(seconds).toString() else "") as? JsonObject)
        exact?.let(::timed)?.let { return it }
        if (exact != null && exact.flag("instrumental")) return SILENT
        // Other names for the same recording, best first.
        val name = CoverSearch.core(title)
        val others = (get("search", "artist_name" to artist, "track_name" to name) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
            .filter { CoverSearch.plain(CoverSearch.core(it.text("trackName").orEmpty())) == CoverSearch.plain(name) && CoverSearch.same(it.text("artistName").orEmpty(), artist) }
            .sortedBy { if (seconds > 0) abs(it.length() - seconds) else 0.0 }
        val sameLength = others.filter { seconds <= 0 || abs(it.length() - seconds) <= CLOSE_SECONDS }
        sameLength.firstNotNullOfOrNull(::timed)?.let { return it }
        // Timed lines of a longer or shorter version would run off, so only the words are used.
        (listOfNotNull(exact) + others).firstNotNullOfOrNull { it.text("plainLyrics")?.let(Lyrics::plain) }?.let { return it }
        return if (sameLength.any { it.flag("instrumental") }) SILENT else null
    }

    private fun timed(o: JsonObject) = o.text("syncedLyrics")?.let(Lyrics::timed)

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
        val SILENT = Lyrics(emptyList(), timed = false, instrumental = true)
        val GUESTS = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s.*$|\s*;.*$""", RegexOption.IGNORE_CASE)
        fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.lowercase().toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }
}
