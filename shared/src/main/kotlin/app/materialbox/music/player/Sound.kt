package app.materialbox.music.player

import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Prefs
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Song
import app.materialbox.music.data.writeWhole
import java.io.File
import kotlin.math.log10
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * How loud a song is. [lufs] is the measure broadcasters and streaming services use (EBU R 128), and [peak] its loudest
 * moment, 1 being as loud as a file can get. [share] is how much of the song that was found out from.
 */
@Serializable
data class Loudness(val lufs: Float, val peak: Float = 1f, val share: Float = 1f, /** Of its whole album, when the file says so. */ val album: Loudness? = null)

/** What to do to a song: [gain] in dB. Unless it's [sure], it's a guess to start from. */
data class Level(val gain: Float, val sure: Boolean = true, /** Its loudness isn't known well enough yet. */ val measure: Boolean = false)

/**
 * What's done to the sound on this device: how loud each song is played, and the equalizer.
 *
 * A song keeps one level from start to end, so its own quiet and loud parts stay as they are. The level comes from what
 * the file says about itself, or from measuring while it plays for the first time. Songs of an album that play one after
 * another share the album's level, because some are meant to be quieter than others.
 */
class Sound(private val file: File, private val scope: CoroutineScope, private val settings: Settings, private val song: (String) -> Song?, private val now: () -> NowPlaying) {
    private val prefs: StateFlow<Prefs?> get() = settings.prefs
    private val known = MutableStateFlow<Map<String, Loudness>>(emptyMap())
    private val _equalizer = MutableStateFlow(Equalizer())
    val equalizer: StateFlow<Equalizer> = _equalizer
    private val even get() = prefs.value?.evenVolume != false

    private val _changes = MutableStateFlow(0)
    /** Goes up when a level or the equalizer might have changed. */
    val changes: StateFlow<Int> = _changes
    private fun changed() = _changes.update { it + 1 }

    suspend fun load() {
        val read = withContext(Dispatchers.IO) { runCatching { Json.decodeFromString(stored, file.readText()) }.getOrDefault(emptyMap()) }
        known.update { read + it }; changed()
        scope.launch {
            // Unless it was already changed.
            _equalizer.compareAndSet(Equalizer(), prefs.filterNotNull().first().equalizer)
            prefs.map { it?.evenVolume }.distinctUntilChanged().collect { changed() }
        }
    }

    private var saving: Job? = null
    /** Heard right away, and saved once it stays like that for a moment. */
    fun set(to: Equalizer) {
        _equalizer.value = to; changed()
        saving?.cancel(); saving = scope.launch { delay(400); settings.setEqualizer(to) }
    }

    /** Whether more of [id] has to be heard to know how loud it is. */
    private fun unknown(id: String) = (known.value[id]?.share ?: 0f) < ENOUGH

    /** Remembers a loudness, unless something better is known already. */
    fun learn(id: String, loudness: Loudness) {
        if (!loudness.lufs.isFinite() || loudness.lufs !in -60f..10f || loudness.share < HALF) return
        val before = known.value[id]
        if (before == loudness || before != null && loudness.album == null && before.share >= loudness.share) return
        val all = known.updateAndGetMap { (it - id) + (id to loudness) }
        changed()
        scope.launch(disk) { runCatching { file.writeWhole(Json.encodeToString(stored, all).toByteArray()) } }
    }
    private fun MutableStateFlow<Map<String, Loudness>>.updateAndGetMap(change: (Map<String, Loudness>) -> Map<String, Loudness>): Map<String, Loudness> {
        while (true) { val old = value; val new = change(old).let { m -> if (m.size > KEPT) m.entries.drop(m.size - KEPT).associate { it.key to it.value } else m }; if (compareAndSet(old, new)) return new }
    }
    private val disk = Dispatchers.IO.limitedParallelism(1)

    /** For a song that played for the first time. [seconds] of it were heard. */
    fun measured(id: String, lufs: Float, peak: Float, seconds: Float, lengthMs: Long) {
        val length = lengthMs.takeIf { it > 0 } ?: song(id)?.durationMs?.takeIf { it > 0 } ?: return
        learn(id, Loudness(lufs, peak, (seconds * 1000 / length).coerceAtMost(1f)))
    }

