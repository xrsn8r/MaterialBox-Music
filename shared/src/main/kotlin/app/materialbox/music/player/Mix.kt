package app.materialbox.music.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * How one song turns into the next. The next one begins [holdMs] before the end of the first, but only quietly, until
 * after [leadMs] its first bar begins together with one of the first's. From there they change places within [ms].
 * For that the first is played at [speed] once the next one is there, which it gets to little by little before.
 */
data class Mix(val holdMs: Long, val leadMs: Long, val ms: Long, val speed: Double = 1.0, /** The bass changes over within a bar. 0 when it does along with the rest. */ val beatMs: Double = 0.0,
    /** Where in the first song the next one begins, for those that can't count from its very last sample. */ val atMs: Long = -1) {
    val onTheBeat get() = beatMs > 0

    /** How loud the one that comes is [t] milliseconds after it began, without its bass. */
    fun into(t: Double): Float { val u = if (t < leadMs) QUIET * t / leadMs else QUIET + (1 - QUIET) * gently((t - leadMs) / ms); return sin(PI / 2 * u).toFloat() }
    /** The same for the one that goes. */
    fun out(t: Double): Float = cos(PI / 2 * gently((t - leadMs) / ms)).toFloat().coerceAtLeast(0f)
    private fun swapped(t: Double) = gently((t - leadMs - ms / 2.0) / (beatMs * 4) + 0.5)
    /** Two basses at once are a mess, so they change places in the middle. */
    fun bassInto(t: Double): Float = if (!onTheBeat) into(t) else sin(PI / 2 * swapped(t)).toFloat()
    fun bassOut(t: Double): Float = if (!onTheBeat) out(t) else cos(PI / 2 * swapped(t)).toFloat().coerceAtLeast(0f)
    val overMs get() = leadMs + ms

    /** For when only [leftMs] of the first turn out to be left, as it would be heard. It fades within that, not on the beat any more, instead of ending in the middle. */
    fun within(leftMs: Double): Mix { val lead = minOf(leadMs, (leftMs / 4).toLong()); return copy(holdMs = (leftMs * speed).toLong(), leadMs = lead, ms = minOf(ms, leftMs.toLong() - lead).coerceAtLeast(1), beatMs = 0.0) }

    companion object {
        private const val QUIET = 0.12
        /** From 0 to 1 without a sudden beginning or end. */
        private fun gently(u: Double) = u.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
        /** How long a mix takes. Shorter ones sound as if the first song was cut off. */
        private val LENGTHS = 6_000.0..13_000.0
        /** The player can't have more of the next song ready in time. */
        const val MOST_MS = 18_000L
        private const val LEAD_MS = 7_000.0
        /** More would be heard as another speed. */
        private const val BEND = 0.06
        private const val CLASH = -0.15

        /** [end] is the end of one song, up to its last moment, and [start] the beginning of the next. [usualMs] is how long they blend when they have no beat in common. */
        fun of(end: Rhythm, start: Rhythm, usualMs: Long, mostMs: Long = MOST_MS): Mix {
            beats(end, start, mostMs)?.let { return it }
            // Without the silence between them.
            val quiet = (end.lengthMs - end.endsMs).toLong().coerceIn(0, mostMs / 2); val lead = start.startsMs.toLong().coerceIn(0, mostMs / 4)
            val ms = minOf(usualMs, mostMs - quiet - lead)
            return Mix(quiet + ms + lead, lead, ms)
        }

        private fun beats(end: Rhythm, start: Rhythm, mostMs: Long): Mix? {
            val a = end.beatMs ?: return null; val b = start.beatMs ?: return null
            // One may be counted twice as fast as the other.
            val times = listOf(1.0, 2.0, 0.5).minBy { abs(a * it / b - 1) }; val speed = a * times / b
            if (abs(speed - 1) > BEND) return null
            // What counts as a bar for both.
            val barA = a * times * 4
            val first = start.barAtMs - floor((start.barAtMs - start.startsMs + b * 0.1) / (b * 4)) * b * 4
            if (first > LEAD_MS) return null
            val lead = maxOf(0.0, first)
            val lengths = listOf(32, 16, 8).filter { it * b in LENGTHS }.let { if (end.fits(start) < CLASH) it.reversed() else it }
            for (count in lengths) {
                val ms = count * b
                // The last bar of the one that goes that leaves enough of it.
                val at = end.barAtMs + floor((end.endsMs + a * 0.5 - ms * speed - end.barAtMs) / barA) * barA
                val hold = end.lengthMs - at + lead * speed
                if (at < 0 || hold > mostMs) continue
                return Mix(hold.toLong(), lead.toLong(), ms.toLong(), if (abs(speed - 1) < 0.0005) 1.0 else speed, b)
            }
            return null
        }
    }
}
