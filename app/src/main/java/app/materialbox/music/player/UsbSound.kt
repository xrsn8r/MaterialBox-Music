package app.materialbox.music.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** What a USB device gets right now, untouched by Android. */
data class UsbFormat(val rate: Int, val bits: Int, val device: String)

/**
 * Bit-perfect playback over USB. Android 14 and later can hand a USB device the numbers from the file as they are, without
 * mixing, resampling or changing the volume, if the device offers that for the song's format.
 */
@OptIn(UnstableApi::class)
class UsbSound(context: Context, scope: CoroutineScope, on: Flow<Boolean>) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val _device = MutableStateFlow<String?>(null)
    /** The name of the plugged in device that can do it. */
    val device: StateFlow<String?> = _device
    private val _playing = MutableStateFlow<UsbFormat?>(null)
    val playing: StateFlow<UsbFormat?> = _playing
    val wanted: StateFlow<Boolean> = combine(on, _device) { o, d -> o && d != null }.stateIn(scope, SharingStarted.Eagerly, false)

    init {
        if (possible) manager.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = look()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = look()
        }, Handler(Looper.getMainLooper()))
    }

    private fun look() { if (possible) { _device.value = dac(manager)?.name; if (_device.value == null) _playing.value = null } }

    fun sink(context: Context): AudioSink = DefaultAudioSink.Builder(context).setEnableFloatOutput(true).setAudioProcessorChain(Nothing)
        .setAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build().let { if (possible) UsbOutputs(it, manager, _playing).also { o -> leave = o::letGo } else it }).build()
    private var leave: () -> Unit = {}
    /** Android gets the device back. */
    fun letGo() = leave()

    /** Nothing may touch the sound here. */
    private object Nothing : AudioProcessorChain {
        override fun getAudioProcessors() = emptyArray<AudioProcessor>()
        override fun applyPlaybackParameters(parameters: PlaybackParameters): PlaybackParameters = PlaybackParameters.DEFAULT
        override fun applySkipSilenceEnabled(on: Boolean) = false
        override fun getMediaDuration(playoutDuration: Long) = playoutDuration
        override fun getSkippedOutputFrameCount() = 0L
    }

    companion object {
        @get:ChecksSdkIntAtLeast(api = 34)
        val possible get() = Build.VERSION.SDK_INT >= 34

        internal val AudioDeviceInfo.name get() = productName?.toString()?.trim().orEmpty().ifEmpty { "USB" }

        @RequiresApi(34)
        internal fun dac(manager: AudioManager): AudioDeviceInfo? = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { (it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET) && offers(manager, it).isNotEmpty() }

        @RequiresApi(34)
        internal fun offers(manager: AudioManager, device: AudioDeviceInfo): List<AudioMixerAttributes> =
            runCatching { manager.getSupportedMixerAttributes(device) }.getOrDefault(emptyList()).filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }

        /** Pure: which of the [offered] encodings takes [from] without losing anything, or the finest there is. */
        internal fun encoding(from: Int, offered: List<Int>): Int? =
            (if (from == C.ENCODING_PCM_16BIT) listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT) else listOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_16BIT)).firstOrNull { it in offered }

        internal fun bytes(encoding: Int) = when (encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }
    }
}

/**
 * Plays through [usual], or through [exact] while [wanted]. It only changes over when nothing is playing, so the player has to
 * be stopped and prepared for that. The settings go to both.
 */
@OptIn(UnstableApi::class)
internal class UsbSink(private val usual: AudioSink, private val exact: AudioSink, private val leave: () -> Unit, private val wanted: () -> Boolean) : AudioSink {
    private var now = if (wanted()) exact else usual
    private inline fun both(tell: (AudioSink) -> Unit) { tell(usual); tell(exact) }

    /** Nothing was sent to [now] yet, so it can still be the other one. */
    private var fresh = true

    override fun reset() { now.reset(); fresh = true; choose() }
    private fun choose() {
        if (!fresh) return
        val next = if (wanted()) exact else usual
        if (now === exact && next === usual) leave()
        now = next
    }
    override fun release() = both { it.release() }

