package app.materialbox.music.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays the end of one song together with the beginning of the next.
 *
 * The player hands over one song after the other. Near the end of a song this takes in a little more than it gives out,
 * until it's holding the last seconds of it. When the next song arrives, it gives out both together, and the player counts
 * the next one as playing from there. The speaker never has to wait, because it always gets as much as before.
 *
 * Runs on the player's own thread, except for [plan] and [on].
 */
@OptIn(UnstableApi::class)
class BlendProcessor : BaseAudioProcessor() {
    /** The last [ms] of [song], which is [lengthMs] long, are to blend into the next one. */
    data class Plan(val song: String, val next: String, val ms: Long, val lengthMs: Long)
    @Volatile var plan: Plan? = null
    /** Whether songs blend at all. */
    @Volatile var on = false

    private var channels = 0
    private var resampler: Resampler? = null
    // Only used once the player starts with the new format.
    private var nextResampler: Resampler? = null
    private var input = FloatArray(0)
    private var sound = FloatArray(0)

    private var song: String? = null
    private var startMs = 0L
    private var frames = 0L

    /** The end of the song, first in, first out. */
    private var held = Fifo(0, 1)
    /** How many frames it should hold, and how many more it takes in for each one it gives out. */
    private var goal = 0
    private var more = 0.0
    private var owed = 0.0

    // While two songs play: what's left of the one before is in [held].
    private var mixing = 0
    private var mixed = 0
    private var limit = 1f
    private var release = 0f

