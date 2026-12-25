package app.materialbox.music.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns sound with [from] samples a second into sound with [to], so that two songs of different kinds can be mixed.
 * Every new sample is a weighted sum of the ones around it (a windowed sinc), which leaves nothing to hear of the change.
 */
internal class Resampler(from: Int, to: Int, private val channels: Int) {
    private val up: Int
    private val down: Int
    /** How many samples each new one is made from. */
    private val taps: Int
    private val weights: FloatArray

    // The last samples that came in, and where between them the next new one lies.
    private var past = FloatArray(0)
    private var kept = 0
    private var phase = 0

    init {
        val d = generateSequence(from to to) { (a, b) -> if (b == 0) null else b to a % b }.last().first
        up = to / d; down = from / d
        // What the slower one can't hold is taken out, or it would come back as other tones.
        val top = minOf(1.0, to.toDouble() / from) * 0.94
        val reach = ceil(ZEROS / top).toInt(); taps = reach * 2
        weights = FloatArray(up * taps)
        for (p in 0 until up) {
            var sum = 0.0
            for (t in 0 until taps) {
                val x = t - (reach - 1) - p.toDouble() / up
                val w = sinc(x * top) * kaiser(x / reach); sum += w; weights[p * taps + t] = w.toFloat()
            }
            for (t in 0 until taps) weights[p * taps + t] = (weights[p * taps + t] / sum).toFloat()
        }
        clear()
    }

    /** For music that has nothing to do with what came before. */
    fun clear() { kept = taps / 2 - 1; past = FloatArray(maxOf(past.size, (taps + 4096) * channels)); phase = 0 }

    /** The most frames [frames] can turn into. */
    fun most(frames: Int) = ((frames.toLong() + taps) * up / down + 2).toInt()

    /** Reads [frames] from [input], and says how many it wrote to [output]. */
    fun run(input: FloatArray, frames: Int, output: FloatArray): Int {
        if ((kept + frames) * channels > past.size) past = past.copyOf((kept + frames) * channels)
        input.copyInto(past, kept * channels, 0, frames * channels)
        val have = kept + frames
        var at = 0; var made = 0
        while (at + taps <= have) {
            val w = phase * taps
            for (c in 0 until channels) {
                var v = 0f; var i = at * channels + c
                for (t in w until w + taps) { v += past[i] * weights[t]; i += channels }
                output[made * channels + c] = v
            }
            made++
            phase += down; at += phase / up; phase %= up
        }
        past.copyInto(past, 0, at * channels, have * channels)
        kept = have - at
        return made
    }

    private companion object {
        const val ZEROS = 24
        const val BETA = 9.0
        fun sinc(x: Double) = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
        fun bessel(x: Double): Double { var sum = 1.0; var term = 1.0; var k = 1; while (term > sum * 1e-12) { term *= (x / 2 / k) * (x / 2 / k); sum += term; k++ }; return sum }
        fun kaiser(x: Double) = if (abs(x) >= 1) 0.0 else bessel(BETA * sqrt(1 - x * x)) / bessel(BETA)
    }
}
