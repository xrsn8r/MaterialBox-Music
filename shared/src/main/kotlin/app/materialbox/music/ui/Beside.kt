package app.materialbox.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp

/** The room at the start of a page for the menu that floats over it on a PC. There's none on a phone. */
internal val PaddingValues.side: Dp @Composable get() = calculateStartPadding(LocalLayoutDirection.current)

/** A page that starts next to the menu. Those with a picture or a colour of their own go on behind it instead. */
@Composable
internal fun Beside(padding: PaddingValues, content: @Composable (PaddingValues) -> Unit) = Box(Modifier.fillMaxSize().padding(start = padding.side)) {
    content(PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()))
}

/** Makes something in a page with room at its [side] reach the edge of the window. */
internal fun Modifier.behindMenu(side: Dp) = layout { measurable, constraints ->
    val more = side.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + more, maxWidth = constraints.maxWidth + more))
    layout(placeable.width - more, placeable.height) { placeable.placeRelative(-more, 0) }
}
