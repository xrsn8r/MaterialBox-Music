package app.materialbox.music.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.kyant.backdrop.Backdrop

private val Bar = 62.dp
private val PlayerRow = 58.dp
private val Gap = 10.dp

/** How much of the page it covers when nothing is folded, without the system's own bar. */
internal fun liquidDockHeight(playing: Boolean) = Bar + DockMargin + if (playing) PlayerRow + Gap else 0.dp

/**
 * The bottom of the app in the Liquid glass style: what's playing, the tabs and a round search button, each its own
 * piece of glass. [folded] brings them together in one row, and on Search the button grows into the [field].
 */
@Composable
internal fun LiquidDock(
    items: List<DockItem>, selected: Int, onSelect: (Int) -> Unit, source: Backdrop, folded: Boolean, searching: Boolean, onUnfold: () -> Unit, onSearch: () -> Unit,
    modifier: Modifier = Modifier, field: @Composable () -> Unit, player: (@Composable (small: Boolean) -> Unit)?,
) = CompositionLocalProvider(LocalContentColor provides Color.White) {
    val move = spring<Float>(0.82f, 420f)
    val f by animateFloatAsState(if (folded && player != null && !searching) 1f else 0f, move, label = "folded")
    val g by animateFloatAsState(if (searching) 1f else 0f, move, label = "searching")
    val p by animateFloatAsState(if (player != null) 1f else 0f, move, label = "player")
    BoxWithConstraints(modifier.widthIn(max = 520.dp).fillMaxWidth().height(lerp(Bar + (PlayerRow + Gap) * p, Bar, f))) {
        val all = maxWidth; val small = maxOf(f, g).coerceIn(0f, 1f)
        val open = all - Bar - Gap
        val row = lerp((PlayerRow + Gap) * p, 0.dp, f)
        if (player != null) Box(
            Modifier.offset(x = lerp(0.dp, Bar + Gap, f)).size(lerp(all, all - (Bar + Gap) * 2, f), lerp(PlayerRow, Bar, f)).graphicsLayer { alpha = p.coerceIn(0f, 1f) }.liquid(source, touch = rememberTouch()),
        ) { player(f > 0.5f) }
        val touch = rememberTouch()
        // The glass and what's on it are apart, so the drop can rise out of the bar.
        Box(Modifier.offset(y = row).size(lerp(open, Bar, small), Bar).zIndex(1f).then(touch.feel)) {
            Box(Modifier.fillMaxSize().liquid(source, touch = touch, feels = false))
            // While it folds, the open tab moves to the middle of what's left of the bar, and nothing sticks out of that.
            if (small < 0.6f) Box(Modifier.fillMaxSize().graphicsLayer { clip = small > 0f; shape = Capsule; alpha = (1f - small * 2f).coerceIn(0f, 1f) }) {
                Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset(x = (Bar / 2 - tabMiddle(selected.coerceAtLeast(0), items.size, open)) * small).size(open, Bar)) {
                    LiquidTabs(items, selected.coerceAtLeast(0), onSelect, source, Modifier.fillMaxSize())
                }
            }
            if (small > 0.4f) {
                // On Search it leads back. Elsewhere it's the tab you're in, and opens the others.
                val item = items[if (searching) 0 else selected.coerceAtLeast(0)]
                val label = if (searching) item.label else "Show tabs"
                Box(Modifier.fillMaxSize().clip(Capsule).clickable(role = Role.Button) { if (searching) onSelect(0) else onUnfold() }.graphicsLayer { alpha = ((small - 0.5f) * 2f).coerceIn(0f, 1f) }.semantics { contentDescription = label }, Alignment.Center) {
                    Icon(item.selectedIcon, null, Modifier.size(26.dp))
                }
            }
        }
        val wide = lerp(Bar, open, g.coerceIn(0f, 1f))
        Box(Modifier.offset(x = all - wide, y = row).width(wide).height(Bar).liquid(source, touch = rememberTouch())) {
            if (searching && g > 0.5f) Box(Modifier.requiredWidth(open).height(Bar).graphicsLayer { alpha = ((g - 0.5f) * 2f).coerceIn(0f, 1f) }) { field() }
            else if (!searching) Box(Modifier.fillMaxSize().clip(CircleShape).clickable(role = Role.Button, onClick = onSearch).semantics { contentDescription = "Search" }, Alignment.Center) {
                Icon(Icons.Rounded.Search, null, Modifier.size(28.dp))
            }
        }
    }
}
