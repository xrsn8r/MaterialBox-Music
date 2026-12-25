package app.materialbox.music.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * Applies [Sound] to the music on its way to the speaker, on the player's own thread. It's told which song the next
 * samples belong to, so a level changes exactly where a song begins, even when there's no gap between two of them.
 */
@OptIn(UnstableApi::class)
class SoundProcessor(private val sound: Sound) : BaseAudioProcessor() {
    private var rate = 0
    private var channels = 0
    private var frame = FloatArray(0)

    private var song: String? = null
    private var lengthMs = 0L
    private var level = Level(0f)
    private var meter: LoudnessMeter? = null
    private var seen = -1

    // As factors. The second follows the first within a moment, so nothing clicks.
    private var target = 1f
    private var gain = 1f
    private var follow = 0f

    private var filters = emptyList<Filter>()
    private var numbers = emptyArray<DoubleArray>()
    private var memory = emptyArray<DoubleArray>()
    /** What the limiter takes away. It lets go slowly. */
    private var limit = 1f
    private var release = 0f

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        return AudioProcessor.AudioFormat(format.sampleRate, format.channelCount, C.ENCODING_PCM_FLOAT)
    }

    /** The start of a song, or another place in it. */
    override fun onFlush(metadata: AudioProcessor.StreamMetadata) {
        val format = inputAudioFormat
        if (format.sampleRate <= 0) return
        val changed = format.sampleRate != rate || format.channelCount != channels
        if (changed) {
            rate = format.sampleRate; channels = format.channelCount; frame = FloatArray(channels)
            follow = 1 - exp(-1f / (rate * 0.05f)); release = 1 - exp(-1f / (rate * 0.12f))
            filters = emptyList(); numbers = emptyArray()
        }
        val window = metadata.periodUid?.let { uid -> runCatching { metadata.timeline.getWindow(metadata.timeline.getPeriodByUid(uid, Timeline.Period()).windowIndex, Timeline.Window()) }.getOrNull() }
        val id = window?.mediaItem?.mediaId
        // Without an id it only stops for a moment, and the same song goes on.
        if (id != null && id != song || changed) {
            hand()
            song = id ?: song; seen = -1; meter = null; lengthMs = 0
            look(); gain = target
        }
        window?.durationMs?.takeIf { it > 0 }?.let { lengthMs = it }
        memory.forEach { it.fill(0.0) }; limit = 1f
    }

    /** Hands over what has been measured of the song. The player also says "end" shortly after a song began, so this doesn't stop it. */
    private fun hand() {
        val m = meter ?: return; val id = song ?: return
        m.loudness?.let { sound.measured(id, it, m.peak, m.seconds, lengthMs) }
    }

    override fun onQueueEndOfStream() = hand()
    override fun onReset() { hand(); song = null; meter = null; rate = 0 }

    private fun look() {
        val now = sound.changes.value
        if (now == seen) return
        seen = now
        level = song?.let(sound::level) ?: Level(0f)
        if (!level.measure) meter = null else if (meter == null) meter = LoudnessMeter(rate, channels)
        val new = sound.filters()
        if (new !== filters) {
            filters = new
            val made = new.mapNotNull { it.coefficients(rate) }
            if (made.size != numbers.size) memory = Array(made.size) { DoubleArray(channels * 2) }
            numbers = made.toTypedArray()
        }
        aim()
    }

    private fun aim() {
        val m = meter
        val db = if (level.sure || m == null) level.gain else m.loudness?.let { Sound.settle(level.gain, Sound.gain(Loudness(it, m.peak)) - Sound.reserve(filters), m.seconds) } ?: level.gain
        target = 10f.pow(db / 20)
    }

    override fun queueInput(input: ByteBuffer) {
        val frames = input.remaining() / (2 * channels)
        if (frames == 0) return
        look()
        if (!level.sure) aim()
        val out = replaceOutputBuffer(frames * channels * 4)
        val m = meter; val x = frame; val eq = numbers; val shaped = eq.isNotEmpty()
        repeat(frames) {
            for (c in 0 until channels) x[c] = input.getShort() / 32768f
            m?.add(x)
            gain += (target - gain) * follow
            if (!shaped) for (c in 0 until channels) out.putFloat(x[c] * gain)
            else {
                var top = 0f
                for (c in 0 until channels) {
                    var v = (x[c] * gain).toDouble()
                    for (f in eq.indices) {
                        val k = eq[f]; val s = memory[f]; val i = c * 2
                        val y = k[0] * v + s[i]
                        s[i] = k[1] * v - k[3] * y + s[i + 1]; s[i + 1] = k[2] * v - k[4] * y
                        v = y
                    }
                    x[c] = v.toFloat(); val size = abs(x[c]); if (size > top) top = size
                }
                val most = if (top > CEILING) CEILING / top else 1f
                limit = if (most < limit) most else limit + (most - limit) * release
                for (c in 0 until channels) out.putFloat(x[c] * limit)
            }
        }
        out.flip()
    }

    /** Only these. The player's own ones are for changing the speed and skipping silence. */
    class Chain(sound: Sound, blend: BlendProcessor) : AudioProcessorChain {
        private val processors = arrayOf<AudioProcessor>(SoundProcessor(sound), blend)
        override fun getAudioProcessors() = processors
        override fun applyPlaybackParameters(parameters: PlaybackParameters): PlaybackParameters = PlaybackParameters.DEFAULT
        override fun applySkipSilenceEnabled(on: Boolean) = false
        override fun getMediaDuration(playoutDuration: Long) = playoutDuration
        override fun getSkippedOutputFrameCount() = 0L
    }

    private companion object { const val CEILING = 0.98f }
}