    override fun setListener(listener: AudioSink.Listener) = both { it.setListener(listener) }
    override fun setPlayerId(id: PlayerId?) = both { it.setPlayerId(id) }
    override fun setClock(clock: androidx.media3.common.util.Clock) = both { it.setClock(clock) }
    override fun setPlaybackParameters(parameters: PlaybackParameters) = both { it.setPlaybackParameters(parameters) }
    override fun setSkipSilenceEnabled(on: Boolean) = both { it.setSkipSilenceEnabled(on) }
    override fun setAudioAttributes(attributes: androidx.media3.common.AudioAttributes) = both { it.setAudioAttributes(attributes) }
    override fun setAudioSessionId(id: Int) = both { it.setAudioSessionId(id) }
    override fun setAuxEffectInfo(info: androidx.media3.common.AuxEffectInfo) = usual.setAuxEffectInfo(info)
    override fun setPreferredDevice(device: AudioDeviceInfo?) = usual.setPreferredDevice(device)
    override fun setVirtualDeviceId(id: Int) = both { it.setVirtualDeviceId(id) }
    override fun setOutputStreamOffsetUs(offset: Long) = both { it.setOutputStreamOffsetUs(offset) }
    override fun setOffloadMode(mode: Int) = both { it.setOffloadMode(mode) }
    override fun setVolume(volume: Float) = both { it.setVolume(volume) }
    override fun disableTunneling() = both { it.disableTunneling() }

    override fun enableTunnelingV21() = now.enableTunnelingV21()
    override fun setOffloadDelayPadding(delay: Int, padding: Int) = now.setOffloadDelayPadding(delay, padding)
    override fun supportsFormat(format: androidx.media3.common.Format): Boolean { choose(); return now.supportsFormat(format) }
    override fun getFormatSupport(format: androidx.media3.common.Format): Int { choose(); return now.getFormatSupport(format) }
    override fun getFormatOffloadSupport(format: androidx.media3.common.Format) = now.getFormatOffloadSupport(format)
    override fun getAudioCapabilities() = now.audioCapabilities
    override fun getCurrentPositionUs(ended: Boolean) = now.getCurrentPositionUs(ended)
    override fun configure(config: AudioSink.AudioSinkConfig) { fresh = false; now.configure(config) }
    @Deprecated("The player uses the other one")
    override fun configure(format: androidx.media3.common.Format, buffer: Int, channels: IntArray?) = @Suppress("DEPRECATION") now.also { fresh = false }.configure(format, buffer, channels)
    override fun play() { fresh = false; now.play() }
    override fun handleDiscontinuity() = now.handleDiscontinuity()
    override fun handleBuffer(buffer: ByteBuffer, timeUs: Long, units: Int) = now.handleBuffer(buffer, timeUs, units)
    override fun playToEndOfStream() = now.playToEndOfStream()
    override fun isEnded() = now.isEnded
    override fun hasPendingData() = now.hasPendingData()
    override fun getPlaybackParameters(): PlaybackParameters = now.playbackParameters
    override fun getSkipSilenceEnabled() = now.skipSilenceEnabled
    override fun getAudioAttributes() = now.audioAttributes
    override fun getAudioTrackBufferSizeUs() = now.audioTrackBufferSizeUs
    override fun pause() = now.pause()
    override fun flush() = now.flush()
}

/** Opens the USB device in the song's own format. When it doesn't offer that one, the song plays the usual way through Android. */
@RequiresApi(34)
@OptIn(UnstableApi::class)
internal class UsbOutputs(private val inner: AudioOutputProvider, private val manager: AudioManager, private val playing: MutableStateFlow<UsbFormat?>) : AudioOutputProvider by inner {
    private val attributes = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var held: Pair<AudioDeviceInfo, AudioMixerAttributes>? = null

    // Another app can take the device, and then it isn't what it says any more.
    private val watch = AudioManager.OnPreferredMixerAttributesChangedListener { _, device, now -> held?.let { if (it.first.id == device.id && it.second != now) playing.value = null } }
    init { manager.addOnPreferredMixerAttributesChangedListener(Runnable::run, watch) }

