package app.materialbox.music

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import app.materialbox.music.player.Converted
import app.materialbox.music.player.UsbFormat
import app.materialbox.music.player.UsbOutputs
import app.materialbox.music.player.UsbSink
import app.materialbox.music.player.UsbSound
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager

/** Android's side of a USB device that offers bit-perfect playback in a few formats. */
@Implements(AudioManager::class)
class ShadowUsb : ShadowAudioManager() {
    @Implementation fun getSupportedMixerAttributes(device: AudioDeviceInfo): List<AudioMixerAttributes> = if (device.type == AudioDeviceInfo.TYPE_USB_HEADSET) offers else emptyList()
    @Implementation fun setPreferredMixerAttributes(a: android.media.AudioAttributes, device: AudioDeviceInfo, mixer: AudioMixerAttributes): Boolean { chosen = mixer; return !refuses }
    @Implementation fun getPreferredMixerAttributes(a: android.media.AudioAttributes, device: AudioDeviceInfo): AudioMixerAttributes? = chosen
    @Implementation fun clearPreferredMixerAttributes(a: android.media.AudioAttributes, device: AudioDeviceInfo): Boolean { chosen = null; return true }
    @Implementation fun addOnPreferredMixerAttributesChangedListener(e: java.util.concurrent.Executor, l: AudioManager.OnPreferredMixerAttributesChangedListener) = Unit
    @Implementation fun removeOnPreferredMixerAttributesChangedListener(l: AudioManager.OnPreferredMixerAttributesChangedListener) = Unit
    companion object { var offers = emptyList<AudioMixerAttributes>(); var chosen: AudioMixerAttributes? = null; var refuses = false }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowUsb::class], sdk = [35], application = android.app.Application::class)
