package app.materialbox.music.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What was heard in a piece of a song. All times are in milliseconds from the start of that piece.
 * [beatMs] is the time from one beat to the next, and null when there's no steady beat that's sure enough to mix on.
 */
class Rhythm(
    val lengthMs: Double, val beatMs: Double?,
    /** One of the beats that begin a bar. */ val barAtMs: Double,
    /** Where it can first and last be heard. */ val startsMs: Double, val endsMs: Double,
    /** How much there is of each of the twelve notes. */ private val notes: DoubleArray,
) {
    val barMs get() = beatMs?.times(4)

    /** -1 to 1. Songs in keys that belong together are well above 0. */
    fun fits(other: Rhythm): Double {
        val a = notes; val b = other.notes; val ma = a.average(); val mb = b.average()
        var up = 0.0; var pa = 0.0; var pb = 0.0
        for (i in 0..11) { up += (a[i] - ma) * (b[i] - mb); pa += (a[i] - ma).pow(2); pb += (b[i] - mb).pow(2) }
        return if (pa * pb <= 0) 0.0 else up / sqrt(pa * pb)
    }

    companion object {
        /** What [listen] wants to hear. */
        const val RATE = 11_025
        private const val WINDOW = 1024
        private const val HOP = 128
        private const val MS = HOP * 1000.0 / RATE
        private const val EARLY_MS = 19.0
        private const val BANDS = 24
        private const val SLOWEST = 66.0
        private const val FASTEST = 184.0

        /** Works out the rhythm of a piece of at most a minute or so. One channel, at [RATE]. */
        fun listen(x: FloatArray): Rhythm {
            val length = x.size * 1000.0 / RATE
            val (from, to) = audible(x)
            val n = (x.size - WINDOW) / HOP + 1
            val nothing = Rhythm(length, null, 0.0, from, to, DoubleArray(12))
            if (n < 8_000 / MS) return nothing

            // How much new sound begins in every moment, over all pitches and for the bass alone.
            val window = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / WINDOW) }
            val bin = RATE.toDouble() / WINDOW
            val edges = IntArray(BANDS + 1) { b -> (40 * (5_000.0 / 40).pow(b.toDouble() / BANDS) / bin).roundToInt() }.also { for (i in 1..BANDS) if (it[i] <= it[i - 1]) it[i] = it[i - 1] + 1 }
            val note = IntArray(WINDOW / 2) { k -> val hz = k * bin; if (hz < 180 || hz > 2_000) -1 else ((12 * ln(hz / 440) / ln(2.0)).roundToInt() % 12 + 12) % 12 }
            val onset = DoubleArray(n); val low = DoubleArray(n); val notes = DoubleArray(12); val change = DoubleArray(n)
            val re = DoubleArray(WINDOW); val im = DoubleArray(WINDOW); var before = DoubleArray(BANDS); var now = DoubleArray(BANDS)
            val chroma = Array(n) { FloatArray(12) }
            for (f in 0 until n) {
                for (i in 0 until WINDOW) { re[i] = x[f * HOP + i] * window[i]; im[i] = 0.0 }
                fft(re, im)
                for (b in 0 until BANDS) {
                    var p = 0.0; for (k in edges[b] until minOf(edges[b + 1], WINDOW / 2)) p += re[k] * re[k] + im[k] * im[k]
                    now[b] = ln(1 + 1_000 * sqrt(p) / WINDOW)
                    if (f > 0) { val rise = maxOf(0.0, now[b] - before[b]); onset[f] += rise; if (b < 5) low[f] += rise }
                }
                for (k in 1 until WINDOW / 2) if (note[k] >= 0) { val a = sqrt(re[k] * re[k] + im[k] * im[k]); chroma[f][note[k]] += a.toFloat(); notes[note[k]] += a }
                val t = before; before = now; now = t
            }
            // Above what's usual around it, so loud parts don't count more.
            val sharp = whiten(onset); val deep = whiten(low)
            val mean = sharp.average().takeIf { it > 1e-9 } ?: return nothing

            // The time between beats: how much it's like itself a beat, two and four beats later.
            val like = DoubleArray((60_000 / SLOWEST / MS * 4).toInt() + 3) { lag -> if (lag >= n) 0.0 else { var s = 0.0; for (i in 0 until n - lag) s += sharp[i] * sharp[i + lag]; s / (n - lag) } }
            fun at(a: DoubleArray, p: Double): Double { val i = p.toInt(); return if (i < 0 || i + 1 >= a.size) 0.0 else a[i] + (a[i + 1] - a[i]) * (p - i) }
            var best = 0.0; var most = -1.0; var bpm = SLOWEST
            while (bpm <= FASTEST) {
                val lag = 60_000 / bpm / MS
                val s = (at(like, lag) + 0.7 * at(like, lag * 2) + 0.5 * at(like, lag * 4)) * exp(-0.5 * (ln(bpm / 118) / 0.55).pow(2))
                if (s > most) { most = s; best = lag }
                bpm *= 1.004
            }
            // Exactly, and where the beats are: the comb that catches the most.
            fun comb(lag: Double, phase: Double, a: Int = 0, b: Int = n): Double { var s = 0.0; var c = 0; var p = phase + kotlin.math.ceil((a - phase) / lag) * lag; while (p < b - 1) { s += at(sharp, p); c++; p += lag }; return if (c == 0) 0.0 else s / c }
            var lag = best; var phase = 0.0; most = -1.0
            for ((wide, steps) in listOf(0.012 to 24, 0.0012 to 12, 0.00015 to 8)) {
                val middle = lag; val around = phase
                for (i in -steps..steps) {
                    val l = middle * (1 + wide * i / steps)
                    // Turning around the middle of the piece, so the place of the beats and their distance can be found one after the other.
                    if (wide > 0.01) { var p = 0.0; while (p < l) { val s = comb(l, p); if (s > most) { most = s; lag = l; phase = p }; p += 0.5 } }
                    else for (j in -12..12) { val p = around + j * 0.15 - (l - middle) * (n / 2.0 / middle).roundToInt(); val s = comb(l, p); if (s > most) { most = s; lag = l; phase = p } }
                }
            }
            // A sure beat stands out, and is at the same place in both halves.
            fun offset(a: Int, b: Int): Double { var top = -1.0; var where = 0.0; var d = -lag / 2; while (d < lag / 2) { val s = comb(lag, phase + d, a, b); if (s > top) { top = s; where = d }; d += 0.25 }; return where * MS }
            val stands = most / mean; val drift = maxOf(abs(offset(0, n / 2)), abs(offset(n / 2, n)))
            val steady = stands > SURE && drift < 32 && lag * MS in 60_000 / FASTEST * 0.97..60_000 / SLOWEST * 1.03

            // Which of four beats begins the bar: where the bass comes in and the harmony changes.
            val beats = generateSequence(phase + kotlin.math.ceil(-phase / lag) * lag) { it + lag }.takeWhile { it < n - 1 }.toList()
            val chord = beats.zipWithNext { a, b -> DoubleArray(12).also { c -> for (f in a.toInt() until b.toInt()) for (i in 0..11) c[i] += chroma[f][i].toDouble() }.let { c -> val s = sqrt(c.sumOf { it * it }).coerceAtLeast(1e-9); DoubleArray(12) { c[it] / s } } }
            val score = DoubleArray(4)
            val deepMean = deep.average().coerceAtLeast(1e-9)
            for (i in chord.indices) {
                val p = beats[i]; val hit = (maxOf(at(deep, p - 1), at(deep, p), at(deep, p + 1)) / deepMean).coerceAtMost(12.0)
                val turned = if (i == 0) 0.0 else 1 - chord[i].indices.sumOf { chord[i][it] * chord[i - 1][it] }
                score[i % 4] += hit / 12 + 3 * turned
            }
            val bar = score.indices.maxBy { score[it] }
            // A moment is heard in the middle of its window, and noticed a little before that.
            val shift = WINDOW / 2 * 1000.0 / RATE + EARLY_MS
            return Rhythm(length, if (steady) lag * MS else null, (beats.getOrElse(bar) { 0.0 }) * MS + shift, from, to, notes)
        }

        /** For tests: how sure it is. */
        internal const val SURE = 4.5

        private fun whiten(x: DoubleArray): DoubleArray {
            val r = (350 / MS).toInt(); var sum = 0.0; val y = DoubleArray(x.size)
            for (i in 0 until minOf(r, x.size)) sum += x[i]
            for (i in x.indices) {
                if (i + r < x.size) sum += x[i + r]; if (i - r - 1 >= 0) sum -= x[i - r - 1]
                val c = minOf(x.size - 1, i + r) - maxOf(0, i - r) + 1
                y[i] = maxOf(0.0, x[i] - sum / c)
            }
            return y
        }

        /** Without the silence around it, and without the very end of a long fade. A quiet ending still belongs to the song. */
        private fun audible(x: FloatArray): Pair<Double, Double> {
            val step = RATE / 20; val n = x.size / step; if (n == 0) return 0.0 to 0.0
            val db = DoubleArray(n) { i -> var s = 0.0; for (k in i * step until (i + 1) * step) s += x[k] * x[k]; 10 * log10(s / step + 1e-12) }
            val usual = db.sorted()[n * 7 / 10]
            val first = db.indexOfFirst { it > maxOf(-52.0, usual - 34) }; if (first < 0) return 0.0 to 0.0
            val last = db.indexOfLast { it > maxOf(-55.0, usual - 32) }
            return first * 50.0 to (maxOf(last, first) + 1) * 50.0
        }

        private fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size; var j = 0
            for (i in 1 until n) { var b = n shr 1; while (j and b != 0) { j = j xor b; b = b shr 1 }; j = j xor b; if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val c = im[i]; im[i] = im[j]; im[j] = c } }
            var size = 2
            while (size <= n) {
                val wr = COS.getValue(size); val wi = SIN.getValue(size); val half = size / 2
                for (s in 0 until n step size) for (k in 0 until half) {
                    val a = s + k; val b = a + half; val tr = re[b] * wr[k] - im[b] * wi[k]; val ti = re[b] * wi[k] + im[b] * wr[k]
                    re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                }
                size *= 2
            }
        }
        private val SIZES = generateSequence(2) { it * 2 }.takeWhile { it <= WINDOW }.toList()
        private val COS = SIZES.associateWith { s -> DoubleArray(s / 2) { cos(2 * PI * it / s) } }
        private val SIN = SIZES.associateWith { s -> DoubleArray(s / 2) { -sin(2 * PI * it / s) } }
    }
}

/** Collects sound of any kind as one channel at [Rhythm.RATE]. */
class Ear(private val rate: Int, seconds: Int) {
    private val most = seconds * Rhythm.RATE
    private var data = FloatArray(minOf(most, 20 * Rhythm.RATE))
    private var size = 0; private var sum = 0.0; private var count = 0; private var due = 0.0
    val full get() = size >= most
    val heard: FloatArray get() = data.copyOf(size)

    fun add(v: Float) {
        sum += v; count++; due += Rhythm.RATE.toDouble() / rate
        if (due < 1) return
        due -= 1
        if (size < most) { if (size == data.size) data = data.copyOf(minOf(most, size * 2)); data[size++] = (sum / count).toFloat() }
        sum = 0.0; count = 0
    }
}
