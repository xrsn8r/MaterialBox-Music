package app.materialbox.music.ui

import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import app.materialbox.common.GlassSheetFrame
import app.materialbox.common.LocalPowerSave
import app.materialbox.common.LocalSheetBackdrop
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials

/**
 * A bottom sheet of the same frosted glass as the navigation bar. Solid before Android 16 and
 * in Battery Saver.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalLiquidGlass.current) return GlassSheetFrame(onDismissRequest, modifier, sheetState, Color.Transparent, blurs = false, Modifier.windowGlass(BottomSheetDefaults.ExpandedShape, inside = true), content)
    GlassSheetFrame(onDismissRequest, modifier, sheetState, glassTint(), canBlur && !LocalPowerSave.current, content = content)
}

/** A menu of the same glass, solid in the same places. */
@Composable
internal fun GlassMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (LocalLiquidGlass.current) {
        val shape = RoundedCornerShape(26.dp)
        return DropdownMenu(open, onDismiss, if (open) Modifier.windowGlass(shape, inside = true) else Modifier, shape = shape, containerColor = Color.Transparent, tonalElevation = 0.dp, shadowElevation = 0.dp, content = content)
    }
    val backdrop = LocalSheetBackdrop.current?.takeIf { canBlur && !LocalPowerSave.current }
    if (backdrop != null && open) DisposableEffect(backdrop) {
        backdrop.sheets++
        onDispose { backdrop.sheets-- }
    }
    val tint = glassTint(); val shape = MaterialTheme.shapes.large
    DropdownMenu(
        open, onDismiss,
        if (backdrop != null) Modifier.hazeBlur(backdrop.all, HazeMaterials.thin(tint)) else Modifier,
        shape = shape, containerColor = if (backdrop != null) Color.Transparent else tint,
        // A shadow would show through the glass.
        tonalElevation = 0.dp, shadowElevation = if (backdrop != null) 0.dp else 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)), content = content,
    )
}
