package app.materialbox.music.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Measures how loud music is, the way EBU R 128 and ITU-R BS.1770 describe it: the sound is filtered to be like what
 * ears notice, its power is taken over windows of 400 ms, and the quiet ones don't count.
 */
class LoudnessMeter(private val rate: Int, private val channels: Int) {
    private val high: DoubleArray
    private val low: DoubleArray
    // Two values for each filter and channel.
    private val state = Array(channels) { DoubleArray(4) }
    private val step = rate / 10
    private var frames = 0
    private var power = 0.0
    /** The power of the last four tenths of a second. */
    private val last = DoubleArray(4)
    private var steps = 0L
    private val counts = IntArray(BINS)
    /** The loudest sample so far. */
    var peak = 0f; private set
    val seconds: Float get() = steps / 10f

    init {
        var k = tan(PI * 1681.974450955533 / rate); val q = 0.7071752369554196; val vh = 10.0.pow(3.999843853973347 / 20); val vb = vh.pow(0.4996667741545416); val a0 = 1 + k / q + k * k
        high = doubleArrayOf((vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
        k = tan(PI * 38.13547087602444 / rate); val q2 = 0.5003270373238773; val b0 = 1 + k / q2 + k * k
        low = doubleArrayOf(1.0, -2.0, 1.0, 2 * (k * k - 1) / b0, (1 - k / q2 + k * k) / b0)
    }

    /** One sample for every channel. */
    fun add(frame: FloatArray) {
        for (c in 0 until channels) {
            // The bass channel of surround sound doesn't count, and the ones behind you count more.
            if (channels >= 6 && c == 3) continue
            val x = frame[c]; val s = state[c]
            if (abs(x) > peak) peak = abs(x)
            val y = high[0] * x + s[0]
            s[0] = high[1] * x - high[3] * y + s[1]; s[1] = high[2] * x - high[4] * y
            val z = y + s[2]
            s[2] = low[1] * y - low[3] * z + s[3]; s[3] = y - low[4] * z
            power += z * z * (if (channels >= 5 && c >= channels - 2) 1.41 else if (channels == 1) 2.0 else 1.0)
        }
        if (++frames == step) {
            last[(steps % 4).toInt()] = power / step; steps++; frames = 0; power = 0.0
            if (steps >= 4) { val db = lufs(last.sum() / 4); if (db >= QUIETEST) counts[((db - QUIETEST) * 10).toInt().coerceAtMost(BINS - 1)]++ }
        }
    }

    /** In LUFS. Null as long as there was only silence. */
    val loudness: Float? get() {
        val all = mean(0) ?: return null
        return mean(((lufs(all) - 10 - QUIETEST) * 10).toInt().coerceAtLeast(0))?.let { lufs(it).toFloat() }
    }

    private fun mean(from: Int): Double? {
        var n = 0L; var sum = 0.0
        for (i in from until BINS) if (counts[i] > 0) { n += counts[i]; sum += counts[i] * POWER[i] }
        return if (n == 0L) null else sum / n
    }

    private companion object {
        const val QUIETEST = -70.0
        const val BINS = 800
        fun lufs(power: Double) = -0.691 + 10 * log10(power)
        /** The power in the middle of each tenth of a dB. */
        val POWER = DoubleArray(BINS) { 10.0.pow((QUIETEST + (it + 0.5) / 10 + 0.691) / 10) }
    }
}
