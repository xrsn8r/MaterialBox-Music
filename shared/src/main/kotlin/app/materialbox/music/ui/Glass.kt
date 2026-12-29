package app.materialbox.music.ui

import app.materialbox.common.LocalPowerSave
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials

/** The one tint for glass, so everything that floats matches. */
@Composable
internal fun glassTint(): Color = with(MaterialTheme.colorScheme) { if (LocalPureBlack.current) surfaceContainerHighest else surfaceContainerHigh }

/** For cards and tiles on a coloured page: the colours come through. */
@Composable
internal fun seeThrough(): Color = with(MaterialTheme.colorScheme) { if (LocalDarkTheme.current) onSurface.copy(alpha = 0.09f) else surfaceContainerLowest.copy(alpha = 0.62f) }

/** Frosted glass over the app: Haze blur on Android 16+ (API 36), a translucent surface elsewhere and in Battery Saver. */
@Composable
internal fun Modifier.frosted(hazeState: HazeState, shape: Shape = CircleShape, tint: Color = glassTint(), /** For glass with text on it, over pages full of text. */ thick: Boolean = false): Modifier {
    val base = clip(shape)
    val filled = if (canBlur && !LocalPowerSave.current) base.hazeBlur(HazeInput.Sources(hazeState), if (thick) HazeMaterials.thick(tint) else HazeMaterials.thin(tint))
    else base.background(tint.copy(alpha = if (thick) 0.97f else 0.94f))
    // A thin light edge, so it stands out from what's behind it.
    return filled.border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f), shape)
}
