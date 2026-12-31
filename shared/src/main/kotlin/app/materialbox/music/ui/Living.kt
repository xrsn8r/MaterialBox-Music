package app.materialbox.music.ui

import app.materialbox.common.attempt
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Song

// What the pages with a large cover share: it fills the top and melts into a deep shade of its own colour.

/** The page behind the status bar. [clear]: nothing but the cover is behind it. */
internal data class PageBar(val page: Color, val clear: Boolean)
/** The open page tells what's behind the clock. Null when that's the app's own background. */
internal val LocalPageBar = staticCompositionLocalOf<MutableState<PageBar?>?> { null }

/** The colours a cover gives its page. Null until they're known, and for a page without a cover. */
@Composable
internal fun rememberLook(cover: String?): Look? {
    val context = coil3.compose.LocalPlatformContext.current
    val dark = LocalDarkTheme.current; val black = LocalPureBlack.current
    // Known ones are there from the first frame, so a page you've seen before doesn't change colour as it opens.
    val seed by produceState(ArtworkColors.known(cover), cover) { value = cover?.let { attempt { ArtworkColors.seed(context, it) }; ArtworkColors.known(it) } }
    val glass = LocalLiquidGlass.current; val scheme = MaterialTheme.colorScheme
    if (glass) return remember(scheme) { Look(null, scheme, Color.Black, Color.Black) }
    return remember(seed, dark, black) { seed?.let { Look.of(it.takeIf { c -> c != 0 }, dark, black) } }
}

/** Gives [content] the colours of a [look], and draws its shade behind it. */
@Composable
internal fun LookPage(look: Look?, clear: Boolean, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme; val app = base.background
    val top by animateColorAsState(look?.top ?: app, tween(600), label = "top"); val bottom by animateColorAsState(look?.bottom ?: app, tween(600), label = "bottom")
    val bar = LocalPageBar.current; val mine = PageBar(look?.top ?: app, clear)
    if (bar != null) DisposableEffect(mine) { bar.value = mine; onDispose { if (bar.value == mine) bar.value = null } }
    SchemeTheme(look?.scheme ?: base) { Box(Modifier.drawBehind { drawRect(Brush.verticalGradient(0f to top, 0.75f to bottom)) }) { content() } }
}

/** Dark (or light) enough behind the clock and where the text begins. */
@Composable
internal fun Modifier.veiled(from: Float): Modifier {
    val dark = LocalDarkTheme.current; val color = if (dark) Color.Black else Color.White
    return drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0f to color.copy(alpha = 0.42f), 0.1f to color.copy(alpha = 0.22f), 0.22f to color.copy(alpha = 0f), from - 0.2f to color.copy(alpha = 0f), from to color.copy(alpha = if (dark) 0.34f else 0.5f), 1f to color.copy(alpha = if (dark) 0.55f else 0.8f)), blendMode = BlendMode.SrcAtop)
    }
}

/** Whole down to [from], and gone at [to]. */
internal fun Modifier.melt(from: Float, to: Float) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { melted(from, to) }
private fun ContentDrawScope.melted(from: Float, to: Float) {
    drawContent()
    drawRect(Brush.verticalGradient(from to Color.Black, (from + to) / 2 to Color.Black.copy(alpha = 0.5f), to to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** Comes in from the start of a wide page. */
internal fun Modifier.meltSideways(/** Also at its end, where something stands next to it. */ both: Boolean = false) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(0.45f to Color.Black, 0.98f to Color.Transparent), blendMode = BlendMode.DstIn)
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.18f to Color.Black.copy(alpha = 0.1f), 0.4f to Color.Black.copy(alpha = 0.4f), 0.62f to Color.Black.copy(alpha = 0.8f), 0.85f to Color.Black), blendMode = BlendMode.DstIn)
    if (both) drawRect(Brush.horizontalGradient(0.72f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** The height of the buttons on these pages. */
internal val ButtonHeight = 54.dp

/** The one bright button on a page. */
@Composable
internal fun BrightButton(text: String, icon: ImageVector, modifier: Modifier = Modifier, label: String? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick, modifier.height(ButtonHeight).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier), shape = CircleShape,
        colors = ButtonDefaults.buttonColors(colors.onSurface, if (LocalDarkTheme.current) Color(0xFF111114) else Color.White), contentPadding = PaddingValues(start = 24.dp, end = 30.dp),
    ) { Icon(icon, null, Modifier.size(26.dp)); Spacer(Modifier.width(8.dp)); Text(text, style = MaterialTheme.typography.titleMedium) }
}

/** The quieter ones beside it. */
@Composable
internal fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.size(ButtonHeight).then(if (LocalLiquidGlass.current) Modifier.clearGlass() else Modifier.clip(CircleShape).background(roundFill())).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(24.dp)) }

/** Shows on a dark cover as well as on a light one. */
@Composable
internal fun roundFill(): Color = if (LocalLiquidGlass.current) Color(0xFF242427).copy(alpha = 0.82f) else if (LocalDarkTheme.current) Color(0xFF8A8A94).copy(alpha = 0.36f) else Color.White.copy(alpha = 0.7f)

/** Play and shuffle, and what else a page has. */
@Composable
internal fun PlayRow(songs: List<Song>, actions: Actions, modifier: Modifier = Modifier, more: @Composable RowScope.() -> Unit = {}) = Row(modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    BrightButton("Play", Icons.Rounded.PlayArrow, Modifier.weight(1f)) { actions.play(songs, 0, false) }
    RoundButton(Icons.Rounded.Shuffle, "Shuffle") { actions.play(songs, 0, true) }
    more()
}

/** Pills to choose one of a few things. The chosen one is bright. */
@Composable
internal fun <T> Pills(all: List<Pair<T, String>>, chosen: T, modifier: Modifier = Modifier, inset: Dp = 16.dp, onChoose: (T) -> Unit) = Row(
    modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val colors = MaterialTheme.colorScheme; val paper = if (LocalDarkTheme.current) Color(0xFF111114) else Color.White
    all.forEach { (it, label) ->
        val on = it == chosen
        val fill by animateColorAsState(if (on) colors.onSurface else roundFill(), label = "fill")
        Box(Modifier.height(40.dp).clip(CircleShape).background(fill).selectable(on, role = Role.Tab) { onChoose(it) }.padding(horizontal = 17.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) paper else colors.onSurface, maxLines = 1)
        }
    }
}
