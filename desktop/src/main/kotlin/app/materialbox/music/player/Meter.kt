package app.materialbox.music.player

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

/** What's done to one song: its level, and the equalizer's filters. */
internal class Tune(val level: Level, val filters: List<Filter>, val measures: Boolean = level.measure) {
    @Volatile var gain = level.gain
    val shaped get() = filters.isNotEmpty()
    /** The limiter has to come after the level, so then it's part of the filters. */
    val outside get() = if (shaped) 0f else gain

    fun chain() = listOfNotNull(
        "@level:lavfi=[ebur128=metadata=1:peak=sample:dualmono=true]".takeIf { measures },
        if (shaped) filters.withIndex().joinToString(",", "@eq:lavfi=[aformat=sample_rates=32000|44100|48000|88200|96000|176400|192000|352800|384000,volume@gain=volume=${gain}dB:precision=double,", ",alimiter=limit=0.98:attack=5:release=80:level=disabled]") { (i, f) ->
            val name = when (f.kind) { Filter.Kind.LOW -> "lowshelf"; Filter.Kind.PEAK -> "equalizer"; Filter.Kind.HIGH -> "highshelf" }
            String.format(Locale.ROOT, "%s@b%d=f=%.2f:t=q:w=%.4f:g=%.3f", name, i, f.hz, f.q, f.gain)
        } else null,
    ).joinToString(",")
}

/** Finds out how loud songs are: from what their files say, and by listening along while one plays for the first time. */
internal class Meter(private val scope: CoroutineScope, private val sound: Sound, private val onTags: (String, (String) -> String?) -> Unit, private val player: Playing) {
    /** What it has to know about the player. */
    interface Playing {
        /** Goes up with every song that's opened. */
        val opened: Int
        val openedAt: Long
        val moving: Boolean
        val positionMs: Long
        val durationMs: Long
        fun engine(after: () -> Unit, block: (Mpv) -> Unit)
        fun engineIfRunning(block: (Mpv) -> Unit)
    }

    private var measuring: Job? = null
    /** Where in the song measuring began, and what it has come to. */
    private var heardFrom = 0L
    private var reading: Reading? = null
    /** From before a jump to another place, after which mpv starts measuring again. */
    private var earlier: Reading? = null
    private val heard get() = listOfNotNull(reading, earlier).maxByOrNull { it.seconds }
    /** It goes on from another place. */
    fun from(ms: Long) { earlier = heard; reading = null; heardFrom = ms }
    private class Reading(val lufs: Float, val peak: Float, val seconds: Float)

    /** The loudness a file names itself, if it does. */
    private fun ask(item: Item) = player.engineIfRunning { m ->
        fun read(of: String) = listOf("gain", "peak").mapNotNull { what -> m.get("current-tracks/audio/replaygain-$of-$what")?.jsonPrimitiveOrNull()?.contentOrNull?.let { "REPLAYGAIN_${of}_$what".uppercase() to it } }
        val track = read("track"); val album = read("album")
        // mpv repeats the song's own numbers when the file has none for the album.
        val found = (track + if (album.map { it.second } == track.map { it.second }) emptyList() else album).toMap()
        if (found.isNotEmpty()) scope.launch { onTags(item.id, found::get) }
    }

    /** Listens along while a song plays for the first time. */
    fun start(item: Item) {
        ask(item)
        measuring?.cancel(); reading = null; earlier = null; heardFrom = player.openedAt
        if (item.tune?.measures != true) return
        val at = player.opened
        measuring = scope.launch {
            while (player.opened == at) {
                delay(if ((heard?.seconds ?: 0f) < 90) 500 else 2_000)
                if (!player.moving) continue
                val answer = CompletableDeferred<JsonObject?>()
                player.engine(after = { answer.complete(null) }) { m -> answer.complete(m.get("af-metadata/level") as? JsonObject) }
                val said = answer.await() ?: continue
                fun number(name: String) = said["lavfi.r128.$name"]?.jsonPrimitiveOrNull()?.contentOrNull?.toFloatOrNull()?.takeIf { it.isFinite() }
                val lufs = number("I")?.takeIf { it > -70 } ?: continue
                // Some versions say it in dB.
                val peak = number("sample_peak")?.let { if (it <= 0) 10f.pow(it / 20) else it } ?: 1f
                val seconds = (player.positionMs - heardFrom) / 1000f
                if (player.opened != at || seconds <= 0) continue
                reading = Reading(lufs, peak, seconds)
                item.tune?.let { raise(it, settled(it.level, it.filters)) }
            }
        }
    }

    /** The song is over, or another one is about to play. */
    fun over(id: String?) {
        val r = heard ?: return
        reading = null; earlier = null; measuring?.cancel()
        if (id != null) sound.measured(id, r.lufs, r.peak, r.seconds, player.durationMs)
    }

    /** A guess is corrected by what has been heard since. */
    fun settled(level: Level, filters: List<Filter>): Float {
        val r = heard?.takeIf { !level.sure } ?: return level.gain
        return Sound.settle(level.gain, Sound.gain(Loudness(r.lufs, r.peak)) - Sound.reserve(filters), r.seconds)
    }

    fun raise(t: Tune, gain: Float) {
        if (abs(gain - t.gain) < 0.05f) return
        t.gain = gain
        player.engineIfRunning { m -> if (t.shaped) m.command("af-command", "eq", "volume", "${gain}dB", "volume@gain") else m.set("replaygain-fallback", gain) }
    }
}
