package app.materialbox.music

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.FakeTimeline.TimelineWindowDefinition
import app.materialbox.music.player.BlendProcessor
import kotlin.math.exp
import app.materialbox.music.player.Mix
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Songs that blend into each other, with the player's own way of handing over the sound. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class BlendTest {
    private val blend = BlendProcessor().apply { on = true }
    private val line = AudioProcessingPipeline(ImmutableList.of(blend))
    private val songs: Timeline = FakeTimeline(*listOf("a", "b", "c").map { TimelineWindowDefinition.Builder().setUid(it).setMediaItem(MediaItem.Builder().setMediaId(it).setUri("a:$it").build()).setDurationUs(9_000_000).build() }.toTypedArray())

    /** What the speaker got, and the most it had to do without while the songs came in. */
    private var heard = ArrayList<Float>()
    private var taken = 0.0
    private var given = 0.0
    private var behind = 0.0

    private fun tone(hz: Double, seconds: Double, rate: Int = 44_100, level: Double = 0.4, from: Int = 0) = FloatArray((rate * seconds).toInt()) { (level * sin(2 * PI * hz * (it + from) / rate)).toFloat() }
    private fun drain(rate: Int) { while (true) { val o = line.output; if (!o.hasRemaining()) break; given += o.remaining() / 8.0 / rate; while (o.hasRemaining()) { heard += o.getFloat(); o.getFloat() } } }

    /** Like the player does it: the new kind of sound is announced, the song before is finished, and only then the next one begins. */
    private fun begin(song: Int, rate: Int = 44_100, channels: Int = 2, atMs: Long = 0): AudioProcessor.AudioFormat {
        val before = line.outputAudioFormat
        val to = line.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_FLOAT))
        val about = AudioProcessor.StreamMetadata.Builder().setTimeline(songs).setPeriodUid(songs.getUidOfPeriod(song)).setPositionOffsetUs(atMs * 1000).build()
        if (before.sampleRate > 0) finish(before.sampleRate)
        line.flush(about)
        // It does that twice, to set its clock.
        if (before.sampleRate > 0) { finish(to.sampleRate); line.flush(about) }
        return to
    }
    private fun finish(rate: Int = 44_100) { line.queueEndOfStream(); var tries = 0; while (!line.isEnded) { drain(rate); check(tries++ < 1000) } }

    private fun play(sound: FloatArray, rate: Int = 44_100, channels: Int = 2, out: Int = 44_100) {
        for (from in sound.indices step 1_152) {
            val to = minOf(from + 1_152, sound.size); val b = ByteBuffer.allocateDirect((to - from) * 4 * channels).order(ByteOrder.nativeOrder())
            for (i in from until to) repeat(channels) { b.putFloat(sound[i]) }; b.flip()
            while (b.hasRemaining()) { line.queueInput(b); drain(out) }
            taken += (to - from).toDouble() / rate; behind = maxOf(behind, taken - given)
        }
    }
    private fun plan(ms: Long, song: String = "a", length: Long = 9_000) { blend.plan = BlendProcessor.Plan(song, "b", ms, length) }
    private fun loudness(from: Double, seconds: Double, rate: Int = 44_100) = heard.subList((from * rate).toInt(), ((from + seconds) * rate).toInt()).let { 20 * log10(sqrt(it.sumOf { v -> v.toDouble() * v } / it.size * 2)) }
    /** How much of what's heard from [from] on isn't the tone of [hz], in dB. */
    private fun dirt(hz: Double, from: Int, n: Int, rate: Int = 44_100): Double {
        val x = heard.subList(from, from + n); var s = 0.0; var c = 0.0
        x.forEachIndexed { i, v -> s += v * sin(2 * PI * hz * i / rate); c += v * cos(2 * PI * hz * i / rate) }; s *= 2.0 / n; c *= 2.0 / n
        val rest = x.withIndex().sumOf { (i, v) -> (v - s * sin(2 * PI * hz * i / rate) - c * cos(2 * PI * hz * i / rate)).let { it * it } }
        return 10 * log10(rest / x.sumOf { it.toDouble() * it })
    }

    @Test fun theEndOfOneSongPlaysWithTheBeginningOfTheNext() {
        val a = tone(440.0, 9.0); val b = tone(1000.0, 6.0)
        begin(0); plan(3_000); play(a)
        assertEquals("The end is held back", 6.0, given, 0.05); assertTrue("Never too little at once: $behind", behind < 3.06)
        val before = given; begin(1); blend.plan = null; assertEquals("Nothing in between", before, given, 0.0); play(b)
        assertEquals("Shorter by the time they share", 12.0, given, 0.05)
        val turn = heard.size - b.size
        assertArrayEquals("As it is until then", a.copyOf(turn), heard.subList(0, turn).toFloatArray(), 0f)
        val left = a.size - turn; assertEquals(3.0, left / 44_100.0, 0.03)
        for (i in 0..29) assertEquals("$i", -8.0, loudness(turn / 44_100.0 + i * 0.098, 0.098), 0.35)
        assertTrue("The next one begins quietly", dirt(440.0, turn, 4410) < -20); assertTrue("and has the place to itself in the end", dirt(1000.0, turn + left - 4410, 4410) < -20)
        assertArrayEquals("and is as it is after that", b.copyOfRange(left, b.size), heard.subList(turn + left, heard.size).toFloatArray(), 0f)
    }

    /** While the end is taken in, the speaker still gets something from every bit of it. */
    @Test fun theSpeakerNeverWaits() {
        begin(0); plan(4_000); var dry = 0.0; var longest = 0.0
        for (piece in tone(440.0, 9.0).toList().chunked(1_152)) { val g = given; play(piece.toFloatArray()); dry = if (given - g > piece.size / 44_100.0 * 0.4) 0.0 else dry + 1; longest = maxOf(longest, dry) }
        assertEquals(0.0, longest, 0.0)
    }

    @Test fun songsOfDifferentKindsBlendToo() {
        for ((rate, channels) in listOf(48_000 to 2, 96_000 to 1, 192_000 to 2, 22_050 to 1)) {
            line.reset(); heard.clear(); taken = 0.0; given = 0.0; behind = 0.0
            assertEquals(44_100, begin(0).sampleRate); plan(2_000); play(tone(440.0, 9.0))
            val to = begin(1, rate, channels); assertEquals("The speaker stays open", AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT), to); blend.plan = null
            play(tone(1000.0, 5.0, rate), rate, channels)
            assertEquals("$rate", 12.0, given, 0.05); assertEquals(-8.0, loudness(11.0, 0.9), 0.05)
            val clean = dirt(1000.0, heard.size - 44_100, 44_100); assertTrue("$rate: $clean", clean < -85)
        }
    }

    @Test fun albumsGoOnWithoutAGapInTheNewKindToo() {
        begin(0); plan(2_000); play(tone(440.0, 9.0)); begin(1, 48_000); blend.plan = null; play(tone(1000.0, 4.0, 48_000), 48_000)
        // One long tone, cut in two songs.
        assertEquals(44_100, begin(2, 48_000).sampleRate); play(tone(1000.0, 3.0, 48_000, from = 192_000), 48_000)
        val clean = dirt(1000.0, heard.size - 4 * 44_100, 4 * 44_100); assertTrue("$clean", clean < -85)
        // After an interruption the speaker can be opened the way this one likes.
        line.reset(); assertEquals(48_000, begin(2, 48_000).sampleRate)
    }

    @Test fun withoutANextSongEverythingIsHeard() {
        val a = tone(440.0, 9.0); begin(0); plan(3_000); play(a.copyOf(300_000)); blend.plan = null; play(a.copyOfRange(300_000, a.size)); finish()
        assertArrayEquals(a, heard.toFloatArray(), 0f)
        // One the first can't be mixed with.
        line.reset(); heard.clear(); given = 0.0; begin(0); plan(3_000); play(a); assertEquals(6, begin(1, 48_000, 6).channelCount); assertArrayEquals(a, heard.toFloatArray(), 0f)
    }

    @Test fun startingLateBlendsForLessLong() {
        begin(0, atMs = 6_000); plan(4_000); play(tone(440.0, 3.0)); val held = 3 - given; assertEquals("Three fifths of what was left", 1.8, held, 0.06)
        begin(1); play(tone(1000.0, 5.0)); assertEquals(8 - held, given, 0.01)
        // Only told when there's nothing left to blend.
        line.reset(); given = 0.0; begin(0, atMs = 8_700); plan(4_000); play(tone(440.0, 0.3)); assertEquals(0.3, given, 0.001)
    }

    @Test fun twoLoudSongsAreNotTooMuch() {
        begin(0); plan(3_000); play(tone(440.0, 9.0, level = 0.97)); begin(1); blend.plan = null; play(tone(1000.0, 8.0, level = 0.97))
        assertTrue("${heard.maxOf { abs(it) }}", heard.all { abs(it) <= 1f }); assertEquals("Loud again after that", 20 * log10(0.97), loudness(13.0, 1.0), 0.02)
        val steps = heard.zipWithNext { x, y -> abs(x - y) }.max(); assertTrue("No clicks: $steps", steps < 0.97 * 2 * PI * 1440 / 44_100)
    }

    /** Both songs' beats, from the moment the next one begins: they come together, and the first one's are as far apart as the next one's. */
    @Test fun songsMeetOnTheBeat() {
        for ((tempo, rate) in listOf(124.0 to 44_100, 118.0 to 44_100, 120.0 to 44_100, 124.0 to 48_000)) {
            line.reset(); heard.clear(); taken = 0.0; given = 0.0; behind = 0.0
            // The first only ticks high and the next low, so each can be found again.
            fun ticks(bpm: Double, seconds: Double, at: Double, hz: Double, rate: Int) = FloatArray((rate * seconds).toInt()) { val t = it.toDouble() / rate - at; val u = if (t < 0) 1.0 else t % (60 / bpm); (0.5 * exp(-u * 60) * sin(2 * PI * hz * u)).toFloat() }
            val seconds = 39.0; val mix = Mix(12_000, 1_000, 8_000, 120 / tempo, 500.0).let { m -> val beat = 60 / tempo; val from = seconds - 12.0; val meet = kotlin.math.ceil((from + 1.0 * m.speed) / beat) * beat; m.copy(holdMs = ((seconds - meet + 1.0 * m.speed) * 1000).toLong()) }
            begin(0); blend.plan = BlendProcessor.Plan("a", "b", mix.holdMs, 39_000, mix); play(ticks(tempo, seconds, 0.0, 3_000.0, 44_100))
            val turn = heard.size / 44_100.0; begin(1, rate); blend.plan = null; play(ticks(120.0, 14.0, 1.0, 600.0, rate), rate, out = 44_100)
            // Where something of that height begins, from its loudness every millisecond.
            fun begins(hz: Double, from: Double, to: Double): List<Double> {
                val n = 88; val loud = DoubleArray(((to - from) * 1000).toInt()) { ms -> val i0 = ((from + ms / 1000.0) * 44_100).toInt(); var s = 0.0; var c = 0.0; for (i in 0 until n) { val v = heard.getOrElse(i0 + i) { 0f }; s += v * sin(2 * PI * hz * i / 44_100); c += v * cos(2 * PI * hz * i / 44_100) }; sqrt(s * s + c * c) }
                val out = ArrayList<Double>(); var i = 1; while (i < loud.size) { if (loud[i] > 2.2 && loud[i - 1] <= 2.2) { out += from + i / 1000.0; i += 200 } else i++ }; return out
            }
            val old = begins(3_000.0, turn + 1.5, turn + 5.0); val new = begins(600.0, turn + 3.8, turn + 9.0)
            assertTrue("$tempo: $old $new", old.size in 6..8 && new.size in 9..11)
            for (t in old) { val d = ((t - turn - 1.0) % 0.5 + 0.5) % 0.5; assertTrue("$tempo at $rate: $t is off the beat by $d", minOf(d, 0.5 - d) < 0.014) }
            for (t in new) { val d = ((t - turn - 1.0) % 0.5 + 0.5) % 0.5; assertTrue("$t", minOf(d, 0.5 - d) < 0.006) }
            assertTrue("Never too little at once: $behind", behind < 13.5)
            assertArrayEquals("As it is before it changes its tempo", ticks(tempo, 15.0, 0.0, 3_000.0, 44_100), heard.subList(0, 15 * 44_100).toFloatArray(), 0f)
        }
    }

    @Test fun oneBassAtATime() {
        val mix = Mix(9_000, 0, 8_000, 1.0, 500.0); begin(0); blend.plan = BlendProcessor.Plan("a", "b", 9_000, 30_000, mix); play(tone(50.0, 30.0)); val turn = heard.size
        begin(1); blend.plan = null; play(tone(60.0, 12.0))
        fun much(hz: Double, at: Double): Double { val n = 44_100 / 2; var s = 0.0; var c = 0.0; for (i in 0 until n) { val v = heard[turn + (at * 44_100).toInt() + i]; s += v * sin(2 * PI * hz * i / 44_100); c += v * cos(2 * PI * hz * i / 44_100) }; return 2 * sqrt(s * s + c * c) / n }
        assertTrue("${much(50.0, 2.5)} ${much(60.0, 2.5)}", much(50.0, 2.5) > 0.35 && much(60.0, 2.5) < 0.16); assertTrue("${much(50.0, 5.0)} ${much(60.0, 5.0)}", much(60.0, 5.0) > 0.35 && much(50.0, 5.0) < 0.16)
        assertArrayEquals("The next one is as it is after that", tone(60.0, 12.0).copyOfRange(10 * 44_100, 12 * 44_100), heard.subList(turn + 10 * 44_100, turn + 12 * 44_100).toFloatArray(), 0f)
    }

    /** Some files say they're longer than they are, so there's less of the end to play than was thought. */
    @Test fun aSongThatEndsEarlierStillFades() {
        for (speed in listOf(1.0, 1.04)) for (missing in listOf(1.0, 4.0, 7.0)) {
            line.reset(); heard.clear(); given = 0.0; val mix = Mix(12_000, 400, 9_000, speed, 500.0)
            begin(0); blend.plan = BlendProcessor.Plan("a", "b", 12_000, 39_000, mix); play(tone(3_000.0, 39 - missing)); val turn = heard.size
            begin(1); blend.plan = null; play(tone(600.0, 16.0))
            // How loud the first one is every tenth of a second, whatever its speed does to the phase.
            val n = 4_410; val levels = (turn - 10 * n until heard.size - n step n).map { at -> var s = 0.0; var c = 0.0; for (i in 0 until n) { val v = heard[at + i] * (0.5 - 0.5 * cos(2 * PI * i / n)); s += v * sin(2 * PI * 3_000 * i / 44_100); c += v * cos(2 * PI * 3_000 * i / 44_100) }; 4 * sqrt(s * s + c * c) / n / 0.4 }
            val drop = levels.zipWithNext { x, y -> x - y }.max(); assertTrue("$speed, $missing s missing: it stops at once, by $drop: ${levels.map { (it * 100).toInt() }}", drop < 0.12)
            assertTrue("$speed, $missing: gone in the end", levels.takeLast(20).all { it < 0.01 })
        }
    }

    /** Told too late for the bar they were to meet on, or with no song after it after all. */
    @Test fun aMixThatCannotBe() {
        val mix = Mix(12_000, 1_000, 8_000, 1.05, 500.0); val a = tone(440.0, 39.0)
        begin(0, atMs = 29_000); blend.plan = BlendProcessor.Plan("a", "b", 12_000, 39_000, mix); play(tone(440.0, 10.0)); assertEquals(6.0, 10 - given, 0.1)
        begin(1); blend.plan = null; play(tone(1000.0, 9.0)); assertEquals(13.0, given, 0.1)
        line.reset(); heard.clear(); given = 0.0; begin(0); blend.plan = BlendProcessor.Plan("a", "b", 12_000, 39_000, mix); play(a); blend.plan = null; finish()
        assertEquals("All of it is heard, a little faster at times", 38.3, given, 0.7); assertTrue(heard.takeLast(44_100).any { abs(it) > 0.3 })
    }
}
