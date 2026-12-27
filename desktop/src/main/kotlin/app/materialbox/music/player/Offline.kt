package app.materialbox.music.player

import app.materialbox.music.data.Addons
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.Quality
import app.materialbox.music.data.Song
import app.materialbox.music.data.attempt
import app.materialbox.music.data.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Songs downloaded to the PC, as ordinary files: Artist/Album/01 Title.flac in a folder of your choice, which may be on
 * another drive. When that drive isn't connected, they play from the internet instead.
 */
class Offline(
    private val index: File, private val folder: () -> File, private val source: SongSource, private val song: (String) -> Song?, private val scope: CoroutineScope,
    /** A song that was played as a whole doesn't have to be downloaded again. */
    private val played: (String, Quality) -> File? = { _, _ -> null }, private val quality: () -> Quality = { Quality.LOSSLESS }, private val addons: Addons,
) {
    @Serializable private data class Entry(val path: String, val done: Boolean = false)
    private class Failure(message: String) : IOException(message)

    private var entries = emptyMap<String, Entry>()
    private val _songs = MutableStateFlow<Map<String, Saved>>(emptyMap())
    val songs: StateFlow<Map<String, Saved>> = _songs
    val bytes: Long get() = entries.values.sumOf { File(it.path).length() }

    private val jobs = HashMap<String, Job>()
    private val two = Semaphore(2)
    private val disk = Dispatchers.IO.limitedParallelism(1)

    fun file(id: String): File? = entries[id]?.takeIf { it.done }?.let { File(it.path) }?.takeIf { it.isFile }

    /** Reads what's already here, and carries on with what wasn't finished. */
    suspend fun load() {
        entries = attempt { withContext(Dispatchers.IO) { Json.decodeFromString(FORMAT, index.readText()) } }.getOrDefault(emptyMap())
        _songs.value = entries.mapValues { Saved(it.value.done, if (it.value.done) 1f else 0f) }
        entries.filterValues { !it.done }.keys.forEach(::start)
    }

    fun download(ids: List<String>) {
        val wanted = ids.filter { _songs.value[it].let { s -> s == null || s.failed } }.ifEmpty { return }
        _songs.update { it + wanted.associateWith { Saved(false) } }
        for (id in wanted) if (id !in entries) entries = entries + (id to Entry(place(id).path))
        save()
        wanted.forEach(::start)
    }

    private fun start(id: String) {
        jobs[id] = scope.launch {
            two.withPermit {
                var tries = 0
                while (true) {
                    val ok = attempt { fetch(id) }
                    ok.getOrNull()?.let { f -> entries[id]?.let { entries = entries + (id to it.copy(path = f.path)) } }
                    if (ok.isSuccess) break
                    if (ok.exceptionOrNull() is Refused || ok.exceptionOrNull() is Failure || ++tries >= 4) { _songs.update { it + (id to Saved(false, failed = true)) }; return@launch }
                    delay(3_000L * tries)
                }
            }
            entries[id]?.let { entries = entries + (id to it.copy(done = true)) }
            _songs.update { it + (id to Saved(true, 1f)) }
            save()
        }.also { job -> job.invokeOnCompletion { scope.launch { if (jobs[id] === job) jobs.remove(id) } } }
    }

    /** Goes on where an earlier try stopped. */
    private suspend fun fetch(id: String): File? = withContext(Dispatchers.IO) {
        val to = File(entries[id]?.path ?: return@withContext null)
        if (to.isFile) return@withContext to
        to.parentFile.mkdirs()
        if (!to.parentFile.isDirectory) throw Failure("The folder isn't there")
        val part = File(to.path + ".part")
        val have = part.length(); val quality = quality()
        played(id, quality)?.let { it.copyTo(part, overwrite = true); return@withContext finish(part, to) }
        val opened = try { source.open(id, have, quality, if (have > 0) addons.savedAs(id) else null) } catch (e: Refused) {
            // All of it was already here.
            if (e.code == 416 && have > 0) return@withContext finish(part, to) else throw e
        } catch (e: AddonException) {
            // The file it was begun with is gone, so the next try starts over.
            if (have > 0 && e.broken) part.delete()
            throw e
        }
        if (have == 0L) addons.setSavedAs(id, opened.file)
        opened.answer.use {
            val size = it.body.contentLength().let { left -> if (left < 0) -1 else if (it.code == 206) have + left else left }
            if (size > 0 && to.parentFile.usableSpace < size - have) throw Failure("The drive is full")
            RandomAccessFile(part, "rw").use { out ->
                out.seek(have)
                val buffer = ByteArray(64 * 1024); var at = have; var shown = 0L
                while (true) {
                    ensureActive()
                    val n = runInterruptible { it.body.byteStream().read(buffer) }
                    if (n < 0) break
                    out.write(buffer, 0, n); at += n
                    if (size > 0 && System.nanoTime() - shown > 500_000_000) { shown = System.nanoTime(); _songs.update { s -> if (id in s) s + (id to Saved(false, at.toFloat() / size)) else s } }
                }
                if (size > 0 && at < size) throw IOException("Cut off")
            }
        }
        finish(part, to)
    }

    /** The name says what the file is. An addon's song can turn out to be another kind than expected. */
    private fun finish(part: File, to: File): File {
        val kind = part.inputStream().use { kind(it.readNBytes(12)) }
        val name = if (kind == null || kind == to.extension) to else File(to.parentFile, "${to.nameWithoutExtension}.$kind").takeIf { !it.exists() } ?: to
        if (!part.renameTo(name)) throw IOException("Couldn't save the song")
        return name
    }

    private fun place(id: String): File {
        val s = song(id)
        val taken = entries.values.map { it.path.lowercase() }.toSet()
        val dir = File(File(folder(), clean(s?.artist?.takeIf { it.isNotBlank() } ?: "Unknown artist")), clean(s?.album?.ifBlank { null } ?: "Unknown album"))
        val number = s?.track?.let { t -> (s.disc?.takeIf { it > 1 }?.let { "$it-" } ?: "") + "%02d ".format(t) }.orEmpty()
        val end = "." + (s?.format?.lowercase()?.filter { it.isLetterOrDigit() }?.ifEmpty { null } ?: "music")
        return generateSequence(1) { it + 1 }.map { n -> File(dir, clean(number + (s?.title ?: id)) + (if (n > 1) " ($n)" else "") + end) }.first { it.path.lowercase() !in taken && !it.exists() }
    }

    fun remove(ids: List<String>) {
        val gone = ids.mapNotNull { id -> entries[id]?.let { id to it } }
        val running = ids.mapNotNull { jobs.remove(it) }
        running.forEach { it.cancel() }
        entries = entries - ids.toSet()
        _songs.update { it - ids.toSet() }
        save()
        scope.launch(disk) {
            running.forEach { it.join() }
            for ((_, e) in gone) {
                val f = File(e.path)
                File(e.path + ".part").delete()
                // Windows keeps a file while something is reading it, like a virus scanner.
                for (again in 0..20) { if (f.delete() || !f.exists()) break; delay(500) }
                // The album's folder and the artist's, but only when nothing else is in them.
                f.parentFile?.let { album -> if (album.list()?.isEmpty() == true && album.delete()) album.parentFile?.takeIf { it.list()?.isEmpty() == true }?.delete() }
            }
        }
    }

    fun removeAll() = remove(entries.keys.toList())

    /** For tests of the screens, where nothing is really downloaded. */
    internal fun pretend(now: Map<String, Saved>) { _songs.value = now }

    private fun save() { val now = entries; scope.launch(disk) { runCatching { index.writeWhole(Json.encodeToString(FORMAT, now).toByteArray()) } } }

    companion object {
        private val FORMAT = MapSerializer(String.serializer(), Entry.serializer())
        private val DEVICES = Regex("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?")

        /** The ending for a sound file that starts like this. */
        internal fun kind(start: ByteArray): String? {
            fun at(i: Int, text: String) = start.size >= i + text.length && text.indices.all { start[i + it] == text[it].code.toByte() }
            return when {
                at(0, "fLaC") -> "flac"; at(0, "ID3") -> "mp3"; at(0, "OggS") -> "ogg"; at(0, "RIFF") && at(8, "WAVE") -> "wav"; at(4, "ftyp") -> "m4a"
                start.size > 1 && start[0] == 0xFF.toByte() && start[1].toInt() and 0xE6 == 0xE2 -> "mp3"
                else -> null
            }
        }

        /** A name Windows accepts for a file or folder. */
        internal fun clean(name: String): String {
            val s = name.map { if (it < ' ' || it in "<>:\"/\\|?*") '_' else it }.joinToString("").trim().take(90).trim().trimEnd('.').trimEnd()
            return if (s.isEmpty()) "_" else if (DEVICES.matches(s)) "_$s" else s
        }
    }
}
