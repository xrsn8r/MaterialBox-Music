package app.materialbox.music.ui

import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/** True while the device saves power: blur, the ambient glow and idle animations stop. */
val LocalPowerSave = staticCompositionLocalOf { false }

/** Shows the system's own passkey prompt: takes the server's options and returns the answer, both as WebAuthn's JSON. */
internal typealias AskPasskey = suspend (String) -> String

/** Stands in for the system's prompt in tests. */
internal val LocalAskPasskey = staticCompositionLocalOf<AskPasskey?> { null }

/** Cards side by side, running off the edge. */
@Composable
internal fun SideRow(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    // A list keeps what it shows in view when more comes before it. At its start it should show that instead.
    // Only for new content, since asking lays the row out again.
    val last = remember { arrayOfNulls<Any>(1) }
    SideEffect { if (last[0] !== content) { if (last[0] != null && !state.canScrollBackward) state.requestScrollToItem(0); last[0] = content } }
    Sideways(state, modifier) { LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

/** A picture as plain ARGB numbers, for working with its colours. */
class Pixels(val argb: IntArray, val width: Int, val height: Int) {
    /** Every new pixel is the average of the ones it covers. */
    fun scaled(w: Int, h: Int): Pixels {
        if (w == width && h == height) return this
        return Pixels(IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val left = x * width / w; val right = ((x + 1) * width / w).coerceAtLeast(left + 1).coerceAtMost(width)
            val top = y * height / h; val bottom = ((y + 1) * height / h).coerceAtLeast(top + 1).coerceAtMost(height)
            var a = 0; var r = 0; var g = 0; var b = 0
            for (sy in top until bottom) for (sx in left until right) { val p = argb[sy * width + sx]; a += p ushr 24; r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF }
            val n = (bottom - top) * (right - left)
            (a / n shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
        }, w, h)
    }
}

fun fileSize(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} kB"
    bytes < 1_000_000_000 -> "${bytes / 1_000_000} MB"
    else -> "%.1f GB".format(bytes / 1e9)
}

/** "5 minutes ago". */
fun ago(ms: Long): String {
    fun of(n: Long, what: String) = if (n == 1L) "1 $what ago" else "$n ${what}s ago"
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> of(minutes, "minute")
        minutes < 24 * 60 -> of(minutes / 60, "hour")
        else -> of(minutes / (24 * 60), "day")
    }
}
