package app.materialbox.music.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Plays stereo sound a little faster or slower, as high as it was. It's cut into short pieces that overlap, and each is
 * taken from where it continues the one before best, close to where it should be. So it's never off by more than ten milliseconds.
 */
class Stretch(rate: Int) {
    private val hop = rate * 24 / 1000
    private val reach = (rate * REACH_MS / 1000).toInt()
    private val fade = FloatArray(hop) { (0.5 - 0.5 * cos(PI * (it + 0.5) / hop)).toFloat() }
    private var data = FloatArray((hop * 8 + 8192) * 2)
    /** How much of [data] there is, and which frame of the song its first one is. */
    private var size = 0; private var base = 0L
    /** Where the next piece should come from, and what the last one would have gone on with. */
    private var next = 0.0; private var rest = -1L
    private var made = FloatArray(hop * 2); private var ready = 0; private var used = 0
    private var from = 0.0; private var speed = 1.0
    /** Where the song ends, once that's known. */
    private var stop = -1L
    private val coarse = maxOf(1, rate / 6_000)

    /** The frame of the song that's played next. */
    val at get() = if (used < ready) from + used * speed else next
    /** About how far what it gives out is behind what it was given. */
    val behind get() = hop * 3 / 2 + reach
    fun isOver(total: Long) = used == ready && next >= total - 1

    fun add(x: FloatArray, n: Int, offset: Int = 0) {
        val keep = minOf(next.toLong() - reach, if (rest >= 0) rest else Long.MAX_VALUE).coerceIn(base, base + size) - base
        if (keep > 0) { data.copyInto(data, 0, keep.toInt() * 2, size * 2); size -= keep.toInt(); base += keep }
        if ((size + n) * 2 > data.size) data = data.copyOf((size + n) * 2 + 16384)
        x.copyInto(data, size * 2, offset * 2, (offset + n) * 2); size += n
    }

    /** Writes up to [n] frames to [out], and says how many there were. With [end], silence follows what was added. */
    fun take(out: FloatArray, n: Int, wanted: Double, end: Boolean = false, offset: Int = 0): Int {
        var done = 0
        while (done < n) {
            if (used == ready && !piece(wanted, end)) break
            val c = minOf(n - done, ready - used)
            made.copyInto(out, (offset + done) * 2, used * 2, (used + c) * 2); used += c; done += c
        }
        return done
    }

    private fun piece(wanted: Double, end: Boolean): Boolean {
        val there = next.roundToInt().toLong(); val need = there + reach + hop * 2
        if (end && stop < 0) stop = base + size
        if (stop in 0..there) return false
        if (need > base + size) { if (!end) return false; val add = (need - base - size).toInt(); add(FloatArray(add * 2), add) }
        val best = if (rest < 0) there else if (wanted == 1.0 && kotlin.math.abs(rest - there) <= 1) rest else search(there)
        val a = ((if (rest < 0) best else rest) - base).toInt(); val b = (best - base).toInt()
        for (i in 0 until hop) for (c in 0..1) { val k = i * 2 + c; val old = data[a * 2 + k]; made[k] = old + (data[b * 2 + k] - old) * fade[i] }
        from = next; speed = wanted; used = 0; ready = hop
        rest = best + hop; next += hop * wanted
        return true
    }

    /** Roughly first, then exactly. */
    private fun search(there: Long): Long {
        fun like(at: Long, step: Int): Float { var xy = 0f; var yy = 1e-6f; val a = (rest - base).toInt(); val b = (at - base).toInt(); var i = 0; while (i < hop) { val x = data[(a + i) * 2] + data[(a + i) * 2 + 1]; val y = data[(b + i) * 2] + data[(b + i) * 2 + 1]; xy += x * y; yy += y * y; i += step }; return xy * kotlin.math.abs(xy) / yy }
        // In silence they're all the same, and then it's the one where it should be.
        var best = there; var most = like(there, coarse) + 1e-4f
        var d = -reach; while (d <= reach) { val p = there + d; if (p >= base) { val s = like(p, coarse); if (s > most) { most = s; best = p } }; d += coarse }
        val around = best; most = -Float.MAX_VALUE
        for (k in -coarse..coarse) { val p = around + k; if (p >= base && kotlin.math.abs(p - there) <= reach) { val s = like(p, 2); if (s > most) { most = s; best = p } } }
        return best
    }

    companion object { private const val REACH_MS = 10.0 }
}
