package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A word, or a part of one, and when it's sung. The space after it belongs to it. Not everyone says when it [end]s. */
@Serializable
data class LyricWord(val ms: Long, val text: String, val end: Long? = null)

/** A line of a song. An empty [text] is a stretch without words. [words] together are the line, when their times are known. */
@Serializable
data class LyricLine(
    val ms: Long, val text: String, val words: List<LyricWord> = emptyList(),
    /** When it's over, which can be after the next line has begun. */ val end: Long? = null,
    /** Sung by someone other than the main singer. */ val guest: Boolean = false,
) {
    /** From when to when each of the [words] is sung, one after the other. [until] is when the last one has to be over. */
    fun sungAt(until: Long): List<LongRange> {
        var before = 0L
        return words.mapIndexed { i, w ->
            val start = maxOf(w.ms, before); val next = maxOf(start, words.getOrNull(i + 1)?.ms ?: until)
            // Without an end it's sung until the next one, or for as long as a word like that takes.
            val end = w.end ?: if (i < words.lastIndex) start + LONGEST_MS else start + (w.text.length * LETTER_MS).coerceIn(300, LONGEST_MS)
            before = end.coerceIn(start, next); start..before
        }
    }

    private companion object { const val LONGEST_MS = 1_200L; const val LETTER_MS = 90L }
}

@Serializable
data class Lyrics(val lines: List<LyricLine>, /** Whether the lines know when they're sung. */ val timed: Boolean, val instrumental: Boolean = false, /** Which service they're from. */ val source: String? = null) {
    val byWord get() = lines.any { it.words.isNotEmpty() }

    /** The line being sung at [ms], or -1 before the first. */
    fun at(ms: Long) = lines.indexOfLast { it.ms <= ms }

    /** Whether more than one singer takes turns. */
    val duet get() = lines.any { it.guest }

    /** When line [i] is over: at the next one, unless it's known to go on. */
    fun until(i: Int) = maxOf(lines.getOrNull(i + 1)?.ms ?: Long.MAX_VALUE, lines[i].end ?: 0)

    /** The lines being sung at [ms]: the newest, which counts from [early] before it begins, and those before it that still go on. */
    fun singing(ms: Long, early: Long): List<Int> {
        val newest = at(ms + early); if (newest < 0) return emptyList()
        // Singers often run a little into the next line. That isn't singing together.
        return (maxOf(0, newest - TOGETHER) until newest).filter { i -> lines[i].end.let { it != null && it > ms && it - lines[i + 1].ms >= OVERLAP_MS } } + newest
    }

    /** Whether a word is sung about now. */
    fun sungAround(ms: Long) = singing(ms, 300).any { i -> lines[i].words.isNotEmpty() && ms < lines[i].sungAt(until(i)).last().last + 700 }