class UsbSoundTest {
    private val told = ArrayList<String>()
    /** Something that only writes down what it's told. */
    private inline fun <reified T> fake(name: String, crossinline answer: (String, Array<out Any?>) -> Any? = { _, _ -> null }): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, args ->
            told += "$name ${m.name}"
            answer(m.name, args.orEmpty()) ?: when (m.returnType) { Boolean::class.java -> true; Int::class.java -> 0; Long::class.java -> 0L; Float::class.java -> 0f; PlaybackParameters::class.java -> PlaybackParameters.DEFAULT; else -> null }
        } as T
    private fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    @Test fun everyBitComesOutAsItWas() {
        // The way the player hands on 24 bits: as a fraction.
        val fine = intArrayOf(0, 1, -1, 8388607, -8388608, 1234567, -7654321)
        val floats = buffer(fine.size * 4); fine.forEach { floats.putFloat(it / 8388608f) }; floats.flip()
        val out = buffer(fine.size * 3); Converted.convert(floats, fine.size, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT, out); out.flip()
        assertEquals(fine.toList(), List(fine.size) { (out.get().toInt() and 0xFF) or (out.get().toInt() and 0xFF shl 8) or (out.get().toInt() shl 16) })
        floats.rewind(); val wide = buffer(fine.size * 4); Converted.convert(floats, fine.size, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_32BIT, wide); wide.flip()
        assertEquals(fine.map { it shl 8 }, List(fine.size) { wide.getInt() })
        val cd = shortArrayOf(0, 1, -1, 32767, -32768, 12345)
        for (from in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) for (to in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT)) {
            val b = buffer(cd.size * 4); cd.forEach { if (from == C.ENCODING_PCM_FLOAT) b.putFloat(it / 32768f) else b.putShort(it) }; b.flip()
            val o = buffer(cd.size * 4); Converted.convert(b, cd.size, from, to, o); o.flip()
            assertEquals("$from to $to", cd.toList(), List(cd.size) { when (to) { C.ENCODING_PCM_16BIT -> o.getShort(); C.ENCODING_PCM_24BIT -> { assertEquals(0, o.get().toInt()); o.getShort() }; else -> (o.getInt() shr 16).toShort() } })
        }
    }

    @Test fun whatTheDeviceHasNoRoomForWaits() {
        val got = ArrayList<Byte>(); var room = 0
        val device = fake<AudioOutput>("out") { name, args -> if (name != "write") null else { val b = args[0] as ByteBuffer; val n = minOf(room, b.remaining()) / 6 * 6; repeat(n) { got += b.get() }; !b.hasRemaining() } }
        val to = Converted(device, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT)
        val frames = 9_000; val sound = buffer(frames * 8); repeat(frames * 2) { sound.putFloat(it / 8388608f) }; sound.flip()
        room = 100; assertEquals(false, to.write(sound, 1, 0)); assertEquals(96 / 3 * 4, sound.position())
        var rounds = 0; room = 6_001; while (!to.write(sound, 1, 0)) rounds++
        assertEquals(0, sound.remaining()); assertEquals(frames * 6, got.size)
        assertEquals(List(frames * 2) { it }, got.chunked(3).map { (a, b, c) -> (a.toInt() and 0xFF) or (b.toInt() and 0xFF shl 8) or (c.toInt() shl 16) })
    }

    @Test fun opensTheDeviceInTheSongsOwnFormat() {
        val manager = RuntimeEnvironment.getApplication().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun offer(rate: Int, encoding: Int, how: Int = AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) = AudioMixerAttributes.Builder(AudioFormat.Builder().setSampleRate(rate).setEncoding(encoding).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()).setMixerBehavior(how).build()
        ShadowUsb.chosen = null; ShadowUsb.refuses = false
        ShadowUsb.offers = listOf(offer(44_100, C.ENCODING_PCM_16BIT), offer(44_100, C.ENCODING_PCM_24BIT), offer(96_000, C.ENCODING_PCM_24BIT), offer(48_000, C.ENCODING_PCM_16BIT, AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT))
        val opened = ArrayList<AudioOutputProvider.OutputConfig>()
        val inner = fake<AudioOutputProvider>("all") { name, args -> if (name == "getAudioOutput") { opened += args[0] as AudioOutputProvider.OutputConfig; fake<AudioOutput>("out") } else null }
        val playing = MutableStateFlow<UsbFormat?>(null); val usb = UsbOutputs(inner, manager, playing)
        fun open(rate: Int, encoding: Int): AudioOutput { opened.clear(); return usb.getAudioOutput(AudioOutputProvider.OutputConfig.Builder().setSampleRate(rate).setEncoding(encoding).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setBufferSize(8_000).build()) }

        open(96_000, C.ENCODING_PCM_FLOAT); assertNull("Nothing plugged in", playing.value); assertEquals(C.ENCODING_PCM_FLOAT, opened.single().encoding)
        shadowOf(manager).setOutputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build(), AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_USB_HEADSET).build()))
        assertEquals(true, open(96_000, C.ENCODING_PCM_FLOAT) is Converted)
        assertEquals(96_000 to 24, playing.value!!.let { it.rate to it.bits }); assertEquals(C.ENCODING_PCM_24BIT, opened.single().encoding); assertEquals(6_000, opened.single().bufferSize); assertEquals(96_000, ShadowUsb.chosen!!.format.sampleRate)
        assertEquals("As it is", false, open(44_100, C.ENCODING_PCM_16BIT) is Converted); assertEquals(16, playing.value!!.bits); assertEquals(44_100, ShadowUsb.chosen!!.format.sampleRate)
        open(48_000, C.ENCODING_PCM_16BIT); assertNull("Not offered, so it plays the usual way", playing.value); assertNull(ShadowUsb.chosen)
        ShadowUsb.refuses = true; open(96_000, C.ENCODING_PCM_FLOAT); assertNull(playing.value); assertEquals(C.ENCODING_PCM_FLOAT, opened.single().encoding)
        ShadowUsb.refuses = false; open(96_000, C.ENCODING_PCM_FLOAT); usb.release(); assertNull(playing.value); assertNull("Android has it back", ShadowUsb.chosen)
    }

    @Test fun picksWhatLosesNothing() {
        val all = listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_24BIT)
        assertEquals(C.ENCODING_PCM_16BIT, UsbSound.encoding(C.ENCODING_PCM_16BIT, all)); assertEquals(C.ENCODING_PCM_24BIT, UsbSound.encoding(C.ENCODING_PCM_FLOAT, all))
        assertEquals(C.ENCODING_PCM_32BIT, UsbSound.encoding(C.ENCODING_PCM_16BIT, listOf(C.ENCODING_PCM_32BIT))); assertNull(UsbSound.encoding(C.ENCODING_PCM_16BIT, emptyList()))
    }

    @Test fun changesOverOnlyWhileNothingPlays() {
        var wanted = false; var left = 0
        val sink = UsbSink(fake<AudioSink>("usual"), fake<AudioSink>("exact"), { left++ }) { wanted }
        sink.play(); wanted = true; sink.pause(); assertEquals(listOf("usual play", "usual pause"), told)
        told.clear(); sink.setVolume(0.5f); assertEquals(listOf("usual setVolume", "exact setVolume"), told)
        told.clear(); sink.reset(); sink.play(); assertEquals(listOf("usual reset", "exact play"), told); assertEquals(0, left)
        told.clear(); wanted = false; sink.reset(); sink.play(); assertEquals(listOf("exact reset", "usual play"), told); assertEquals(1, left)
        // Plugged in while nothing was loaded: the next song already goes there.
        sink.reset(); wanted = true; told.clear(); sink.getFormatSupport(androidx.media3.common.Format.Builder().build()); sink.play(); assertEquals(listOf("exact getFormatSupport", "exact play"), told)
    }
}
