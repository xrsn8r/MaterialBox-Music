package app.materialbox.music

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.FakeTimeline.TimelineWindowDefinition
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Song
import app.materialbox.music.player.Equalizer
import app.materialbox.music.player.Filter
import app.materialbox.music.player.Loudness
import app.materialbox.music.player.LoudnessMeter
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Preset
import app.materialbox.music.player.Sound
import app.materialbox.music.player.SoundProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** How loud songs are played, the equalizer, and what the phone's player really puts out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SoundTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val songs = listOf("a1" to "A", "a2" to "A", "a3" to "A", "b1" to "B", "x1" to MusicParser.LOOSE, "x2" to MusicParser.LOOSE)
        .associate { (id, album) -> id to Song(id, id, "Ivy Lane", album, album, 1, 1, "flac", 1, 100_000) }
    private var queue = NowPlaying()
    private lateinit var settings: Settings
    private fun sound(name: String = "loudness.json") = runBlocking {
        if (!::settings.isInitialized) settings = Settings(PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "s.preferences_pb") }, scope)
        Sound(File(folder.root, name), scope, settings, songs::get) { queue }.also { it.load() }
    }
    @After fun end() = scope.cancel()

    private fun until(what: String, done: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!done()) delay(10) } }

    @Test fun everySongIsBroughtToTheSameLoudness() {
        val s = sound()
        s.learn("a1", Loudness(-8f, 1f)); s.learn("b1", Loudness(-20f, 0.5f)); s.learn("x1", Loudness(-30f, 0.01f))
        assertEquals(-6f, s.level("a1").gain, 0.01f); assertTrue(s.level("a1").sure); assertFalse(s.level("a1").measure)
        assertEquals("No louder than its loudest moment allows", 6f, s.level("b1").gain, 0.03f)
        assertEquals("Not without end", 12f, s.level("x1").gain, 0.01f)
        val guess = s.level("a2")
        assertFalse(guess.sure); assertTrue(guess.measure); assertEquals("Never louder on a guess", 0f, guess.gain, 0.01f)
        runBlocking { settings.setEvenVolume(false) }; until("off") { s.level("a1").gain == 0f }
    }

    @Test fun anAlbumKeepsItsQuietSongs() {
        val s = sound(); s.learn("a1", Loudness(-8f)); s.learn("a2", Loudness(-20f)); s.learn("b1", Loudness(-10f))
        queue = NowPlaying(listOf("a1", "a2", "a3", "b1"))
        val album = s.level("a1").gain
        // The quiet one counts for little: -10.7 LUFS together.
        assertEquals(-3.3f, album, 0.1f); assertEquals(album, s.level("a2").gain, 0f); assertEquals("Neither is a song that isn't known yet", album, s.level("a3").gain, 0f)
        assertEquals(-4f, s.level("b1").gain, 0.01f)
        queue = queue.copy(shuffle = true); assertEquals("Shuffled songs stand alone", 6f, s.level("a2").gain, 0f + 6f)
        queue = NowPlaying(listOf("a1", "b1", "a2")); assertEquals(-6f, s.level("a1").gain, 0.01f)
        s.learn("x1", Loudness(-5f)); s.learn("x2", Loudness(-15f)); queue = NowPlaying(listOf("x1", "x2")); assertEquals("Loose songs aren't an album", -9f, s.level("x1").gain, 0.01f)
    }

    @Test fun whatAFileSaysCountsMost() {
        val s = sound(); s.learn("a1", Loudness(-12f, 1f, 0.95f))
        s.learnTags("a1", mapOf("REPLAYGAIN_TRACK_GAIN" to "-9.50 dB", "REPLAYGAIN_TRACK_PEAK" to "0.988", "REPLAYGAIN_ALBUM_GAIN" to "-7.00 dB")::get)
        assertEquals("-8.5 LUFS", -5.5f, s.level("a1").gain, 0.01f)
        queue = NowPlaying(listOf("a1", "a2")); assertEquals("The album's: -11 LUFS", -3f, s.level("a1").gain, 0.01f)
        s.learnTags("b1", mapOf("R128_TRACK_GAIN" to "-1280")::get); assertEquals("-18 LUFS, but nothing is known about its peak", 0f, s.level("b1").gain, 0.01f)
        s.learnTags("x1", mapOf("REPLAYGAIN_TRACK_GAIN" to "loud")::get); assertFalse(s.level("x1").sure)
        until("saved") { File(folder.root, "loudness.json").let { it.exists() && "b1" in it.readText() } }
        assertEquals("Known after a restart", -5.5f, sound().let { queue = NowPlaying(); it.level("a1").gain }, 0.01f)
    }

    @Test fun aGlimpseOfASongIsNotEnough() {
        val s = sound(); s.measured("a1", -10f, 1f, 30f, 100_000); assertFalse(s.level("a1").sure)
        s.measured("a1", -10f, 1f, 60f, 100_000); assertTrue(s.level("a1").sure); assertTrue("Until it was heard in full", s.level("a1").measure)
        s.measured("a1", -11f, 1f, 99f, 0); assertEquals(-3f, s.level("a1").gain, 0.01f); assertFalse(s.level("a1").measure)
        s.measured("a1", -20f, 1f, 70f, 100_000); assertEquals(-3f, s.level("a1").gain, 0.01f)
        // Too loud is corrected soon, too quiet slowly.
        assertEquals(-5f, Sound.settle(-5f, -9f, 1f), 0f); assertEquals(-9f, Sound.settle(-5f, -9f, 7f), 0f)
        assertEquals(-5f, Sound.settle(-5f, 4f, 5f), 0f); assertTrue(Sound.settle(-5f, 4f, 30f) < -2f); assertEquals(4f, Sound.settle(-5f, 4f, 90f), 0f)
    }

    @Test fun theEqualizerDoesWhatItsBandsSay() {
        for (preset in Preset.entries) {
            val filters = Filter.of(Equalizer(true, preset.gains))
            Equalizer.BANDS.forEachIndexed { i, hz -> assertEquals("${preset.label} at $hz Hz", preset.gains[i].toDouble(), filters.sumOf { it.at(hz.toDouble()) }, 0.3) }
        }
        assertEquals(Preset.WARM, Equalizer(true, Preset.WARM.gains).preset); assertNull(Equalizer().with(2, 5f).preset)
        assertEquals(12f, Equalizer().with(0, 40f).gains[0], 0f); assertEquals(Equalizer(), Equalizer(true, listOf(1f)).sane())
        assertNull("Too high for a song in low quality", Filter(Filter.Kind.HIGH, 14_000.0, 3.0).coefficients(22_050))
        val s = sound(); val before = s.changes.value
        s.set(Equalizer().with(0, 6f)); assertTrue(s.changes.value > before); assertEquals(6f, s.equalizer.value.gains[0], 0f)
        until("saved") { settings.prefs.value?.equalizer?.on == true }
        val again = sound(); until("read") { again.equalizer.value.gains[0] == 6f }
        s.set(s.equalizer.value.copy(on = false)); assertTrue(s.filters().isEmpty())
    }

    // ---- The sound itself.

    private fun tone(db: Double, hz: Double, seconds: Double, rate: Int = 48_000) = ShortArray((rate * seconds).toInt()) { (10.0.pow(db / 20) * 32767 * sin(2 * PI * hz * it / rate)).toInt().toShort() }

    /** The numbers are from the EBU's own test for such meters: tones, some of them too quiet to count. */
    @Test fun measuresLikeTheStandardSays() {
        fun measure(rate: Int, channels: Int, vararg parts: Pair<Double, Double>): LoudnessMeter {
            val m = LoudnessMeter(rate, channels); val frame = FloatArray(channels)
            parts.forEach { (db, s) -> tone(db, 1000.0, s, rate).forEach { v -> frame.fill(v / 32768f); m.add(frame) } }
            return m
        }
        assertEquals(-23f, measure(48_000, 2, -23.0 to 20.0).loudness!!, 0.1f)
        assertEquals(-33f, measure(44_100, 2, -33.0 to 20.0).loudness!!, 0.1f)
        assertEquals(-23f, measure(96_000, 1, -23.0 to 5.0).loudness!!, 0.1f)
        assertEquals(-23f, measure(48_000, 2, -36.0 to 10.0, -23.0 to 60.0, -36.0 to 10.0).loudness!!, 0.1f)
        assertEquals(-23f, measure(48_000, 2, -72.0 to 10.0, -36.0 to 10.0, -23.0 to 60.0, -36.0 to 10.0, -72.0 to 10.0).loudness!!, 0.1f)
        assertEquals(-23f, measure(48_000, 2, -26.0 to 20.0, -20.0 to 20.1, -26.0 to 20.0).loudness!!, 0.1f)
        assertNull(LoudnessMeter(48_000, 2).apply { repeat(96_000) { add(FloatArray(2)) } }.loudness)
        measure(48_000, 2, -6.0 to 2.0).let { assertEquals(0.5f, it.peak, 0.01f); assertEquals(2f, it.seconds, 0f) }
    }

    private fun timeline(vararg ids: String): Timeline = FakeTimeline(*ids.map { TimelineWindowDefinition.Builder().setUid(it).setMediaItem(MediaItem.Builder().setMediaId(it).setUri("a:$it").build()).setDurationUs(4_000_000).build() }.toTypedArray())
    private fun starts(p: SoundProcessor, t: Timeline, at: Int) = p.flush(AudioProcessor.StreamMetadata.Builder().setTimeline(t).setPeriodUid(t.getUidOfPeriod(at)).build())
    /** Plays [tone] in both channels, in pieces like the real ones, and says how loud the last half came out, in dB. */
    private fun play(p: SoundProcessor, tone: ShortArray): Pair<Double, FloatArray> {
        val out = FloatArray(tone.size); var n = 0
        for (from in tone.indices step 2_048) {
            val to = minOf(from + 2_048, tone.size)
            val b = ByteBuffer.allocateDirect((to - from) * 4).order(ByteOrder.nativeOrder()); for (i in from until to) { b.putShort(tone[i]); b.putShort(tone[i]) }; b.flip()
            p.queueInput(b); assertFalse(b.hasRemaining()); val o = p.output
            while (o.hasRemaining()) { out[n++] = o.getFloat(); o.getFloat() }
        }
        assertEquals(tone.size, n); val half = out.drop(n / 2)
        return 20 * log10(sqrt(half.sumOf { (it * it).toDouble() } / half.size * 2)) to out
    }
    private fun ready(s: Sound) = SoundProcessor(s).also { assertEquals(C.ENCODING_PCM_FLOAT, it.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)).encoding) }

    @Test fun theLevelChangesExactlyWhereASongBegins() {
        val s = sound(); s.learn("a1", Loudness(-8f)); s.learn("b1", Loudness(-20f, 0.1f))
        val p = ready(s); val t = timeline("a1", "b1")
        starts(p, t, 0); val (loud, first) = play(p, tone(-8.0, 1000.0, 1.0)); assertEquals(-14.0, loud, 0.05)
        assertEquals("From the first moment", -14.0, 20 * log10(first.take(480).maxOf { abs(it) }.toDouble()), 0.1)
        starts(p, t, 1); val (quiet, next) = play(p, tone(-20.0, 1000.0, 1.0)); assertEquals(-14.0, quiet, 0.05)
        assertEquals(-14.0, 20 * log10(next.take(480).maxOf { abs(it) }.toDouble()), 0.1)
        // Changed while it plays: there soon, and without a click.
        runBlocking { settings.setEvenVolume(false) }; until("off") { s.level("b1").gain == 0f }
        val (plain, change) = play(p, tone(-20.0, 1000.0, 2.0)); assertEquals(-20.0, plain, 0.05)
        assertTrue(change.asList().zipWithNext { a, b -> abs(a - b) }.max() < 0.2f * 2 * PI * 1000 / 48_000 * 1.05)
    }

    @Test fun aNewSongIsMeasuredAndRemembered() {
        val s = sound(); val p = ready(s); val t = timeline("a1", "b1")
        val guess = s.level("a1"); starts(p, t, 0)
        play(p, tone(-20.0, 1000.0, 4.0)); assertFalse("Only once it's over", s.level("a1").sure)
        starts(p, t, 1); assertTrue(s.level("a1").sure); assertEquals(6f, s.level("a1").gain, 0.1f); assertTrue(guess.gain < 0)
        // The real player ends its stream just after a song began, and then goes on with it.
        play(p, tone(-3.0, 1000.0, 0.05)); p.queueEndOfStream(); starts(p, t, 1); p.flush(AudioProcessor.StreamMetadata.DEFAULT); starts(p, t, 1)
        // A loud one is turned down while it plays.
        play(p, tone(-3.0, 1000.0, 8.0)); assertEquals(-14.0, play(p, tone(-3.0, 1000.0, 1.0)).first, 0.3)
        // Going to another place in the same song keeps what was heard.
        starts(p, t, 1); p.queueEndOfStream(); assertTrue(s.level("b1").sure)
    }

    @Test fun theEqualizerIsHeardAndNothingGetsTooLoud() {
        val s = sound(); runBlocking { settings.setEvenVolume(false) }; until("off") { s.level("a1").gain == 0f }
        s.set(Equalizer(true, listOf(6f, 0f, 0f, -4f, 0f, 0f, 0f)))
        val room = Sound.reserve(s.filters()).toDouble(); assertEquals(3.5, room, 0.5)
        val p = ready(s); starts(p, timeline("a1"), 0)
        assertEquals(-20 + 6 - room, play(p, tone(-20.0, 60.0, 2.0)).first, 0.3); assertEquals(-20 - 4 - room, play(p, tone(-20.0, 1000.0, 1.0)).first, 0.3); assertEquals(-20 - room, play(p, tone(-20.0, 14_000.0, 1.0)).first, 0.4)
        val (_, loud) = play(p, tone(0.0, 60.0, 2.0)); assertTrue("${loud.max()}", loud.all { abs(it) <= 0.981f }); assertTrue(loud.max() > 0.9f)
        s.set(s.equalizer.value.copy(on = false)); assertEquals("Exactly as it was", -20.0, play(p, tone(-20.0, 60.0, 2.0)).first, 0.01)
    }
}