    /** The speaker was let go of, so the next song can have it the way it likes. */
    private var free = true
    /** No song follows. */
    private var last = false
    /** What's held is played by itself, because the next song can't be mixed into it. */
    private var alone = false
    private var ending = false

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(format)
        val now = outputAudioFormat
        // Another kind of sound would mean closing the speaker and opening it again, so the next song is made to fit.
        // It stays like that until the music is interrupted anyway.
        val keep = !free && now.sampleRate > 0 && format.channelCount <= 2 && now.channelCount == 2 && (format == inputAudioFormat || keeping())
        val to = if (keep) now else AudioProcessor.AudioFormat(format.sampleRate, if (on) maxOf(2, format.channelCount) else format.channelCount, C.ENCODING_PCM_FLOAT)
        alone = !keep
        nextResampler = when {
            to.sampleRate == format.sampleRate -> null
            format == inputAudioFormat -> resampler
            else -> Resampler(format.sampleRate, to.sampleRate, to.channelCount)
        }
        return to
    }

    private fun keeping() = held.size > 0 && mixing == 0 && !last && plan?.song == song

    /** The player starts from somewhere else, so nothing of what came before is to be heard. */
    private fun cut() { drop(); resampler?.clear(); limit = 1f; free = true }
    private fun drop() { held = Fifo(0, 1); tail = FloatArray(0); goal = 0; mixing = 0; mixed = 0 }

    override fun onFlush(metadata: AudioProcessor.StreamMetadata) {
        if (inputAudioFormat.sampleRate <= 0) return
        channels = outputAudioFormat.channelCount; release = 1 - exp(-1f / (outputAudioFormat.sampleRate * 0.12f))
        resampler = nextResampler
        val id = metadata.periodUid?.let { uid -> runCatching { metadata.timeline.getWindow(metadata.timeline.getPeriodByUid(uid, Timeline.Period()).windowIndex, Timeline.Window()) }.getOrNull() }?.mediaItem?.mediaId
        if (id != null && id != song) {
            // The next song: what's left of the one before is mixed into its beginning.
            if (held.size > 0) { mixing = held.size; mixed = 0; goal = 0 } else drop()
            song = id
        }
        startMs = metadata.positionOffsetUs / 1000; frames = 0
        last = false; alone = false; ending = false
    }

    override fun onQueueEndOfStream() {
        // Between two songs the player finishes a second time, before anything of the next one came in.
        val between = mixing > 0 && frames == 0L && !last
        if (alone || !keeping() && !between) { goal = 0; ending = true }
    }

    // Without a next song, the rest is played as it is.
    override fun getOutput(): ByteBuffer {
        if (ending && super.isEnded() && held.size > 0) {
            val n = minOf(held.size, 4096); val out = replaceOutputBuffer(n * channels * 4)
            sound = sound.fit(n * channels)
            if (mixing > 0) { sound.fill(0f, 0, n * channels); mix(sound, n) } else held.take(sound, n)
            for (i in 0 until n * channels) out.putFloat(sound[i])
            out.flip()
        }
        return super.getOutput()
    }
    override fun isEnded() = super.isEnded() && !(ending && held.size > 0)

    override fun queueInput(buffer: ByteBuffer) {
        val from = inputAudioFormat.channelCount; val got = buffer.remaining() / (4 * from)
        if (got == 0) return
        ending = false; free = false
        val before = frames; frames += got
        val p = plan
        if (goal == 0 && mixing == 0 && held.size == 0 && p != null && p.song == song) prepare(p, before)
        if (resampler == null && from == channels && goal == 0 && mixing == 0 && held.size == 0 && limit == 1f) { replaceOutputBuffer(buffer.remaining()).put(buffer).flip(); return }

        input = input.fit(got * channels)
        if (from == channels) for (i in 0 until got * channels) input[i] = buffer.getFloat()
        else for (i in 0 until got) { val v = buffer.getFloat(); input[i * 2] = v; input[i * 2 + 1] = v }
        val r = resampler; var n = got; val x: FloatArray
        if (r == null) x = input else { sound = sound.fit(r.most(got) * channels); n = r.run(input, got, sound); x = sound }

        var give = n
        if (mixing > 0) mix(x, n)
        else if (goal > 0 || held.size > 0) {
            held.add(x, n)
            if (goal > 0 && p?.song != song) goal = 0
            if (held.size - n < goal) { owed += n / (1 + more); give = maxOf(owed.toInt(), held.size - goal); owed -= owed.toInt() }
            held.take(x, give)
        }
        if (limit < 1f && mixing == 0) relax(x, give)
        val out = replaceOutputBuffer(give * channels * 4)
        for (i in 0 until give * channels) out.putFloat(x[i])
        out.flip()
    }

    /** Begins to hold back once it's time. When that's later than it should be, the songs blend for less long. */
    private fun prepare(p: Plan, heard: Long) {
        val rate = outputAudioFormat.sampleRate
        if (channels != 2) return
        val left = p.lengthMs - startMs - heard * 1000 / inputAudioFormat.sampleRate
        if (left <= 0 || left > p.ms * 2) return
        val ms = minOf(p.ms, left * 3 / 5)
        if (ms < SHORTEST) return
        goal = (ms * rate / 1000).toInt(); more = ms.toDouble() / (left - ms); owed = 0.0
        held = Fifo(goal, channels)
    }

    /** Adds the end of the song before to [x]. The two together stay as loud as each of them. */
    private fun mix(x: FloatArray, n: Int) {
        val c = minOf(n, held.size); if (tail.size < c * channels) tail = FloatArray(c * channels)
        held.take(tail, c)
        for (i in 0 until c) {
            val turn = PI / 2 * (mixed + i + 0.5) / mixing; val out = cos(turn).toFloat(); val into = sin(turn).toFloat()
            for (k in i * channels until (i + 1) * channels) x[k] = x[k] * into + tail[k] * out
            tame(x, i)
        }
        for (i in c until n) tame(x, i)
        mixed += c
        if (held.size == 0) drop()
    }
    private var tail = FloatArray(0)

    /** Two loud songs together could be more than the speaker can play. */
    private fun tame(x: FloatArray, i: Int) {
        var top = 0f
        for (k in i * channels until (i + 1) * channels) top = maxOf(top, abs(x[k]))
        val most = if (top > CEILING && limit < 1f || top > 1f) CEILING / top else 1f
        limit = if (most < limit) most else limit + (most - limit) * release
        for (k in i * channels until (i + 1) * channels) x[k] *= limit
    }
    /** Back to normal after that, slowly enough not to be heard. */
    private fun relax(x: FloatArray, n: Int) { for (i in 0 until n) tame(x, i); if (limit > 0.9999f) limit = 1f }

    override fun onReset() { cut(); last = false; ending = false; song = null; resampler = null; nextResampler = null; input = FloatArray(0); sound = FloatArray(0) }

    /** Tells it what only the speaker knows: when the music is interrupted, and when no song follows. */
    class Sink(sink: AudioSink, private val blend: BlendProcessor) : ForwardingAudioSink(sink) {
        override fun flush() { blend.cut(); super.flush() }
        override fun playToEndOfStream() { blend.last = true; super.playToEndOfStream() }
    }

    private class Fifo(most: Int, private val channels: Int) {
        private var data = FloatArray((most + 8192) * channels)
        private var start = 0
        var size = 0; private set
        private val room get() = data.size / channels

        fun add(x: FloatArray, n: Int) {
            if (size + n > room) { val all = FloatArray((size + n + 8192) * channels); copyTo(all, size); data = all; start = 0 }
            val at = (start + size) % room; val first = minOf(n, room - at)
            x.copyInto(data, at * channels, 0, first * channels); x.copyInto(data, 0, first * channels, n * channels); size += n
        }
        fun take(x: FloatArray, n: Int) { copyTo(x, n); start = (start + n) % maxOf(room, 1); size -= n }
        private fun copyTo(x: FloatArray, n: Int) {
            val first = minOf(n, room - start)
            data.copyInto(x, 0, start * channels, (start + first) * channels); data.copyInto(x, first * channels, 0, (n - first) * channels)
        }
    }

    private companion object {
        const val CEILING = 0.98f
        const val SHORTEST = 300L
        fun FloatArray.fit(size: Int) = if (this.size >= size) this else FloatArray(size)
    }
}
