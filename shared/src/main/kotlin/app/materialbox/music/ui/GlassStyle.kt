package app.materialbox.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

// The app's second look: pure black pages, Inter, and controls of clear glass that float above them.

/** True in the Liquid glass style. It's always dark, and its pages have no colours of their own. */
val LocalLiquidGlass = staticCompositionLocalOf { false }

/** What's playing, switched on or chosen. */
internal val GlassRed = Color(0xFFFF4B4B)
private val Grey = Color(0xFF9A9A9F)

internal val GlassColors = darkColorScheme(
    primary = GlassRed, onPrimary = Color.White, primaryContainer = Color(0xFF3A1416), onPrimaryContainer = Color(0xFFFFDAD9), inversePrimary = Color(0xFFB3262B),
    secondary = Color(0xFFD8D8DC), onSecondary = Color(0xFF1C1C1E), secondaryContainer = Color(0xFF242427), onSecondaryContainer = Color.White,
    tertiary = Color(0xFFD8D8DC), onTertiary = Color(0xFF1C1C1E), tertiaryContainer = Color(0xFF2E2E32), onTertiaryContainer = Color.White,
    background = Color.Black, onBackground = Color(0xFFF5F5F7), surface = Color.Black, onSurface = Color(0xFFF5F5F7), surfaceVariant = Color(0xFF2C2C2E), onSurfaceVariant = Grey,
    surfaceTint = Color.Transparent, inverseSurface = Color(0xFFF5F5F7), inverseOnSurface = Color.Black, error = Color(0xFFFF6961), onError = Color.Black, errorContainer = Color(0xFF4A1518), onErrorContainer = Color(0xFFFFDAD9),
    outline = Color(0xFF6E6E73), outlineVariant = Color(0xFF38383B), scrim = Color.Black,
    surfaceBright = Color(0xFF3A3A3C), surfaceDim = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Color(0xFF161618), surfaceContainerHigh = Color(0xFF1C1C1E), surfaceContainerHighest = Color(0xFF242427),
)

internal val GlassShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(10.dp), extraLarge = RoundedCornerShape(34.dp),
)

/** Light catches the edge of glass at its top, and a little at the bottom. */
private val Rim = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.30f), 0.35f to Color.White.copy(alpha = 0.09f), 0.7f to Color.White.copy(alpha = 0.07f), 1f to Color.White.copy(alpha = 0.18f))

internal fun Modifier.rim(shape: Shape = CircleShape) = border(0.8.dp, Rim, shape)

internal val PaneFill = Color(0xFF1C1C1F).copy(alpha = 0.72f)

/** Glass inside a page. It can't bend the page it's part of, so it's a dark pane with the same edge. */
internal fun Modifier.pane(shape: Shape = CircleShape, fill: Color = PaneFill) = clip(shape).background(fill).rim(shape)

/** The buttons at the top of a page. In the glass style they share one capsule. */
@Composable
internal fun HeadButtons(content: @Composable () -> Unit) {
    if (!LocalLiquidGlass.current) return content()
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.pane().padding(horizontal = 4.dp), Arrangement.spacedBy(0.dp), Alignment.CenterVertically) {
        MaterialTheme(remember(scheme) { scheme.copy(secondaryContainer = Color.Transparent, onSecondaryContainer = scheme.onSurface) }) { content() }
    }
}

/** A switch that fits the style. The row around it takes the taps, unless there's an [onChange]. */
@Composable
internal fun AppSwitch(on: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    if (!LocalLiquidGlass.current || onChange != null) return Switch(on, onChange, modifier)
    val track by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color(0xFF39393D), label = "track")
    val at by animateDpAsState(if (on) 22.dp else 2.dp, spring(0.75f, Spring.StiffnessMediumLow), label = "thumb")
    Box(modifier.size(58.dp, 30.dp).background(track, CircleShape), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(at.roundToPx(), 0) }.size(34.dp, 26.dp).background(Color.White, CircleShape))
    }
}

/** "Good evening". */
internal fun greeting(hour: Int) = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
