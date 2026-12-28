package app.materialbox.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import app.materialbox.music.data.LyricLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A piece of a word in one row of the text, and when the light crosses it. [to] is left of [from] in scripts written from the right. */
internal class Stretch(val row: Int, val from: Float, val to: Float, val start: Float, val end: Float)

/** Where the light is in a line that's sung word by word, and how much it glows. [words] are the times they start and end. */
internal class Sweep(private val words: List<LongRange>, private val stretches: List<Stretch>) {
    /** How much of the glow was left from the word before when each began. */
    private val left = FloatArray(words.size).also { for (i in 1 until words.size) { val w = words[i - 1]; it[i] = rise(it[i - 1], (w.last - w.first).toFloat()) * fall((words[i].first - w.last).toFloat()) } }

    private fun rise(from: Float, ms: Float) = from + (1 - from) * (ms / RISE_MS).coerceIn(0f, 1f)
    private fun fall(ms: Float) = 1 - (ms / FALL_MS).coerceIn(0f, 1f)

    /** The piece it's in, or was in last. Null before the first. */
    fun piece(at: Float) = stretches.lastOrNull { it.start <= at }
    fun x(p: Stretch, at: Float) = p.from + (p.to - p.from) * if (p.end <= p.start) 1f else ((at - p.start) / (p.end - p.start)).coerceIn(0f, 1f)

    /** From 0 to 1. It never jumps, fades in a pause, and swells on a long note. */
    fun glow(at: Float): Float {
        val i = words.indexOfLast { it.first <= at }; if (i < 0) return 0f
        val w = words[i]; val length = (w.last - w.first).toFloat(); val into = (at - w.first).coerceAtMost(length)
        val long = ((length - LONG_MS) / LONG_MS).coerceIn(0f, 1f)
        return rise(left[i], into) * fall(at - w.last) * (CALM + (1 - CALM) * long * sin(PI.toFloat() * if (length > 0) into / length else 0f))
    }

    companion object {
        private const val RISE_MS = 160f
        /** How long the glow takes to go after a word. */
        const val FALL_MS = 450f
        /** From here on a note counts as held. */
        private const val LONG_MS = 600f
        private const val CALM = 0.55f

        /** [edge] is half as wide as the soft edge of the light. It starts that far before a row and ends that far after it. */
        fun of(line: LyricLine, until: Long, text: TextLayoutResult, edge: Float): Sweep {
            val times = line.sungAt(until); val all = ArrayList<Stretch>(); var at = 0
            line.words.forEachIndexed { i, w ->
                val from = at; at += w.text.length
                val pieces = ArrayList<Triple<Int, Float, Float>>()
                for (row in text.getLineForOffset(from)..text.getLineForOffset(at - 1)) {
                    val first = text.getLineStart(row); val last = text.getLineEnd(row, visibleEnd = true)
                    val a = maxOf(from, first); val b = minOf(at, last)
                    if (a >= b) continue
                    val back = text.getParagraphDirection(a) == ResolvedTextDirection.Rtl; val way = if (back) -1 else 1
                    val start = if (a > first) text.getHorizontalPosition(a, true) else (if (back) text.getLineRight(row) else text.getLineLeft(row)) - edge * way
                    val end = if (b < last) text.getHorizontalPosition(b, true) else (if (back) text.getLineLeft(row) else text.getLineRight(row)) + edge * way
                    pieces += Triple(row, start, end)
                }
                // A word on two rows takes as long on each as there is of it.
                val whole = pieces.sumOf { abs(it.third - it.second).toDouble() }.toFloat().coerceAtLeast(1f)
                var t = times[i].first.toFloat(); val length = times[i].last - times[i].first
                for ((row, a, b) in pieces) { val end = t + length * abs(b - a) / whole; all += Stretch(row, a, b, t, end); t = end }
            }
            return Sweep(times, all)
        }
    }
}

/** How bright a line is while it isn't sung, and how bright the words are that are still to come in the one that is. */
internal const val RESTING = 0.45f
private const val WAITING = 0.48f

/** Leaves the text as it is until its layout is known. */
internal class SungText { var layout by mutableStateOf<TextLayoutResult?>(null) }

/**
 * Lets light glide over a line in time with its words, with a glow around it. [at] is the time in the song and [light] how
 * far the line has come forward; both are only read while drawing, so nothing else has to be worked out for each frame.
 */
@Composable
internal fun Modifier.sung(line: LyricLine, until: Long, text: SungText, color: Color, light: () -> Float, at: () -> Float): Modifier {
    val edge = with(LocalDensity.current) { 14.dp.toPx() }
    val layout = text.layout
    val sweep = remember(line, until, layout, edge) { layout?.takeIf { it.layoutInput.text.text == line.words.joinToString("") { w -> w.text } }?.let { Sweep.of(line, until, it, edge) } }
    val halo = rememberGraphicsLayer(); val ink = Color.White
    val soft = with(LocalDensity.current) { 11.dp.toPx() }
    remember(halo, soft) { halo.renderEffect = BlurEffect(soft, soft, TileMode.Decal); soft }
    return drawWithContent { if (layout == null || sweep == null || light() <= RESTING) drawContent() else glide(layout, sweep, at(), light(), edge, halo, color, ink) }
}

private fun ContentDrawScope.glide(text: TextLayoutResult, sweep: Sweep, at: Float, light: Float, edge: Float, halo: GraphicsLayer, color: Color, ink: Color) {
    // As bright as the resting line at first, so nothing flickers when it comes forward.
    val dim = ink.copy(alpha = ((RESTING + (WAITING - RESTING) * (light - RESTING) / (1 - RESTING)) / light).coerceIn(0f, 1f))
    val piece = sweep.piece(at)
    if (piece == null) { drawText(text, dim); return }
    val x = sweep.x(piece, at); val way = if (piece.to < piece.from) -1 else 1
    val glow = sweep.glow(at)
    if (glow > 0.01f) {
        // A plain density: the one this draws with refers back to itself while recording.
        halo.record(Density(density, fontScale), layoutDirection, size.toIntSize()) {
            row(text, piece.row) {
                drawText(text, Brush.horizontalGradient(0f to color.copy(alpha = 0f), 0.75f to color, 1f to color.copy(alpha = 0f), startX = x - TAIL.toPx() * way, endX = x + edge * way))
            }
        }
        // Thin letters leave little light once they're blurred, so it's there twice.
        halo.alpha = glow; drawLayer(halo); drawLayer(halo)
    }
    for (r in 0 until text.lineCount) row(text, r) {
        when {
            r < piece.row -> drawText(text, ink)
            r > piece.row -> drawText(text, dim)
            else -> drawText(text, Brush.horizontalGradient(0f to ink, 1f to dim, startX = x - edge * way, endX = x + edge * way))
        }
    }
}
/** How far the glow trails behind the light. */
private val TAIL = 72.dp

/** Only this row. The first and the last have room for what sticks out. */
private inline fun DrawScope.row(text: TextLayoutResult, row: Int, draw: DrawScope.() -> Unit) =
    clipRect(-size.width, if (row == 0) -size.height else text.getLineTop(row), size.width * 2, if (row == text.lineCount - 1) size.height * 2 else text.getLineBottom(row)) { draw() }
