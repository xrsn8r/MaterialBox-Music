package app.materialbox.music.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import dev.chrisbanes.haze.hazeSource

/** What sheets blur: the app behind them, captured only while a sheet is open. */
@Stable
class SheetBackdrop {
    internal val haze = HazeState()
    internal var sheets by mutableIntStateOf(0)
    /** Sheets and menus are in windows of their own, so the page they belong to is behind them too. */
    internal val all = HazeInput.Sources(haze, HazeSourceSelection.All)
}

val LocalSheetBackdrop = staticCompositionLocalOf<SheetBackdrop?> { null }

/** Marks the app's content as what shows through open sheets and menus. A higher [layer] is in front of a lower one. */
@Composable
fun Modifier.sheetBackdrop(layer: Float = 0f, always: Boolean = false): Modifier {
    val backdrop = LocalSheetBackdrop.current ?: return this
    return if (always || backdrop.sheets > 0) hazeSource(backdrop.haze, layer) else this
}

/**
 * A bottom sheet of the same frosted glass as the navigation bar: only the sheet itself blurs what's
 * behind it, and the rest of the app stays sharp. It's a solid sheet before Android 16, in Battery
 * Saver, and where there is no [LocalSheetBackdrop] (the TV). List rows inside need see-through colours.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = LocalSheetBackdrop.current?.takeIf { canBlur && !LocalPowerSave.current }
    if (backdrop != null) DisposableEffect(backdrop) {
        backdrop.sheets++
        onDispose { backdrop.sheets-- }
    }
    val shape = BottomSheetDefaults.ExpandedShape
    val tint = glassTint()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        // The glass, handle and insets are drawn below, so the glass reaches every edge.
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Box {
            Box(
                Modifier.matchParentSize().taller()
                    .then(
                        if (backdrop != null) Modifier.hazeBlur(backdrop.all, HazeMaterials.regular(tint))
                        else Modifier.background(tint),
                    )
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), shape),
            )
            Column(Modifier.fillMaxWidth().windowInsetsPadding(BottomSheetDefaults.modalWindowInsets)) {
                BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
                content()
            }
        }
    }
}

/** A menu of the same glass, solid in the same places. */
@Composable
internal fun GlassMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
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

/** Runs on past the bottom edge, which opening sheets lift for a moment as they settle. */
private fun Modifier.taller() = layout { measurable, constraints ->
    val extra = 64.dp.roundToPx()
    val placeable = measurable.measure(constraints.copy(minHeight = constraints.minHeight + extra, maxHeight = constraints.maxHeight + extra))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
}
