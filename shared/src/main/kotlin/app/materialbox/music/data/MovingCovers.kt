package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** What the sync server found for an album: a square and a tall clip, and which album it thinks they belong to. */
@Serializable data class FoundClips(val url: String? = null, @SerialName("url_tall") val tall: String? = null, val artist: String? = null, val album: String? = null)

/**
 * Short looping clips that some albums have as a cover. The sync server finds them, the clip itself comes
 * straight from Apple, and it's kept here so it's only downloaded once. An album without one keeps its cover.
 */
class MovingCovers(
    private val http: OkHttpClient, private val dir: File, private val most: Long = MOST_BYTES, private val now: () -> Long = System::currentTimeMillis,
    private val trusted: (HttpUrl) -> Boolean = { it.isHttps && it.host == "mvod.itunes.apple.com" },
    /** Null when the server knows of none. */
    private val ask: suspend (artist: String, album: String) -> FoundClips?,
) {
    @Serializable private class Answer(val square: String? = null, val tall: String? = null, val at: Long)

    private val json = Json { ignoreUnknownKeys = true }
    private val answersFile = File(dir, "answers.json")
    private var answers: MutableMap<String, Answer>? = null
    private val lock = Mutex()
    private var quietUntil = 0L
    private val _problem = MutableStateFlow<String?>(null)
    /** Why nothing could be looked up the last time, for the settings. */
    val problem: StateFlow<String?> = _problem

    val bytes: Long get() = clips().sumOf { it.length() }
    fun clear() { clips().forEach { it.delete() } }
    /** One that was found since the app was opened, right away. */
    fun seen(artist: String, album: String, tall: Boolean): File? = seen["$artist\n$album\n$tall"]?.takeIf { it.exists() }
    private val seen = ConcurrentHashMap<String, File>()
    private fun clips() = dir.listFiles { f -> f.name.endsWith(".mp4") }.orEmpty()

    /** The clip as a file, or null. Only downloads it when [mayLoad] says so, but one that's here already always plays. */
    suspend fun find(artist: String, album: String, tall: Boolean, mayLoad: () -> Boolean): File? {
        if (artist.isBlank() || album.isBlank()) return null
        return (seen(artist, album, tall) ?: lock.withLock {
            val key = CoverSearch.plain(mainArtist(artist)) + "/" + CoverSearch.plain(album)
            val answer = answer(key) ?: if (mayLoad() && now() >= quietUntil) lookUp(key, artist, album) else null
            val address = (if (tall) answer?.tall ?: answer?.square else answer?.square ?: answer?.tall) ?: return@withLock null
            runInterruptible(Dispatchers.IO) {
                val file = File(dir, "${name(address)}.mp4")
                // The ones that weren't seen for longest are removed first.
                if (file.exists()) return@runInterruptible file.also { it.setLastModified(now()) }
                if (!mayLoad() || now() < quietUntil) return@runInterruptible null
                try { load(address, file); file } catch (e: IOException) {
                    if (Thread.interrupted()) throw InterruptedException()
                    quietUntil = now() + PAUSE; null
                }
            }
        })?.also { seen["$artist\n$album\n$tall"] = it }
    }

    /** Asks about something that doesn't exist, only to see whether the server can look at all. Sets [problem]. */
    suspend fun check() = lock.withLock { quietUntil = 0; attempt { ask("MB Music", "Is anyone there") }.also { _problem.value = it.exceptionOrNull()?.message }; Unit }

    private suspend fun lookUp(key: String, artist: String, album: String): Answer? {
        val found = attempt {
            // Some editions are only listed under the short name. A new recording ("Taylor's Version") is another album.
            listOfNotNull(album, CoverSearch.core(album).takeIf { it != album && !album.contains("version", ignoreCase = true) }).firstNotNullOfOrNull { title ->
                ask(artist, title)?.takeIf { (it.artist == null || CoverSearch.same(it.artist, mainArtist(artist))) && (it.album == null || CoverSearch.plain(it.album) == CoverSearch.plain(title) || sameTitle(it.album, title) && !(it.album + title).contains("version", ignoreCase = true)) }
            }
        }
        _problem.value = found.exceptionOrNull()?.message
        if (found.isFailure) { quietUntil = now() + PAUSE; return null }
        val clips = found.getOrNull()
        return Answer(clips?.url, clips?.tall, now()).also { a -> runInterruptible(Dispatchers.IO) { answers!![key] = a; write() } }
    }

    private suspend fun answer(key: String): Answer? {
        val all = answers ?: runInterruptible(Dispatchers.IO) {
            runCatching { json.decodeFromString(MapSerializer(String.serializer(), Answer.serializer()), answersFile.readText()) }.getOrNull().orEmpty().toMutableMap()
        }.also { answers = it }
        // An album can get a clip later, and an address can stop working.
        return all[key]?.takeIf { now() - it.at < if (it.square == null && it.tall == null) NONE_FOR else FOUND_FOR }
    }

    private fun write() {
        val all = answers!!
        if (all.size > 3000) all.entries.sortedBy { it.value.at }.take(1000).forEach { all.remove(it.key) }
        runCatching { answersFile.writeWhole(json.encodeToString(MapSerializer(String.serializer(), Answer.serializer()), all).toByteArray()) }
    }

    private fun load(address: String, to: File) {
        val list = url(address)
        val media = url(Clips.pick(text(list)) ?: throw IOException("No version of this clip fits"), list)
        val video = url(Clips.file(text(media)) ?: throw IOException("This clip isn't a single file"), media)
        dir.mkdirs()
        val part = File(dir, "clip.part")
        try {
            get(video).use { r ->
                part.outputStream().use { out ->
                    val source = r.body.byteStream(); val buffer = ByteArray(64 * 1024); var all = 0L
                    while (true) { val n = source.read(buffer); if (n < 0) break; all += n; if (all > LARGEST) throw IOException("This clip is too large"); out.write(buffer, 0, n) }
                }
            }
            if (!Clips.fromStart(part) || !part.renameTo(to)) throw IOException("This clip can't be played")
        } finally { part.delete() }
        to.setLastModified(now())
        var left = bytes - most
        for (f in clips().filter { it != to }.sortedBy { it.lastModified() }) { if (left <= 0) break; left -= f.length(); f.delete() }
    }

    private fun url(address: String, from: HttpUrl? = null) = (if (from == null) address.toHttpUrlOrNull() else from.resolve(address))?.takeIf(trusted) ?: throw IOException("Not where these clips come from")
    private fun text(url: HttpUrl) = get(url).use { r -> r.body.source().let { it.request(MOST_TEXT + 1); if (it.buffer.size > MOST_TEXT) throw IOException("That's no list of clips"); it.buffer.readUtf8() } }
    private fun get(url: HttpUrl) = http.newCall(Request.Builder().url(url).build()).execute().also { if (!it.isSuccessful) { it.close(); throw IOException("Got ${it.code} for a clip") } }
    private fun name(address: String) = java.security.MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MOST_BYTES = 300L * 1024 * 1024
        const val LARGEST = 40L * 1024 * 1024
        const val MOST_TEXT = 512L * 1024
        const val DAY = 24 * 60 * 60 * 1000L
        const val NONE_FOR = 14 * DAY
        const val FOUND_FOR = 60 * DAY
        /** How long to leave it after something went wrong. */
        const val PAUSE = 5 * 60 * 1000L
    }
}

