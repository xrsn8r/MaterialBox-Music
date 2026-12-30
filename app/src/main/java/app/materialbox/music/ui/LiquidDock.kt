package app.materialbox.music.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.materialbox.common.LocalPowerSave
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass

private val Bar = 62.dp
private val PlayerRow = 58.dp
private val Gap = 10.dp

/** How much of the page it covers when nothing is folded, without the system's own bar. */
internal fun liquidDockHeight(playing: Boolean) = Bar + DockMargin + if (playing) PlayerRow + Gap else 0.dp

private val Capsule = RoundedCornerShape(percent = 50)

/** Dark, whatever the phone itself looks like. What's behind it bends at the edge, and it swells under a finger. */
private val Liquid = GlassStyle.regular.then(GlassStyle {
    shape(Capsule)
    optics(GlassOptics.regular.copy(blurRadius = OpticalSizeValue.Fixed(16.dp), refractionDisplacement = 40.dp, refractionProfile = RefractionProfile.Edge(18.dp)))
    backgroundColor(Color.Black)
    tint(Color(0xFF0E0E10).copy(alpha = 0.7f))
    specularIntensity(0.4f)
    edgeShadow(Color.Black.copy(alpha = 0.32f))
    ambientResponse(0.08f); contrast(-0.2f); whitePoint(-0.2f); chromaMultiplier(1.25f)
    edgeOutline(Color.Black.copy(alpha = 0.6f), 0.7.dp, topAndBottomStrength = 0.1f)
    rimHighlight(0.3f, 1.dp, 0.1f)
    pressed { scale(1.03f); lightingIntensity(0.7f) }
})

/** Clear glass over the page. Before Android 16 and in Battery Saver it's a dark pane with the same edge. */
@Composable
internal fun Modifier.liquid(haze: HazeState): Modifier =
    if (canBlur && !LocalPowerSave.current) hazeGlass(HazeInput.Sources(haze), Liquid).rim(Capsule).clip(Capsule)
    else pane(Capsule, Color(0xFF161618).copy(alpha = 0.95f))

/**
 * The bottom of the app in the Liquid glass style: what's playing, the tabs and a round search button, each its own
 * piece of glass. [folded] brings them together in one row, and on Search the button grows into the [field].
 */
@Composable
internal fun LiquidDock(
    items: List<DockItem>, selected: Int, onSelect: (Int) -> Unit, haze: HazeState, folded: Boolean, searching: Boolean, onUnfold: () -> Unit, onSearch: () -> Unit,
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
            Modifier.offset(x = lerp(0.dp, Bar + Gap, f)).size(lerp(all, all - (Bar + Gap) * 2, f), lerp(PlayerRow, Bar, f)).graphicsLayer { alpha = p.coerceIn(0f, 1f) }.liquid(haze),
        ) { player(f > 0.5f) }
        Box(Modifier.offset(y = row).size(lerp(open, Bar, small), Bar).liquid(haze)) {
            if (small < 0.6f) Box(Modifier.requiredWidth(open).height(Bar).graphicsLayer { alpha = (1f - small * 2f).coerceIn(0f, 1f) }) {
                DockTabs(items, selected, onSelect, Modifier.fillMaxSize().padding(4.dp), liquid = true)
            }
            if (small > 0.4f) {
                // On Search it leads back. Elsewhere it's the tab you're in, and opens the others.
                val item = items[if (searching) 0 else selected.coerceAtLeast(0)]
                val label = if (searching) item.label else "Show tabs"
                Box(Modifier.fillMaxSize().clickable(role = Role.Button) { if (searching) onSelect(0) else onUnfold() }.graphicsLayer { alpha = ((small - 0.5f) * 2f).coerceIn(0f, 1f) }.semantics { contentDescription = label }, Alignment.Center) {
                    Icon(item.selectedIcon, null, Modifier.size(26.dp))
                }
            }
        }
        val wide = lerp(Bar, open, g.coerceIn(0f, 1f))
        Box(Modifier.offset(x = all - wide, y = row).width(wide).height(Bar).liquid(haze)) {
            if (searching && g > 0.5f) Box(Modifier.requiredWidth(open).height(Bar).graphicsLayer { alpha = ((g - 0.5f) * 2f).coerceIn(0f, 1f) }) { field() }
            else if (!searching) Box(Modifier.fillMaxSize().clip(CircleShape).clickable(role = Role.Button, onClick = onSearch).semantics { contentDescription = "Search" }, Alignment.Center) {
                Icon(Icons.Rounded.Search, null, Modifier.size(28.dp))
            }
        }
    }
}
