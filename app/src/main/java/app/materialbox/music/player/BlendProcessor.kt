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
    /** The last [ms] of [song], which is [lengthMs] long, are to blend into the next one, all the while or as [mix] says. */
    data class Plan(val song: String, val next: String, val ms: Long, val lengthMs: Long, val mix: Mix? = null)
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

    // Mixing on the beat: the song before changes its speed first, little by little, and later only one of the two has its bass.
    private var mix: Mix? = null
    private var bend: Stretch? = null
    /** How much went into [bend], and how much is still to come before the next song begins. */
    private var bent = 0L
    private var toGo = 0L
    private var pace = 1.0
    private var moved = FloatArray(0)
    private val chunk = FloatArray(2 * 2048)
    private var bassOut = Bass(44_100); private var bassInto = Bass(44_100)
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
    private fun drop() { held = Fifo(0, 1); tail = FloatArray(0); goal = 0; mixing = 0; mixed = 0; mix = null; bend = null; bent = 0; toGo = 0; pace = 1.0 }

    override fun onFlush(metadata: AudioProcessor.StreamMetadata) {
        if (inputAudioFormat.sampleRate <= 0) return
        channels = outputAudioFormat.channelCount; release = 1 - exp(-1f / (outputAudioFormat.sampleRate * 0.12f))
        resampler = nextResampler
        val id = metadata.periodUid?.let { uid -> runCatching { metadata.timeline.getWindow(metadata.timeline.getPeriodByUid(uid, Timeline.Period()).windowIndex, Timeline.Window()) }.getOrNull() }?.mediaItem?.mediaId
        if (id != null && id != song) {
            // The next song: what's left of the one before is mixed into its beginning.
            if (held.size > 0) {
                val rate = outputAudioFormat.sampleRate
                // It may have ended earlier than its file says.
                mix?.let { val left = (held.size + (bend?.let { b -> bent - b.at } ?: 0.0)) * 1000 / rate; if (left < it.holdMs - 250) mix = it.within(left / it.speed) }
                val m = mix
                mixing = if (m == null) held.size else (m.overMs * rate / 1000).toInt(); mixed = 0; goal = 0
                if (m != null && m.onTheBeat) { bassOut = Bass(rate); bassInto = Bass(rate) }
            } else drop()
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
        if (ending && super.isEnded() && remains) {
            val n = if (mixing > 0) minOf(mixing - mixed, 4096) else if (bend != null) 4096 else minOf(held.size, 4096); val out = replaceOutputBuffer(n * channels * 4)
            sound = sound.fit(n * channels)
            if (mixing > 0) { sound.fill(0f, 0, n * channels); mix(sound, n) } else before(sound, n)
            for (i in 0 until n * channels) out.putFloat(sound[i])
            out.flip()
        }
        return super.getOutput()
    }
    override fun isEnded() = super.isEnded() && !(ending && remains)
    private val remains get() = held.size > 0 || bend?.isOver(bent) == false

    override fun queueInput(buffer: ByteBuffer) {
        val from = inputAudioFormat.channelCount; val got = buffer.remaining() / (4 * from)
        if (got == 0) return
        ending = false; free = false
        val before = frames; frames += got
        val p = plan
        if (goal == 0 && mixing == 0 && held.size == 0 && p != null && p.song == song) prepare(p, before)
        if (resampler == null && from == channels && goal == 0 && mixing == 0 && held.size == 0 && limit == 1f && bend == null) { replaceOutputBuffer(buffer.remaining()).put(buffer).flip(); return }

        input = input.fit(got * channels)
        if (from == channels) for (i in 0 until got * channels) input[i] = buffer.getFloat()
        else for (i in 0 until got) { val v = buffer.getFloat(); input[i * 2] = v; input[i * 2 + 1] = v }
        val r = resampler; var n = got; val x: FloatArray
        if (r == null) x = input else { sound = sound.fit(r.most(got) * channels); n = r.run(input, got, sound); x = sound }

        var give = n; var y = x
        if (mixing > 0) mix(x, n)
        else if (goal > 0 || held.size > 0 || bend != null) {
            held.add(x, n)
            if (goal > 0 && p?.song != song) goal = 0
            if (held.size - n < goal) { owed += n / (1 + more); give = maxOf(owed.toInt(), held.size - goal); owed -= owed.toInt() }
            held.take(x, give)
            toGo -= give; val m = mix
            if (bend == null && m != null && m.speed != 1.0 && goal > 0 && toGo < BEND_MS * outputAudioFormat.sampleRate / 1000) { bend = Stretch(outputAudioFormat.sampleRate); bent = 0 }
            bend?.let { b ->
                pace = if (m == null || goal == 0) 1.0 else 1 + (m.speed - 1) * (1 - toGo * 1000.0 / outputAudioFormat.sampleRate / BEND_MS).coerceIn(0.0, 1.0)
                b.add(x, give); bent += give
                val most = give * 2 + 8192; moved = moved.fit(most * 2); give = b.take(moved, most, pace); y = moved
            }
        }
        if (limit < 1f && mixing == 0) relax(y, give)
        val out = replaceOutputBuffer(give * channels * 4)
        for (i in 0 until give * channels) out.putFloat(y[i])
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
        mix = p.mix
        if (ms < p.ms && p.mix != null) {
            // Too late for the bar it was meant for, so they only blend.
            mix = null; goal = (minOf(ms, p.mix.ms) * rate / 1000).toInt(); more = goal * 1000.0 / rate / (left - goal * 1000.0 / rate)
        }
        toGo = left * rate / 1000 - goal
        // What it plays at another speed comes out a little later.
        if (mix != null && mix!!.speed != 1.0) goal -= Stretch(rate).behind
        held = Fifo(goal, channels)
    }

    /** Adds the end of the song before to [x]. The two together stay as loud as each of them. */
    private fun mix(x: FloatArray, n: Int) {
        val m = mix; val rate = outputAudioFormat.sampleRate
        val c = minOf(n, if (m == null) held.size else mixing - mixed); if (tail.size < c * channels) tail = FloatArray(c * channels)
        if (m != null) {
            bend?.let { b ->
                // Where it should be a moment from now, if both are to begin their bar together.
                val at = bent + held.size - m.holdMs * rate / 1000.0 + mixed * m.speed
                pace = m.speed * (1 + ((at - b.at) / rate).coerceIn(-0.02, 0.02))
            }
            val got = before(tail, c); tail.fill(0f, got * channels, c * channels)
            for (i in 0 until c) {
                val t = (mixed + i + 0.5) * 1000 / rate; val into = m.into(t); val out = m.out(t); val k = i * channels
                if (!m.onTheBeat) for (j in k until k + channels) x[j] = x[j] * into + tail[j] * out
                else {
                    val lowInto = m.bassInto(t); val lowOut = m.bassOut(t)
                    for (j in 0 until channels) {
                        val a = tail[k + j]; val lowA = bassOut.of(j, a); val b = x[k + j]; val lowB = bassInto.of(j, b)
                        x[k + j] = lowB * lowInto + (b - lowB) * into + lowA * lowOut + (a - lowA) * out
                    }
                }
                tame(x, i)
            }
        } else held.take(tail, c)
        if (m == null) for (i in 0 until c) {
            val turn = PI / 2 * (mixed + i + 0.5) / mixing; val out = cos(turn).toFloat(); val into = sin(turn).toFloat()
            for (k in i * channels until (i + 1) * channels) x[k] = x[k] * into + tail[k] * out
            tame(x, i)
        }
        for (i in c until n) tame(x, i)
        mixed += c
        if (if (m == null) held.size == 0 else mixed >= mixing) drop()
    }
    /** The song before goes on, at its [pace] if it has one. Says how much there was. */
    private fun before(x: FloatArray, n: Int): Int {
        val b = bend ?: return minOf(n, held.size).also { held.take(x, it) }
        var done = b.take(x, n, pace)
        while (done < n) {
            val c = minOf(2048, held.size); if (c > 0) { held.take(chunk, c); b.add(chunk, c); bent += c }
            done += b.take(x, n - done, pace, end = c == 0, offset = done)
            if (c == 0) break
        }
        return done
    }
    /** What's below about 160 Hz, for each side. */
    private class Bass(rate: Int) {
        private val k = kotlin.math.tan(PI * 160 / rate); private val norm = 1 / (1 + k * kotlin.math.sqrt(2.0) + k * k)
        private val b0 = k * k * norm; private val a1 = 2 * (k * k - 1) * norm; private val a2 = (1 - k * kotlin.math.sqrt(2.0) + k * k) * norm
        private val s = DoubleArray(4)
        fun of(side: Int, x: Float): Float { val i = side * 2; val y = b0 * x + s[i]; s[i] = 2 * b0 * x - a1 * y + s[i + 1]; s[i + 1] = b0 * x - a2 * y; return y.toFloat() }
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
        /** How long it takes to get to another speed. */
        const val BEND_MS = 7_000.0
        fun FloatArray.fit(size: Int) = if (this.size >= size) this else FloatArray(size)
    }
}
