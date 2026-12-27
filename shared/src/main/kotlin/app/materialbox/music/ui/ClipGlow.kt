package app.materialbox.music.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A moving cover carries on behind the controls: its reflection, which gets softer further down and moves along with it.
 * That takes a tiny picture of the clip a few times a second. A live blur of the whole page would cost far more.
 */
internal class ClipGlow {
    private var wanted: File? = null
    private var from by mutableStateOf<File?>(null)
    private var picture by mutableStateOf<ImageBitmap?>(null)
    private var before: IntArray? = null
    private var dark = 0f

    /** Whose pictures count now. Null when nothing moves. */
    fun follow(clip: File?) { if (clip != wanted) { wanted = clip; from = null; before = null } }

    /** [reach]: how far down the page the clip goes, from 0 to 1. [height]: the page's height for a width of 1. */
    suspend fun take(clip: File, frame: Pixels, reach: Float, height: Float) {
        if (clip != wanted) return
        val rows = (WIDTH * height).toInt().coerceIn(8, WIDTH * 4); val last = before?.takeIf { it.size == rows * WIDTH }
        val (now, shade) = withContext(Dispatchers.Default) {
            val soft = spread(frame, (rows * reach).toInt(), rows)
            // Eases from one picture to the next, so the light flows.
            if (last != null) for (i in soft.indices) soft[i] = between(last[i], soft[i], 0.45f)
            soft to shadeFor(bright(soft))
        }
        // Bright moments are darkened at once, and the way back is slow, so it doesn't pulse.
        dark = if (last == null) shade else maxOf(shade, dark - 0.01f)
        val image = withContext(Dispatchers.Default) { val night = Night.toArgb(); Pixels(IntArray(now.size) { between(now[it], night, dark) }, WIDTH, rows).toImage() }
        if (clip != wanted) return
        before = now; picture = image; from = clip
    }

    @Composable
    fun amount(): State<Float> = animateFloatAsState(if (from != null) 1f else 0f, tween(600), label = "glow")

    @Composable
    fun Light(amount: State<Float>) = Spacer(Modifier.fillMaxSize().drawBehind {
        val image = picture ?: return@drawBehind
        if (amount.value > 0f) drawImage(image, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), alpha = amount.value, colorFilter = Vivid, filterQuality = FilterQuality.Medium)
    })

    companion object {
        const val WIDTH = 48
        /** How long to wait between two pictures. */
        const val PAUSE_MS = 60L

        /** Pure: [frame] in the first [seam] of the [rows], mirrored below that, and softer the further down. */
        fun spread(frame: Pixels, seam: Int, rows: Int): IntArray {
            val edge = seam.coerceIn(1, rows); val small = frame.scaled(WIDTH, edge)
            val all = IntArray(WIDTH * rows) { i -> val y = i / WIDTH; small.argb[(if (y < edge) y else (2 * edge - 1 - y).coerceAtLeast(0)) * WIDTH + i % WIDTH] }
            val near = SoftArt.blur(all, WIDTH, rows, 1); val far = SoftArt.blur(all, WIDTH, rows, 5)
            return IntArray(all.size) { i -> between(near[i], far[i], ((i / WIDTH - edge * 0.75f) / (rows - edge * 0.75f)).coerceIn(0f, 1f)) }
        }

        private fun bright(argb: IntArray) = FloatArray(argb.size) { i -> argb[i].let { 0.299f * (it shr 16 and 0xFF) + 0.587f * (it shr 8 and 0xFF) + 0.114f * (it and 0xFF) } / 255f }.also { it.sort() }.let { it[it.size * 9 / 10] }

        internal fun between(a: Int, b: Int, t: Float): Int {
            fun one(shift: Int) = ((a shr shift and 0xFF) + ((b shr shift and 0xFF) - (a shr shift and 0xFF)) * t + 0.5f).toInt() shl shift
            return (0xFF shl 24) or one(16) or one(8) or one(0)
        }
    }
}
