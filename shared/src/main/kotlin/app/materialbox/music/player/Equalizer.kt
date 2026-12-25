package app.materialbox.music.player

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The equalizer as someone set it. [gains] are in dB, one for each of [BANDS]. */
@Serializable
data class Equalizer(val on: Boolean = false, val gains: List<Float> = FLAT) {
    val preset: Preset? get() = Preset.entries.firstOrNull { it.gains == gains }
    val flat: Boolean get() = gains.all { it == 0f }

    fun with(band: Int, gain: Float) = copy(on = true, gains = gains.mapIndexed { i, g -> if (i == band) gain.coerceIn(-MOST, MOST) else g })
    /** Something that was stored, made to fit. */
    fun sane() = if (gains.size == BANDS.size && gains.all(Float::isFinite)) copy(gains = gains.map { it.coerceIn(-MOST, MOST) }) else Equalizer()

    companion object {
        /** In Hz. */
        val BANDS = listOf(60, 150, 400, 1_000, 2_500, 6_000, 14_000)
        val FLAT = List(BANDS.size) { 0f }
        const val MOST = 12f
    }
}

enum class Preset(val label: String, vararg gains: Float) {
    FLAT("Flat", 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    BASS("More bass", 6f, 4f, 1f, 0f, 0f, 0f, 0f),
    LESS_BASS("Less bass", -6f, -4f, -1f, 0f, 0f, 0f, 0f),
    WARM("Warm", 3f, 2.5f, 1.5f, 0f, -1f, -2f, -2.5f),
    BRIGHT("Bright", 0f, 0f, 0f, 0.5f, 1.5f, 3.5f, 5f),
    VOICES("Voices", -3f, -1.5f, 1f, 3f, 3f, 1f, 0f),
    QUIET("Quiet listening", 5f, 3f, 0f, -1f, 0f, 2f, 4f),
    SMALL("Small speakers", -4f, 3f, 2f, 0f, 1f, 2f, 3f);

    val gains: List<Float> = gains.toList()
}

/**
 * One filter of the equalizer, from Robert Bristow-Johnson's cookbook. The phone calculates with [coefficients], and
 * mpv has the same filters, so both sound alike.
 */
class Filter(val kind: Kind, val hz: Double, val gain: Double) {
    enum class Kind { LOW, PEAK, HIGH }
    val q: Double get() = if (kind == Kind.PEAK) 1.0 else sqrt(0.5)

    /** b0, b1, b2, a1 and a2. Null when a song's [rate] doesn't reach that high. */
    fun coefficients(rate: Int): DoubleArray? {
        if (hz > rate * 0.45) return null
        val a = 10.0.pow(gain / 40); val w = 2 * PI * hz / rate; val c = cos(w); val alpha = sin(w) / (2 * q); val r = 2 * sqrt(a) * alpha
        val b = when (kind) {
            Kind.PEAK -> doubleArrayOf(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
            Kind.LOW -> doubleArrayOf(a * ((a + 1) - (a - 1) * c + r), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - r), (a + 1) + (a - 1) * c + r, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - r)
            Kind.HIGH -> doubleArrayOf(a * ((a + 1) + (a - 1) * c + r), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - r), (a + 1) - (a - 1) * c + r, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - r)
        }
        return doubleArrayOf(b[0] / b[3], b[1] / b[3], b[2] / b[3], b[4] / b[3], b[5] / b[3])
    }

    /** What it does to a tone at [at] Hz, in dB. */
    fun at(at: Double): Double {
        val k = coefficients(RATE)!!; val w = 2 * PI * at / RATE
        fun size(b0: Double, b1: Double, b2: Double) = hypot(b0 + b1 * cos(w) + b2 * cos(2 * w), b1 * sin(w) + b2 * sin(2 * w))
        return 20 * log10(size(k[0], k[1], k[2]) / size(1.0, k[3], k[4]))
    }

    companion object {
        private const val RATE = 96_000

        /** The filters that together do what [e] says. Each one also reaches into the bands next to it, so that's worked out first. */
        fun of(e: Equalizer): List<Filter> {
            if (e.flat) return emptyList()
            val wanted = e.gains.map(Float::toDouble)
            var set = wanted
            repeat(4) {
                val filters = make(set); val off = wanted.indices.map { i -> wanted[i] - filters.sumOf { it.at(Equalizer.BANDS[i].toDouble()) } }
                set = set.zip(solve(reach, off)) { a, b -> (a + b).coerceIn(-24.0, 24.0) }
            }
            return make(set)
        }

        /** The outermost two go on to the ends of what can be heard, so they turn between their band and the next. */
        private fun make(gains: List<Double>): List<Filter> = gains.mapIndexed { i, g ->
            val f = Equalizer.BANDS
            when (i) {
                0 -> Filter(Kind.LOW, sqrt(f[0].toDouble() * f[1]), g)
                f.lastIndex -> Filter(Kind.HIGH, sqrt(f[i].toDouble() * f[i - 1]), g)
                else -> Filter(Kind.PEAK, f[i].toDouble(), g)
            }
        }

        /** How much of a band's gain arrives at each of the others. */
        private val reach: List<List<Double>> by lazy {
            val alone = make(List(Equalizer.BANDS.size) { 6.0 })
            Equalizer.BANDS.map { hz -> alone.map { it.at(hz.toDouble()) / 6 } }
        }

        private fun solve(m: List<List<Double>>, v: List<Double>): List<Double> {
            val n = v.size; val a = Array(n) { i -> DoubleArray(n + 1) { j -> if (j < n) m[i][j] else v[i] } }
            for (i in 0 until n) {
                val p = (i until n).maxBy { abs(a[it][i]) }; val t = a[i]; a[i] = a[p]; a[p] = t
                for (r in 0 until n) if (r != i) { val f = a[r][i] / a[i][i]; for (c in i..n) a[r][c] -= f * a[i][c] }
            }
            return List(n) { a[it][n] / a[it][it] }
        }

        /** The whole curve in dB, at [points] places from [LOWEST] to [HIGHEST] Hz that are evenly spaced to the ear. */
        fun curve(filters: List<Filter>, points: Int): FloatArray = FloatArray(points) { i -> hz(i / (points - 1f)).let { hz -> filters.sumOf { it.at(hz) } }.toFloat() }

        // Chosen so that the bands are about evenly spaced, with half a space at both ends.
        const val LOWEST = 38.0
        const val HIGHEST = 22_000.0
        fun hz(place: Float) = LOWEST * (HIGHEST / LOWEST).pow(place.toDouble())
        fun place(hz: Int) = (ln(hz / LOWEST) / ln(HIGHEST / LOWEST)).toFloat()
    }
}
