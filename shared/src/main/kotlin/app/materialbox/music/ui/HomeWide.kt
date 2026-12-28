package app.materialbox.music.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** How tall the pick is at the top of a wide Home. */
private val Tall = 340.dp
/** How large its cover is behind that. */
private val Art = 460.dp

/**
 * Behind Home in a wide window: a deep shade of the pick's colour, with its cover melting into it on the right.
 * Nothing moves by itself, and changing the pick only fades one into the other.
 */
@Composable
internal fun WideFrontBackdrop(front: Front, scrolled: () -> Float) = Box(Modifier.fillMaxSize().drawBehind {
    val from = front.look ?: return@drawBehind
    val to = front.coming?.let { front.looks[it.id] } ?: from; val p = abs(front.offset)
    drawRect(Brush.verticalGradient(0f to lerp(from.top, to.top, p), 0.7f to lerp(from.bottom, to.bottom, p)))
}) {
    Box(Modifier.fillMaxWidth().height(Art).graphicsLayer {
        val y = scrolled()
        alpha = (1f - y / Tall.toPx()).coerceIn(0f, 1f)
        translationY = if (y.isFinite()) -y * 0.45f else 0f
    }) {
        listOfNotNull(front.pick, front.coming).forEach { pick -> key(pick.id) { WideArt(front, pick) } }
    }
}

@Composable
private fun WideArt(front: Front, pick: Pick) = Box(Modifier.fillMaxSize().graphicsLayer {
    alpha = 1f - abs(front.distance(pick.id) ?: 1f); compositingStrategy = CompositingStrategy.Offscreen
}) {
    val soft = rememberSoftArt(rememberPickCover(pick))
    if (soft != null) Image(soft, null, Modifier.fillMaxSize().melt(0.3f, 1f), contentScale = ContentScale.Crop, alpha = if (LocalDarkTheme.current) 0.4f else 0.5f)
    Box(Modifier.align(Alignment.TopEnd).size(Art).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0.45f to Color.Black, 0.98f to Color.Transparent), blendMode = BlendMode.DstIn)
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.2f to Color.Black.copy(alpha = 0.25f), 0.55f to Color.Black), blendMode = BlendMode.DstIn)
    }) { PickPicture(front, pick, Art) }
}

/** The top of Home in a wide window: the pick, and pills for the others below it. */
@Composable
internal fun WideFront(front: Front, actions: Actions, title: @Composable () -> Unit) {
    val container = LocalAppContainer.current
    val pick = front.picks.getOrNull(front.chosen) ?: return
    Box(Modifier.fillMaxWidth().height(Tall).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open ${pick.title}") { actions.open(pick) }) {
        Box(Modifier.belowStatusBar()) { title() }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.72f).padding(start = 16.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if (pick.hasSongs) PlayPick(pick, Modifier) { container.songsOf(pick).takeIf { it.isNotEmpty() }?.let { actions.from(pick.id).play(it, 0, false) } }
            Box {
                listOfNotNull(front.pick, front.coming).forEach { p -> key(p.id) {
                    Column(Modifier.graphicsLayer { alpha = (1f - 2f * abs(front.distance(p.id) ?: 1f)).coerceIn(0f, 1f) }.then(if (p.id == pick.id) Modifier else Modifier.clearAndSetSemantics {})) {
                        Text(p.title, style = MaterialTheme.typography.displayMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        p.by?.let { Text(it, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                } }
            }
        }
    }
}