/** Reads the lists Apple publishes a clip with (HLS), and makes its file one that can be repeated. */
internal object Clips {
    /** Sharp enough for a phone, at 7 to 9 MB for 20 seconds. */
    private const val BITRATE = 3_200_000L

    /** The best version in the format every phone can play. */
    fun pick(list: String): String? {
        val lines = list.lines()
        return lines.withIndex().filter { it.value.startsWith("#EXT-X-STREAM-INF:") }.mapNotNull { (i, line) ->
            val about = line.substringAfter(':')
            fun of(name: String) = Regex("(?:^|,)$name=(\"[^\"]*\"|[^,]*)").find(about)?.groupValues?.get(1)?.trim('"')
            if (of("CODECS")?.startsWith("avc1") != true || of("VIDEO-RANGE").let { it != null && it != "SDR" }) return@mapNotNull null
            val rate = (of("AVERAGE-BANDWIDTH") ?: of("BANDWIDTH"))?.toLongOrNull() ?: return@mapNotNull null
            rate to (lines.drop(i + 1).firstOrNull { it.isNotBlank() }?.takeIf { !it.startsWith("#") }?.trim() ?: return@mapNotNull null)
        }.let { all -> all.filter { it.first <= BITRATE }.maxByOrNull { it.first } ?: all.minByOrNull { it.first } }?.second
    }

    /** Apple's clips are cut into pieces of one file. Null if this one isn't. */
    fun file(list: String): String? {
        if ("#EXT-X-KEY" in list || "#EXT-X-ENDLIST" !in list) return null
        val start = Regex("#EXT-X-MAP:.*?URI=\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.toList().singleOrNull() ?: return null
        return start.takeIf { list.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim() }.distinct() == listOf(it) }
    }

    /**
     * The times in these files begin at 10 seconds, which would be a pause each time round. This moves them
     * to 0. False when the file isn't laid out as expected.
     */
    fun fromStart(file: File): Boolean = try {
        RandomAccessFile(file, "rw").use { f ->
            val times = ArrayList<Pair<Long, Boolean>>()
            var video = false
            f.boxes(0, f.length()) { type, from, to ->
                if (type == "moov") video = true
                if (type == "moof") {
                    var tracks = 0
                    f.boxes(from, to) { t, a, b -> if (t == "traf") { tracks++; f.boxes(a, b) { u, at, _ -> if (u == "tfdt") { f.seek(at); times += at + 4 to (f.readInt() ushr 24 == 1) } } } }
                    if (tracks != 1) throw IOException("More than one track")
                }
            }
            fun time(at: Pair<Long, Boolean>): Long { f.seek(at.first); return if (at.second) f.readLong() else f.readInt().toLong() and 0xffffffffL }
            if (!video || times.isEmpty()) return false
            val first = time(times[0])
            for (at in times) { val t = time(at) - first; if (t < 0) return false; f.seek(at.first); if (at.second) f.writeLong(t) else f.writeInt(t.toInt()) }
            true
        }
    } catch (_: IOException) { false }

    private fun RandomAccessFile.boxes(from: Long, to: Long, each: (type: String, from: Long, to: Long) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            seek(at)
            val short = readInt().toLong() and 0xffffffffL
            val type = ByteArray(4).also(::readFully).toString(Charsets.ISO_8859_1)
            val size = if (short == 1L) readLong() else if (short == 0L) to - at else short
            val head = if (short == 1L) 16 else 8
            if (size < head || at + size > to) throw IOException("A broken file")
            each(type, at + head, at + size)
            at += size
        }
    }
}