    override fun setClock(clock: androidx.media3.common.util.Clock) = inner.setClock(clock)
    override fun hasPendingReleases() = inner.hasPendingReleases()

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val open = if (config.isOffload || config.isTunneling) null else hold(config)
        if (open == null) { letGo(); return inner.getAudioOutput(config) }
        val (device, mixer) = open; val to = mixer.format.encoding
        val out = try {
            inner.getAudioOutput(config.buildUpon().setEncoding(to).setBufferSize(config.bufferSize / UsbSound.bytes(config.encoding) * UsbSound.bytes(to)).build())
        } catch (e: AudioOutputProvider.InitializationException) { letGo(); throw e }
        out.setPreferredDevice(device)
        playing.value = UsbFormat(config.sampleRate, UsbSound.bytes(to) * 8, with(UsbSound) { device.name })
        return if (to == config.encoding) out else Converted(out, config.encoding, to)
    }

    private fun hold(config: AudioOutputProvider.OutputConfig): Pair<AudioDeviceInfo, AudioMixerAttributes>? {
        val device = UsbSound.dac(manager) ?: return null
        val offers = UsbSound.offers(manager, device).filter { it.format.sampleRate == config.sampleRate && it.format.channelMask == config.channelMask }
        val encoding = UsbSound.encoding(config.encoding, offers.map { it.format.encoding }) ?: return null
        val mixer = offers.first { it.format.encoding == encoding }
        held?.takeIf { it.first.id == device.id && it.second == mixer && manager.getPreferredMixerAttributes(attributes, device) == mixer }?.let { return it }
        held = device to mixer
        return if (runCatching { manager.setPreferredMixerAttributes(attributes, device, mixer) }.getOrDefault(false)) held else null
    }

    fun letGo() {
        playing.value = null
        val (device, _) = held ?: return
        held = null
        runCatching { manager.clearPreferredMixerAttributes(attributes, device) }
    }

    override fun release() { letGo(); manager.removeOnPreferredMixerAttributesChangedListener(watch); inner.release() }
}

/** Writes the same numbers in the form the device wants them. */
@OptIn(UnstableApi::class)
internal class Converted(private val inner: AudioOutput, private val from: Int, private val to: Int) : AudioOutput by inner {
    private val wide = UsbSound.bytes(from); private val out = UsbSound.bytes(to)
    private val part = ByteBuffer.allocateDirect(SAMPLES * out).order(ByteOrder.nativeOrder())

    override fun setPlayerId(id: PlayerId) = inner.setPlayerId(id)
    override fun canReuseAudioOutput(old: AudioOutputProvider.OutputConfig, format: AudioOutputProvider.FormatConfig, new: AudioOutputProvider.OutputConfig) = inner.canReuseAudioOutput(old, format, new)

    /** The device takes as much as it has room for. The rest stays in [buffer] for the next time. */
    override fun write(buffer: ByteBuffer, units: Int, timeUs: Long): Boolean {
        while (buffer.hasRemaining()) {
            val start = buffer.position()
            part.clear(); convert(buffer, minOf(buffer.remaining() / wide, SAMPLES), from, to, part); part.flip()
            val all = part.remaining()
            try { inner.write(part, units, timeUs) } finally { buffer.position(start + part.position() / out * wide) }
            if (part.position() < all) return false
        }
        return true
    }

    companion object {
        /** Divisible by every number of channels up to 8. */
        const val SAMPLES = 6720

        /** Pure. 16 and 24 bits come out exactly as they were in the file. */
        fun convert(buffer: ByteBuffer, samples: Int, from: Int, to: Int, into: ByteBuffer) {
            repeat(samples) {
                // On a scale of 32 bits.
                val v = if (from == C.ENCODING_PCM_16BIT) buffer.getShort().toLong() shl 16 else {
                    val f = buffer.getFloat().toDouble()
                    when (to) {
                        AudioFormat.ENCODING_PCM_16BIT -> (f * 32768).roundToInt().coerceIn(-32768, 32767).toLong() shl 16
                        AudioFormat.ENCODING_PCM_24BIT_PACKED -> (f * 8388608).roundToInt().coerceIn(-8388608, 8388607).toLong() shl 8
                        else -> (f * 2147483648.0).roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    }
                }.toLong()
                val i = v.toInt()
                when (to) {
                    AudioFormat.ENCODING_PCM_16BIT -> into.putShort((i shr 16).toShort())
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> { into.put((i shr 8).toByte()); into.put((i shr 16).toByte()); into.put((i shr 24).toByte()) }
                    else -> into.putInt(i)
                }
            }
        }
    }
}