    companion object {
        private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
        private val WORD_TIME = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
        private val SPACES = Regex("""\s+""")
        /** Shorter pauses than this aren't worth showing. */
        private const val BREAK_MS = 4_000L
        private const val OVERLAP_MS = 300L
        /** More lines than this are never sung over another one. */
        private const val TOGETHER = 6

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
                val words = if (times.size == 1) words(rest, offset) else emptyList()
                times.map { LyricLine((it - offset).coerceAtLeast(0), words.joinToString("") { w -> w.text }.ifEmpty { rest.replace(WORD_TIME, "").replace(SPACES, " ").trim() }, words) }
            }.sortedBy { it.ms }
            return arranged(all)
        }

        /** Lines in order, with the pauses worth showing and without the others. Null when there are no words at all. */
        internal fun arranged(all: List<LyricLine>): Lyrics? {
            if (all.none { it.text.isNotEmpty() }) return null
            val withStart = if (all.first().ms >= BREAK_MS && all.first().text.isNotEmpty()) listOf(LyricLine(0, "")) + all else all
            val lines = withStart.filterIndexed { i, l ->
                val next = withStart.drop(i + 1).firstOrNull { it.text.isNotEmpty() }
                l.text.isNotEmpty() || next != null && next.ms - l.ms >= BREAK_MS && withStart.getOrNull(i - 1)?.text != ""
            }
            return Lyrics(lines, timed = true)
        }

        /** "<00:06.00> By <00:06.40> word". Empty when the line isn't timed that way from its start. */
        private fun words(line: String, offset: Long): List<LyricWord> {
            val times = WORD_TIME.findAll(line).toList()
            if (times.size < 2 || line.substring(0, times.first().range.first).isNotBlank()) return emptyList()
            return times.mapIndexedNotNull { i, m ->
                fun text(i: Int) = line.substring(times[i].range.last + 1, times.getOrNull(i + 1)?.range?.first ?: line.length).trimStart()
                // A time without a word after it is where the one before ends.
                val end = if (i < times.lastIndex && text(i + 1).isEmpty()) ms(times[i + 1], offset) else null
                text(i).ifEmpty { null }?.let { LyricWord(ms(m, offset), it, end) }
            }.tidy()
        }
        private fun ms(time: MatchResult, offset: Long): Long {
            val (min, sec, part) = time.destructured
            return (min.toLong() * 60_000 + sec.toLong() * 1000 + (if (part.isEmpty()) 0 else part.padEnd(3, '0').toLong()) - offset).coerceAtLeast(0)
        }

        /** Single spaces, and none at the end of the line. */
        internal fun List<LyricWord>.tidy(): List<LyricWord> {
            val out = ArrayList<LyricWord>()
            forEach { w ->
                val text = w.text.replace(SPACES, " ").let { if (out.isEmpty() || out.last().text.endsWith(" ")) it.trimStart() else it }
                if (text.isNotEmpty()) out += w.copy(text = text)
            }
            return out.mapIndexed { i, w -> if (i == out.lastIndex) w.copy(text = w.text.trimEnd()) else w }.filter { it.text.isNotEmpty() }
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
 * Finds lyrics in free public collections and keeps what it found on the phone. All of them are asked at the
 * same time. Anyone can add to them, and words sometimes end up under another song with the same name. So
 * they're only shown without asking when name, artist and length fit, no line comes after the song's end, and
 * everything else that fits, from any of the collections, has the same words.
 */
class LyricsFinder(
    private val dir: File, private val collections: List<LyricsCollection>, private val now: () -> Long = System::currentTimeMillis,
    /** Addons that have lyrics. */
    private val more: () -> List<LyricsCollection> = { emptyList() },
    /** The names of the collections someone doesn't want asked. */
    private val off: () -> Set<String> = { emptySet() },
) {
    @Serializable
    private data class Kept(val lyrics: Lyrics?, val at: Long, val unsure: Boolean = false, /** Picked by hand, so it stays. */ val chosen: Boolean = false, val rules: Int = 0, /** Which collections were asked. */ val asked: Set<String> = emptySet())

    private val _changes = MutableStateFlow(0)
    /** Goes up when other lyrics were chosen. */
    val changes: StateFlow<Int> = _changes

    private fun on() = off().let { no -> collections.filter { it.name !in no } } + more()

    /** Throws when none of the collections can be reached. [durationMs] tells different recordings apart; 0 when it isn't known. */
    suspend fun find(artist: String, title: String, album: String, durationMs: Long): FoundLyrics = withContext(Dispatchers.IO) {
        val file = file(artist, title, album); val on = on()
        val kept = if (file.exists()) runCatching { Json.decodeFromString(Kept.serializer(), file.readText()) }.getOrNull() else null
        val upToDate = kept != null && (kept.rules == RULES || kept.rules == RULES - 1 && kept.lyrics?.byWord != true)
        if (kept != null && (kept.chosen || upToDate && (kept.lyrics != null && (kept.lyrics.byWord || more().all { it.name in kept.asked }) || kept.lyrics == null && now() - kept.at < TRY_AGAIN_MS && kept.asked.containsAll(on.map { it.name })))) return@withContext FoundLyrics(kept.lyrics, kept.unsure)
        if (on.isEmpty()) return@withContext FoundLyrics(null)
        val song = LyricsQuery(main(artist), title, album, durationMs / 1000.0)
        // What's kept is still right, only without everything that's known by now.
        val answers = try { everyone(on) { it.find(song) } } catch (e: IOException) { return@withContext kept?.takeIf { it.rules >= RULES - 1 }?.lyrics?.let { FoundLyrics(it) } ?: throw e }
        // An addon that was added since can improve on what was there, but not take it away.
        val found = judge(answers.flatMap { it.getOrDefault(emptyList()) }.filter { it.isOf(song) }, song.seconds).let { f -> if (f.lyrics == null && kept?.rules == RULES && kept.lyrics != null) FoundLyrics(kept.lyrics) else f }
        // Without the length less can be ruled out, so it's looked at again once that's known. The same goes when one of them didn't answer.
        if (found.lyrics != null || answers.all { it.isSuccess } && (durationMs > 0 || !found.unsure)) keep(file, Kept(found.lyrics, now(), found.unsure, rules = RULES, asked = on.map { it.name }.toSet()))
        found
    }

    /** Everything there is for these words, each text once, the ones that fit the song first. */
    suspend fun search(query: String, durationMs: Long): List<LyricsHit> = withContext(Dispatchers.IO) {
        val seconds = durationMs / 1000.0
        val all = everyone(on()) { it.search(query) }.flatMap { it.getOrDefault(emptyList()) }.filter { !it.instrumental && it.words.isNotEmpty() }
            .sortedWith(compareBy({ !it.fits(seconds) }, { it.runsOver(seconds) }, { it.timed?.byWord != true }, { it.timed == null }, { it.away(seconds) }))
        val texts = ArrayList<Map<String, Int>>()
        all.mapNotNull { e ->
            if (texts.any { alike(it, e.words) > 0.9 }) return@mapNotNull null
            texts += e.words
            // Timed lines of a much longer or shorter version would run off, so then it's only the words.
            val timed = e.timed.takeIf { (seconds <= 0 || e.away(seconds) <= LOOSE_SECONDS) && !e.runsOver(seconds) }
            val lyrics = timed ?: e.plain ?: e.timed?.let { l -> Lyrics(l.lines.map { LyricLine(0, it.text) }, timed = false, source = l.source) } ?: return@mapNotNull null
            LyricsHit(e.title, e.artist, e.album, (e.seconds * 1000).toLong(), lyrics)
        }
    }

    /** From now on these are the song's lyrics; null for none at all. */
    suspend fun choose(artist: String, title: String, album: String, lyrics: Lyrics?) {
        withContext(Dispatchers.IO) { keep(file(artist, title, album), Kept(lyrics, now(), chosen = true, rules = RULES)) }
        _changes.update { it + 1 }
    }

    /** Their answers. Throws when not a single one came. */
    private suspend fun everyone(on: List<LyricsCollection>, question: suspend (LyricsCollection) -> List<LyricsEntry>) = coroutineScope {
        on.map { c -> async { attempt { withTimeoutOrNull(PATIENCE_MS) { question(c) } ?: throw IOException("${c.name} took too long") } } }.awaitAll()
            .also { all -> if (all.isNotEmpty() && all.all { it.isFailure }) throw all.first().exceptionOrNull()!! }
    }

    private fun main(artist: String) = artist.replace(GUESTS, "").trim().ifEmpty { artist }
    private fun file(artist: String, title: String, album: String) = File(dir, hash("$artist\n$title\n$album"))
    private fun keep(file: File, what: Kept) {
        dir.mkdirs()
        runCatching { file.writeWhole(Json.encodeToString(Kept.serializer(), what).toByteArray()) }
    }

    private fun judge(all: List<LyricsEntry>, seconds: Double): FoundLyrics {
        val fit = all.filter { it.fits(seconds) && !it.runsOver(seconds) && (it.instrumental || it.words.isNotEmpty()) }
        val sung = fit.filter { !it.instrumental }
        if (sung.isEmpty()) return if (fit.isNotEmpty()) FoundLyrics(SILENT) else FoundLyrics(null, unsure = all.any { it.words.isNotEmpty() })
        val best = sung.sortedWith(compareBy({ it.timed?.byWord != true }, { it.timed == null }, { it.away(seconds) }))
        if (sung.any { alike(it.words, best.first().words) < SAME_WORDS }) return FoundLyrics(null, unsure = true)
        return FoundLyrics(best.firstNotNullOfOrNull { it.timed } ?: best.firstNotNullOfOrNull { it.plain })
    }

    /** 1 for the same words, 0 for nothing in common. */
    private fun alike(a: Map<String, Int>, b: Map<String, Int>) = 2.0 * a.entries.sumOf { (w, n) -> minOf(n, b[w] ?: 0) } / (a.values.sum() + b.values.sum()).coerceAtLeast(1)

    private companion object {
        const val TRY_AGAIN_MS = 7 * 86_400_000L
        const val PATIENCE_MS = 12_000L
        const val LOOSE_SECONDS = 10.0
        const val SAME_WORDS = 0.7
        /** Goes up when the rules change, so older finds are looked at again. Since 4, lines know when they end and who sings them. */
        const val RULES = 4
        val SILENT = Lyrics(emptyList(), timed = false, instrumental = true)
        val GUESTS = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s.*$|\s*;.*$""", RegexOption.IGNORE_CASE)
        fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.lowercase().toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }
}