    /** What a file says about its own loudness, by the names used in FLAC, MP3 and Opus files. */
    fun learnTags(id: String, tag: (String) -> String?) {
        fun number(name: String) = tag(name)?.trim()?.split(' ')?.first()?.toFloatOrNull()?.takeIf { it.isFinite() }
        fun read(of: String): Loudness? {
            val lufs = number("REPLAYGAIN_${of}_GAIN")?.let { REPLAY_GAIN - it } ?: number("R128_${of}_GAIN")?.let { R128 - it / 256 } ?: return null
            return Loudness(lufs, number("REPLAYGAIN_${of}_PEAK")?.takeIf { it > 0 } ?: 1f)
        }
        val track = read("TRACK"); val album = read("ALBUM")
        if (track != null || album != null) learn(id, (track ?: album!!).copy(album = album))
    }

    /** How to play [id] when it starts, or once more is known. */
    fun level(id: String): Level {
        val reserve = reserve(filters())
        if (!even) return Level(-reserve)
        val (l, sure) = find(id)
        return Level(gain(l) - reserve, sure, unknown(id))
    }

    private fun find(id: String): Pair<Loudness, Boolean> {
        val all = known.value; val own = all[id]; val s = song(id)
        val album = if (s == null || s.albumId == MusicParser.LOOSE) emptyList() else along(id, s)
        if (album.isNotEmpty()) {
            own?.album?.let { return it to true }
            val some = album.mapNotNull { a -> all[a.id]?.let { a to it } }
            if (some.size > 1 && some.size * 2 >= album.size) return mean(some) to true
        }
        if (own != null) return own to true
        // Songs of one album are usually alike, and most music of one collection is too.
        val alike = album.mapNotNull { all[it.id] }.ifEmpty { null }?.map { it.lufs } ?: all.values.map { it.lufs }
        return Loudness(alike.sorted().getOrNull(alike.size / 2) ?: USUAL) to false
    }

    /** The songs of the same album that are in the queue, if one of them plays right before or after this one. */
    private fun along(id: String, s: Song): List<Song> {
        val n = now(); val at = n.queue.indices.filter { n.queue[it] == id }
        if (n.shuffle || at.none { i -> listOf(i - 1, i + 1).any { j -> n.queue.getOrNull(j)?.takeIf { it != id }?.let(song)?.albumId == s.albumId } }) return emptyList()
        return n.queue.distinct().mapNotNull(song).filter { it.albumId == s.albumId }
    }

    private var made: Pair<Equalizer, List<Filter>>? = null
    /** What the equalizer consists of. Empty while it's off. */
    fun filters(): List<Filter> {
        val e = _equalizer.value
        made?.takeIf { it.first === e }?.let { return it.second }
        return (if (e.on) Filter.of(e) else emptyList()).also { made = e to it }
    }

    suspend fun clear() { known.value = emptyMap(); changed(); withContext(disk) { file.delete() } }

    companion object {
        /** What everything is brought to, in LUFS. Streaming services use the same. */
        const val TARGET = -14f
        /** How loud music made in the last decades usually is. */
        private const val USUAL = -9f
        private const val REPLAY_GAIN = -18f
        private const val R128 = -23f
        private const val HALF = 0.5f
        private const val ENOUGH = 0.9f
        private const val KEPT = 5_000
        private val stored = MapSerializer(String.serializer(), Loudness.serializer())

        /** Never so much that the loudest moment would be cut off. */
        fun gain(l: Loudness): Float = (TARGET - l.lufs).coerceAtMost(-20 * log10(l.peak.coerceAtLeast(0.01f))).coerceIn(-24f, 12f)

        /** Makes room for what the equalizer adds. Only half, because music rarely peaks just there, and a limiter catches it when it does. */
        fun reserve(filters: List<Filter>): Float = if (filters.isEmpty()) 0f else Filter.curve(filters, 60).max().coerceAtLeast(0f) / 2

        private fun mean(songs: List<Pair<Song, Loudness>>): Loudness {
            fun weight(s: Song) = s.durationMs.coerceAtLeast(30_000).toDouble()
            val power = songs.sumOf { (s, l) -> weight(s) * 10.0.pow(l.lufs / 10.0) } / songs.sumOf { weight(it.first) }
            return Loudness((10 * log10(power)).toFloat(), songs.maxOf { it.second.peak })
        }

        /**
         * Goes from a [guess] to what's been [measured] in the first [seconds] of a song. Down within a few seconds, because
         * too loud is what bothers. Up only slowly, because a quiet start says little about the rest.
         */
        fun settle(guess: Float, measured: Float, seconds: Float): Float {
            val by = measured - guess
            return guess + by * (if (by < 0) (seconds - 1) / 6 else (seconds - 5) / 85).coerceIn(0f, 1f)
        }
    }
}
