package app.materialbox.music.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import app.materialbox.music.data.attempt
import coil3.compose.LocalPlatformContext
import com.materialkolor.hct.Hct
import com.materialkolor.quantize.QuantizerCelebi
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** What a cover makes of its page: the [page]'s colour, and whether the cover is light at the top, below the clock. */
internal data class CoverTone(val page: Color, val lightTop: Boolean)

/** The status bar over such a page. [clear]: only the cover is behind it. */
internal data class PageBar(val page: Color, val lightTop: Boolean, val clear: Boolean) { val light get() = if (clear) lightTop else PageTone.isLight(page) }

/** The colour of a page that a cover flows into: the one most of the cover's edge has. */
internal object PageTone {
    private val known = ConcurrentHashMap<String, CoverTone>()
    private fun key(covers: List<String>) = covers.joinToString(" ")
    fun known(covers: List<String>) = known[key(covers)]

    /** Of one cover, or of the four in a collage. */
    suspend fun of(load: suspend (String, Int) -> Pixels?, covers: List<String>): CoverTone? {
        known(covers)?.let { return it }
        val parts = coroutineScope { covers.map { async { attempt { load(it, 96) }.getOrNull() } }.awaitAll() }.filterNotNull()
        if (parts.isEmpty()) return null
        return withContext(Dispatchers.Default) { collage(parts).let { p -> of(p)?.let { CoverTone(it, lightTop(p)) } } }?.also { if (parts.size == covers.size) known[key(covers)] = it }
    }

    /** Pure: four covers as they are in a playlist's picture, or else only the first one. */
    fun collage(parts: List<Pixels>): Pixels {
        if (parts.size < 4) return parts.first()
        val small = parts.map { it.scaled(QUARTER, QUARTER) }; val w = QUARTER * 2
        return Pixels(IntArray(w * w) { i -> val x = i % w; val y = i / w; small[y / QUARTER * 2 + x / QUARTER].argb[y % QUARTER * QUARTER + x % QUARTER] }, w, w)
    }

    /** Pure. */
    fun of(art: Pixels): Color? {
        val edge = ArrayList<Int>()
        for (y in 0 until art.height) for (x in 0 until art.width) {
            // The page goes on below the cover, so the lower edge counts for more.
            val low = y >= art.height * 0.84f; val side = y >= art.height * 0.4f && (x < art.width * 0.06f || x >= art.width * 0.94f)
            if (low || side) art.argb[y * art.width + x].let { if (it ushr 24 == 0xFF) edge += it }
        }
        if (edge.isEmpty()) return null
        val found = QuantizerCelebi.quantize(edge.toIntArray(), 16).entries.toList()
        fun near(a: Int, b: Int) = listOf(16, 8, 0).sumOf { s -> ((a shr s and 255) - (b shr s and 255)).let { it * it } } < NEAR * NEAR
        val group = found.map { (c, _) -> found.filter { near(it.key, c) } }.maxBy { g -> g.sumOf { it.value } }
        val all = group.sumOf { it.value }
        fun mean(shift: Int) = (group.sumOf { (it.key shr shift and 255).toLong() * it.value } / all).toInt()
        return readable(Color(mean(16), mean(8), mean(0)))
    }

    /** Pure. */
    fun lightTop(art: Pixels): Boolean {
        val top = art.argb.take(art.width * (art.height / 12).coerceAtLeast(1))
        return top.sumOf { (it shr 16 and 255) * 0.299 + (it shr 8 and 255) * 0.587 + (it and 255) * 0.114 } / top.size > 140
    }

    /** Neither black nor white text can be read well on the shades in the middle, so those move to the nearer side. */
    fun readable(c: Color): Color {
        val h = Hct.fromInt(c.toArgb())
        val tone = when {
            h.tone in DARKEST..MIDDLE -> DARKEST
            h.tone in MIDDLE..LIGHTEST -> LIGHTEST
            // A white cover is rarely quite white at its edge. As a whole page that would look grey.
            h.tone > 80 && h.chroma < 8 -> h.tone + (97 - h.tone).coerceAtLeast(0.0) * 0.7
            else -> h.tone
        }
        return Color(Hct.from(h.hue, minOf(h.chroma, CHROMA), tone).toInt())
    }

