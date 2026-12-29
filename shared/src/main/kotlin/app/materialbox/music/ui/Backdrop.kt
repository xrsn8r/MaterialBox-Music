package app.materialbox.music.ui

import app.materialbox.common.mix
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.MusicParser
import app.materialbox.common.attempt
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.delay

private const val FADE_MS = 1_400
private const val MIXED = 3
private val Travel = 72.dp

/** The covers the background takes its colours from: what's playing, then what was played or added last. */
@Composable
private fun rememberBackdropCovers(): List<String> {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val now by container.player.now.collectAsStateWithLifecycle()
    val found by container.discovery.found.collectAsStateWithLifecycle()
    val song = now.songId?.let(rememberSongs())
    val albums = remember(state.albums, prefs?.recent) { (prefs?.recent.orEmpty().mapNotNull(state::album) + state.albums.filter { it.id != MusicParser.LOOSE }).distinctBy { it.id }.take(MIXED) }
    val playing = song?.let { rememberCover(state.album(it.albumId), it) }
    return (listOf(playing) + albums.map { rememberCover(it) } + found.rows.flatMap { it.albums }.take(MIXED).map { it.coverUrl }).filterNotNull().distinct().take(MIXED)
}

/** Several covers, blurred into one soft picture. Without any it's made of the theme's own colours. */
@Composable
internal fun rememberMix(covers: List<String>, columns: Int, rows: Int, /** Room between them, in the colour of the page. */ apart: Boolean = false): ImageBitmap {
    val context = LocalPlatformContext.current
    val colors = MaterialTheme.colorScheme
    val gap = if (apart) colors.background.toArgb() else null
    val own = remember(colors, columns, rows, gap) { SoftArt.mix(colors.fields(), columns, rows, gap).toImage() }
    val mix by produceState(SoftArt.cached(SoftArt.mixKey(covers, columns, rows, gap)), covers, columns, rows, gap) {
        if (covers.isEmpty()) { value = null; return@produceState }
        // Covers arrive one after the other when the app was just opened.
        if (value != null) delay(400)
        attempt { SoftArt.mix(context, covers, columns, rows, gap) }.getOrNull()?.let { value = it }
    }
    return mix ?: own
}

private fun ColorScheme.fields() = listOf(primaryContainer, tertiaryContainer, secondaryContainer).map { Pixels(intArrayOf(it.toArgb()), 1, 1) }

/** A [picture] from [rememberMix], as dark (or light) as text on it needs, and fading in when it changes. */
@Composable
internal fun Haze(picture: ImageBitmap, modifier: Modifier = Modifier, strength: Float = 1f, millis: Int = FADE_MS) {
    val page = MaterialTheme.colorScheme.background; val dark = LocalDarkTheme.current
    Dissolve(picture, millis, modifier) { art, alpha ->
        val shown = remember(art, dark) { if (dark) 1f - shade(art) else 0.42f }
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }.background(page)) {
            Image(art, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = (shown * strength).coerceAtMost(1f) }, contentScale = ContentScale.FillBounds, colorFilter = Vivid)
        }
    }
}

/** The app's main pages, and how strongly their background glows. */
internal enum class Tab(val glow: Float) { HOME(1f), SEARCH(0.7f), LIBRARY(0.7f), SETTINGS(0.55f) }

/**
 * The background of the main pages: the colours of your music over the whole page, strongest at the top. It's only
 * drawn again when the page is scrolled, which moves it a little, so it costs no battery.
 */
@Composable
internal fun Backdrop(tab: Tab, /** How far the page is scrolled, in pixels. */ scrolled: () -> Float, modifier: Modifier = Modifier, /** The only cover to use, instead of the last ones. */ only: String? = null) = BoxWithConstraints(modifier.fillMaxSize(), Alignment.TopCenter) {
    val wide = maxWidth > maxHeight
    val covers = only?.let { listOf(it) } ?: rememberBackdropCovers()
    val picture = rememberMix(covers, if (wide) 3 else 2, if (wide) 2 else 3, apart = true)
    val page = MaterialTheme.colorScheme.background; val black = LocalPureBlack.current
    // Taller than the page by as much as it moves.
    Haze(picture, Modifier.fillMaxWidth().requiredHeight(maxHeight + Travel).align(Alignment.TopCenter).graphicsLayer {
        val gone = (scrolled() / size.height).coerceIn(0f, 1f)
        translationY = -gone * Travel.toPx(); alpha = (1f - gone * 0.4f) * tab.glow
    }.drawWithContent {
        drawContent()
        // Pure black stays black further down, where most of the page is.
        drawRect(Brush.verticalGradient(
            *if (black) arrayOf(0f to page.copy(alpha = 0.15f), 0.35f to page.copy(alpha = 0.6f), 0.7f to page, 1f to page) else arrayOf(0f to page.copy(alpha = 0f), 0.4f to page.copy(alpha = 0.35f), 1f to page.copy(alpha = 0.72f)),
        ))
    })
}
