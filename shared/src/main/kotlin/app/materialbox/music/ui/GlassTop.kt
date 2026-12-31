package app.materialbox.music.ui

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.movableContentOf
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * The top of a page in the Liquid glass style. Its buttons stay there while the page slides below them, and once its
 * large title is gone, a small one takes its place on a piece of glass.
 */
@Stable
internal class GlassTop {
    var title by mutableStateOf<String?>(null)
    var back by mutableStateOf<(() -> Unit)?>(null)
    var action by mutableStateOf<(@Composable () -> Unit)?>(null)
    /** The large title has slid away. */
    var gone by mutableStateOf(false)
    /** Where the buttons start, and how wide those at the end are. */
    var start by mutableIntStateOf(0)
    var wide by mutableIntStateOf(0)
}
internal val LocalGlassTop = staticCompositionLocalOf<GlassTop?> { null }

/** Every page is in one. It only does something in the Liquid glass style. */
@Composable
internal fun GlassPage(content: @Composable () -> Unit) {
    // Changing the style moves the page, with everything that was open on it.
    val now by rememberUpdatedState(content); val page = remember { movableContentOf { now() } }
    if (!LocalLiquidGlass.current) return page()
    val top = remember { GlassTop() }
    LiquidUnder(Modifier.fillMaxSize(), { CompositionLocalProvider(LocalGlassTop provides top) { page() } }) {
        val gone by animateFloatAsState(if (top.gone) 1f else 0f, spring(0.8f, 500f), label = "gone")
        LiquidEdge { gone.coerceIn(0f, 1f) }
        Row(
            Modifier.fillMaxWidth().belowStatusBar().padding(start = 14.dp, top = 10.dp, end = 14.dp).height(48.dp).onGloballyPositioned { top.start = it.positionInRoot().y.toInt() },
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            top.back?.let { BackButton(it) }
            Box(Modifier.weight(1f)) {
                val title = top.title
                if (title != null && gone > 0.01f) Text(
                    title, Modifier.graphicsLayer { alpha = gone.coerceIn(0f, 1f); val s = 0.86f + 0.14f * gone; scaleX = s; scaleY = s }.clearGlass().padding(horizontal = 18.dp, vertical = 11.dp).clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            top.action?.let { Box(Modifier.onSizeChanged { s -> top.wide = s.width }) { HeadButtons(it) } }
        }
    }
}

/** Puts buttons at the top of the page this is on. */
@Composable
internal fun GlassTop.Holds(onBack: (() -> Unit)?, buttons: (@Composable () -> Unit)?) = SideEffect { back = onBack; action = buttons }

/** The large title. It tells the top of the page when it has slid away. */
@Composable
internal fun Modifier.largeTitle(text: String): Modifier {
    val top = LocalGlassTop.current ?: return this
    SideEffect { top.title = text }
    DisposableEffect(top) { top.gone = false; onDispose { top.gone = true } }
    return onGloballyPositioned { if (it.isAttached) top.gone = it.positionInRoot().y + it.size.height < top.start + it.size.height * 0.4f }
}

/** A page's title as it's in the list, with room beside it for the buttons that stay. */
@Composable
internal fun GlassTitle(top: GlassTop, text: String, modifier: Modifier, onBack: (() -> Unit)?, action: (@Composable () -> Unit)?) {
    top.Holds(onBack, action)
    val wide = with(LocalDensity.current) { top.wide.toDp() }
    Row(modifier.fillMaxWidth().heightIn(min = 72.dp).padding(top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) Spacer(Modifier.width(58.dp))
        Text(text, Modifier.weight(1f).largeTitle(text), style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) Spacer(Modifier.width(wide + 8.dp))
    }
}
