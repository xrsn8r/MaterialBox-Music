package app.materialbox.music

import app.materialbox.music.player.Ear
import app.materialbox.music.player.Mix
import app.materialbox.music.player.Rhythm
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Little dance tracks, whose beat is known. */
object Beats {
    /** A bar begins [at] seconds in, and every four beats before and after that. Quiet before [from] and after [to]. */
    fun track(bpm: Double, seconds: Double, at: Double, key: Int = 0, rate: Int = Rhythm.RATE, from: Double = 0.0, to: Double = seconds): FloatArray {
        val beat = 60 / bpm; val rnd = java.util.Random(5)
        return FloatArray((rate * seconds).toInt()) { i ->
            val s = i.toDouble() / rate; val t = s - at; val n = floor(t / beat).toInt(); val u = t - n * beat; val inBar = Math.floorMod(n, 4)
            var v = 0.9 * exp(-u * 18) * sin(2 * PI * (50 * u + 5 * (1 - exp(-u * 40)))); if (inBar % 2 == 1) v += 0.3 * exp(-u * 30) * rnd.nextGaussian()
            v += 0.12 * exp(-(u % (beat / 2)) * 90) * rnd.nextGaussian()
            val root = key + listOf(0, 9, 5, 7)[Math.floorMod(Math.floorDiv(n, 4), 4)]
            for (k in listOf(0, 4, 7)) v += 0.07 * sin(2 * PI * 220 * 2.0.pow((root + k) / 12.0) * t)
            if (s < from || s >= to) 0f else (v * 0.5).toFloat()
        }
    }
}

class RhythmTest {
    private fun near(what: String, a: Double, b: Double, every: Double, by: Double) { val d = Math.floorMod(((a - b) * 1000).toLong(), (every * 1000).toLong()) / 1000.0; assertTrue("$what: $a is not $b", minOf(d, every - d) < by) }

    @Test fun findsTheBeatAndTheBar() {
        for (bpm in listOf(84.0, 90.0, 100.3, 120.0, 128.0, 140.0)) for (at in listOf(0.0, 0.21)) {
            val r = Rhythm.listen(Beats.track(bpm, 30.0, at)); val bar = 240_000 / bpm
            assertEquals("$bpm", 60_000 / bpm, r.beatMs!!, 0.06); near("$bpm", r.barAtMs, at * 1000, bar, 12.0)
        }
    }

    @Test fun isNotSureWithoutABeat() {
        val rnd = java.util.Random(3)
        assertNull(Rhythm.listen(FloatArray(20 * Rhythm.RATE) { (rnd.nextGaussian() * 0.1).toFloat() }).beatMs)
        assertNull(Rhythm.listen(FloatArray(20 * Rhythm.RATE) { (0.3 * sin(2 * PI * 330 * it / Rhythm.RATE)).toFloat() }).beatMs)
        assertNull(Rhythm.listen(FloatArray(20 * Rhythm.RATE)).beatMs); assertNull(Rhythm.listen(FloatArray(0)).beatMs)
    }

    @Test fun knowsWhereASongCanBeHeard() {
        val r = Rhythm.listen(Beats.track(120.0, 30.0, 0.5, from = 0.5, to = 26.0)); assertEquals(500.0, r.startsMs, 60.0); assertEquals(26_000.0, r.endsMs, 150.0); assertEquals(30_000.0, r.lengthMs, 1.0)
    }

    @Test fun hearsAnyKindOfSound() {
        for (rate in listOf(22_050, 44_100, 48_000, 96_000)) {
            val e = Ear(rate, 20); for (v in Beats.track(125.0, 21.0, 0.3, rate = rate)) e.add(v)
            assertTrue(e.full); assertEquals(20 * Rhythm.RATE, e.heard.size); val r = Rhythm.listen(e.heard); assertEquals("$rate", 480.0, r.beatMs!!, 0.15); near("$rate", r.barAtMs, 300.0, 1920.0, 15.0)
        }
    }

    @Test fun mixesOnTheBar() {
        val a = Rhythm.listen(Beats.track(124.0, 40.0, 0.1)); val b = Rhythm.listen(Beats.track(120.0, 25.0, 0.7)); val m = Mix.of(a, b, 6_000)
        assertTrue("$m", m.onTheBeat); assertEquals(120 / 124.0, m.speed, 0.001); assertTrue("$m", m.holdMs <= Mix.MOST_MS && m.ms >= 4_000)
        // The bar of the next one that they meet on, and where the first is by then.
        near("next", m.leadMs.toDouble(), 700.0, 2_000.0, 14.0); near("first", 40_000 - m.holdMs + m.leadMs * m.speed, 100.0, 240_000 / 124.0, 25.0)
        assertTrue("It's not over before that", 40_000 - m.holdMs + m.overMs * m.speed <= 40_300)
        // They trade places, and there's never more than one bass.
        assertEquals(0f, m.into(0.0), 0.001f); assertEquals(1f, m.into(m.overMs.toDouble()), 0.001f); assertEquals(1f, m.out(m.leadMs.toDouble()), 0.001f); assertEquals(0f, m.out(m.overMs.toDouble()), 0.001f)
        for (t in 0..m.overMs step 20) assertTrue("$t", m.bassInto(t.toDouble()).let { it * it } + m.bassOut(t.toDouble()).let { it * it } < 1.001)
    }

    @Test fun halfTheTempoGoesTogetherToo() {
        val m = Mix.of(Rhythm.listen(Beats.track(140.0, 40.0, 0.0)), Rhythm.listen(Beats.track(72.0, 25.0, 0.4)), 6_000); assertTrue("$m", m.onTheBeat); assertEquals(144 / 140.0, 1 / m.speed * 1.0, 0.06)
    }

    @Test fun blendsWhatDoesNotGoTogether() {
        val a = Rhythm.listen(Beats.track(124.0, 40.0, 0.1, to = 37.0)); val b = Rhythm.listen(Beats.track(100.0, 25.0, 0.4, from = 0.4)); val m = Mix.of(a, b, 6_000)
        assertTrue("$m", !m.onTheBeat && m.speed == 1.0); assertEquals("Without the silence", 3_000.0 + 6_000 + 400, m.holdMs.toDouble(), 250.0); assertEquals(6_000L, m.ms)
        assertNotNull(m); assertTrue("Keys that clash for less long", Mix.of(Rhythm.listen(Beats.track(120.0, 40.0, 0.0)), Rhythm.listen(Beats.track(120.0, 25.0, 0.0, key = 6)), 6_000).ms <= Mix.of(Rhythm.listen(Beats.track(120.0, 40.0, 0.0)), Rhythm.listen(Beats.track(120.0, 25.0, 0.0)), 6_000).ms)
    }
}
