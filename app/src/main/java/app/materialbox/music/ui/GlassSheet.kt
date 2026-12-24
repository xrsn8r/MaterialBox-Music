package app.materialbox.music.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import dev.chrisbanes.haze.hazeSource

/** What sheets blur: the app behind them, captured only while a sheet is open. */
@Stable
class SheetBackdrop {
    internal val haze = HazeState()
    internal var sheets by mutableIntStateOf(0)
}

val LocalSheetBackdrop = staticCompositionLocalOf<SheetBackdrop?> { null }

/** Marks the app's content as what shows through open sheets. */
@Composable
fun Modifier.sheetBackdrop(): Modifier {
    val backdrop = LocalSheetBackdrop.current ?: return this
    return if (backdrop.sheets > 0) hazeSource(backdrop.haze) else this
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
    val backdrop = LocalSheetBackdrop.current?.takeIf { Build.VERSION.SDK_INT >= 36 && !LocalPowerSave.current }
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
                        if (backdrop != null) Modifier.hazeBlur(HazeInput.Sources(backdrop.haze), HazeMaterials.regular(tint))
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

/** Runs on past the bottom edge, which opening sheets lift for a moment as they settle. */
private fun Modifier.taller() = layout { measurable, constraints ->
    val extra = 64.dp.roundToPx()
    val placeable = measurable.measure(constraints.copy(minHeight = constraints.minHeight + extra, maxHeight = constraints.maxHeight + extra))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
}
