package app.materialbox.music.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decodes a piece of a song as fast as it goes, for [Rhythm]. It's a player like the one that's heard, so it opens the
 * same files and cuts off the same few samples at their ends, but its speaker only listens.
 */
@OptIn(UnstableApi::class)
internal suspend fun hear(context: Context, source: DataSource.Factory, item: MediaItem, piece: Piece): FloatArray? = withContext(Dispatchers.Main) {
    val done = CompletableDeferred<FloatArray?>()
    val sink = EarSink(DefaultAudioSink.Builder(context).build(), piece.seconds) { done.complete(it) }
    val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink = sink
    }
    // No more than it needs, as some of it may come from the internet.
    val most = piece.seconds * 1000 + 5_000
    val player = ExoPlayer.Builder(context, renderers).setMediaSourceFactory(DefaultMediaSourceFactory(source))
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(most, most, 500, 500).setPrioritizeTimeOverSizeThresholds(true).build()).build()
    try {
        player.addListener(object : Player.Listener { override fun onPlayerError(error: PlaybackException) { done.complete(null) } })
        player.setMediaItem(item, piece.fromMs); player.prepare(); player.play()
        done.await()
    } finally { player.release() }
}

/** Takes in everything at once, and says it has been played. */
@OptIn(UnstableApi::class)
private class EarSink(sink: AudioSink, private val seconds: Int, private val onDone: (FloatArray) -> Unit) : ForwardingAudioSink(sink) {
    private var ear: Ear? = null
    private var format: Format? = null
    private var skip = 0
    private var atUs = C.TIME_UNSET; private var frames = 0L
    private var ended = false; private var told = false

    override fun supportsFormat(format: Format) = getFormatSupport(format) != SINK_FORMAT_UNSUPPORTED
    override fun getFormatSupport(format: Format) =
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding in KINDS) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun configure(config: AudioSink.AudioSinkConfig) = begin(config.format)
    private fun begin(to: Format) { if (format != null) return; format = to; ear = Ear(to.sampleRate, seconds) }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val f = format ?: return true; val e = ear ?: return true
        // What the encoder put before the music.
        if (atUs == C.TIME_UNSET) { atUs = presentationTimeUs; if (presentationTimeUs - offsetUs < 1_000) skip = f.encoderDelay }
        val b = buffer.order(ByteOrder.nativeOrder()); val c = f.channelCount
        while (b.hasRemaining()) {
            var v = 0f; for (i in 0 until c) v += b.sample(f.pcmEncoding)
            frames++; if (skip > 0) skip-- else e.add(v / c)
        }
        if (e.full) tell()
        return true
    }
    private fun tell(without: Int = 0) { if (told) return; told = true; val x = ear?.heard ?: FloatArray(0); onDone(x.copyOf((x.size - without).coerceAtLeast(0))) }

    private var offsetUs = 0L
    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) { offsetUs = outputStreamOffsetUs }
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long = if (atUs == C.TIME_UNSET) AudioSink.CURRENT_POSITION_NOT_SET else atUs + frames * 1_000_000 / (format?.sampleRate ?: 1)
    override fun playToEndOfStream() { ended = true; val f = format; tell(if (f == null) 0 else (f.encoderPadding.toLong() * Rhythm.RATE / f.sampleRate).toInt()) }
    override fun isEnded() = ended
    override fun hasPendingData() = false
    override fun handleDiscontinuity() = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun flush() { atUs = C.TIME_UNSET; frames = 0; ended = false }
}

private val KINDS = setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)
private fun ByteBuffer.sample(kind: Int): Float = when (kind) {
    C.ENCODING_PCM_16BIT -> getShort() / 32768f
    C.ENCODING_PCM_24BIT -> ((get().toInt() and 0xff) or ((get().toInt() and 0xff) shl 8) or (get().toInt() shl 16)) / 8388608f
    C.ENCODING_PCM_32BIT -> getInt() / 2147483648f
    else -> getFloat()
}