    fun isLight(page: Color) = Hct.fromInt(page.toArgb()).tone > MIDDLE

    /** For text on it. It has a hint of the page's own hue, so it isn't as hard as real black or white. */
    fun ink(page: Color): Color {
        val hue = Hct.fromInt(page.toArgb()); val light = isLight(page)
        return Color(Hct.from(hue.hue, minOf(hue.chroma, if (light) 12.0 else 6.0), if (light) 8.0 else 98.0).toInt())
    }

    /** Everything that stands on it: one ink, in a few strengths. */
    fun scheme(page: Color, seed: Int?): ColorScheme {
        val light = isLight(page)
        val ink = ink(page)
        fun on(part: Float) = lerp(page, ink, part)
        return ArtworkColors.scheme(seed ?: page.toArgb(), !light, colourless = seed == null).copy(
            primary = ink, onPrimary = page, primaryContainer = on(0.16f), onPrimaryContainer = ink,
            secondary = on(0.8f), onSecondary = page, secondaryContainer = on(0.1f), onSecondaryContainer = ink,
            background = page, onBackground = ink, surface = page, onSurface = ink, surfaceVariant = on(0.12f), onSurfaceVariant = on(0.74f),
            surfaceContainerLowest = page, surfaceContainerLow = on(0.04f), surfaceContainer = on(if (light) 0.045f else 0.07f), surfaceContainerHigh = on(0.09f), surfaceContainerHighest = on(0.13f),
            outline = on(0.5f), outlineVariant = on(0.18f),
        )
    }

    private const val NEAR = 44
    private const val QUARTER = 48
    private const val DARKEST = 35.0
    private const val MIDDLE = 57.0
    private const val LIGHTEST = 72.0
    private const val CHROMA = 56.0
}

/** The open page tells what the status bar above it has to look like. Null when it has the app's own colours. */
internal val LocalPageBar = staticCompositionLocalOf<MutableState<PageBar?>?> { null }

@Composable
internal fun rememberPageTone(covers: List<String>): CoverTone? {
    val context = LocalPlatformContext.current
    // Known ones are there from the first frame, so a page you've seen before doesn't change colour as it opens.
    val tone by produceState(PageTone.known(covers), covers) { value = PageTone.known(covers) ?: attempt { PageTone.of({ u, s -> loadPixels(context, u, s) }, covers) }.getOrNull() }
    return tone
}

/** For what floats over a page of its own colour, like the mini player. Without one ([page] is null) it's the app's own theme. */
@Composable
internal fun OverPageTheme(page: Color?, content: @Composable () -> Unit) {
    val app = MaterialTheme.colorScheme
    Toned(animateScheme(remember(page, app) { if (page == null) app else PageTone.scheme(page, null) }), if (page == null) LocalDarkTheme.current else !PageTone.isLight(page), page == null && LocalPureBlack.current, content)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Toned(scheme: ColorScheme, dark: Boolean, black: Boolean, content: @Composable () -> Unit) = MaterialExpressiveTheme(scheme, MotionScheme.expressive(), MaterialTheme.shapes, MaterialTheme.typography) {
    CompositionLocalProvider(LocalDarkTheme provides dark, LocalPureBlack provides black, LocalContentColor provides scheme.onSurface, content = content)
}

/** Gives [content] the cover's own colour as its page, in light and dark mode alike. */
@Composable
internal fun PageToneTheme(tone: CoverTone, seed: Int?, clear: Boolean, content: @Composable () -> Unit) {
    val page = tone.page
    val scheme = animateScheme(remember(page, seed) { PageTone.scheme(page, seed) })
    val bar = LocalPageBar.current; val mine = PageBar(page, tone.lightTop, clear)
    if (bar != null) DisposableEffect(mine) { bar.value = mine; onDispose { if (bar.value == mine) bar.value = null } }
    Toned(scheme, !PageTone.isLight(page), false, content)
}
