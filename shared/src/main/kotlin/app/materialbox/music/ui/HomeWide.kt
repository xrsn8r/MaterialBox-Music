package app.materialbox.music.ui

import app.materialbox.music.data.Listening
import app.materialbox.music.data.Song
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** How far a picture reaches behind the panel next to it, so its end is never seen. */
internal val Under = 120.dp

/** The width a page has in this window. */
@Composable
internal fun pageWidth(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } - LocalTaken.current
/** How much larger things are in a large window. A phone has its own sizes. */
@Composable
internal fun roomFactor(): Float = if (isPhone) 1f else (pageWidth() / 1400.dp).coerceIn(1f, 1.5f)
/** The side of the covers on Home. */
@Composable
internal fun cardSide(): Dp = 152.dp * roomFactor()

/** How tall the pick is at the top of a wide Home. */
@Composable private fun tall(): Dp = 430.dp * ((roomFactor() - 1f) / 2 + 1f)
/** How large its cover is behind that. */
@Composable private fun art(): Dp = 560.dp * roomFactor()
/** From this width there's room for some of its songs next to the name. */
private val SongsFrom = 1300.dp
private const val SONGS = 5

/**
 * Behind Home in a wide window: a deep shade of the pick's colour, with its cover melting into it on the right.
 * Nothing moves by itself, and changing the pick only fades one into the other.
 */
@Composable
internal fun WideFrontBackdrop(front: Front, far: Dp = 0.dp, scrolled: () -> Float) { val art = art(); val tall = tall(); Box(Modifier.fillMaxSize().drawBehind {
    val from = front.look ?: return@drawBehind
    val to = front.coming?.let { front.looks[it.id] } ?: from; val p = abs(front.offset)
    drawRect(Brush.verticalGradient(0f to lerp(from.top, to.top, p), 0.7f to lerp(from.bottom, to.bottom, p)))
}) {
    Box(Modifier.fillMaxWidth().height(art).graphicsLayer {
        val y = scrolled()
        alpha = (1f - y / tall.toPx()).coerceIn(0f, 1f)
        translationY = if (y.isFinite()) -y * 0.45f else 0f
    }) {
        listOfNotNull(front.pick, front.coming).forEach { pick -> key(pick.id) { WideArt(front, pick, art, far) } }
    }
} }

@Composable
private fun WideArt(front: Front, pick: Pick, side: Dp, far: Dp) = Box(Modifier.fillMaxSize().graphicsLayer {
    alpha = 1f - abs(front.distance(pick.id) ?: 1f); compositingStrategy = CompositingStrategy.Offscreen
}) {
    val soft = rememberSoftArt(rememberPickCover(pick))
    if (soft != null) Image(soft, null, Modifier.fillMaxSize().melt(0.3f, 1f), contentScale = ContentScale.Crop, alpha = if (LocalDarkTheme.current) 0.4f else 0.5f)
    Box(Modifier.align(Alignment.TopEnd).padding(end = (far - Under).coerceAtLeast(0.dp)).size(side).meltSideways(both = far > 0.dp)) { PickPicture(front, pick, side) }
}

/** The top of Home in a wide window. */
@Composable
internal fun WideFront(front: Front, actions: Actions, title: @Composable () -> Unit) {
    val pick = front.picks.getOrNull(front.chosen) ?: return
    Box(Modifier.fillMaxWidth().height(tall()).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open ${pick.title}") { actions.open(pick) }) {
        Box(Modifier.belowStatusBar()) { title() }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(if (pageWidth() >= SongsFrom) 0.42f else 0.72f).padding(start = 20.dp, bottom = 24.dp)) {
            Box {
                listOfNotNull(front.pick, front.coming).forEach { p -> key(p.id) {
                    Column(Modifier.align(Alignment.BottomStart).graphicsLayer { alpha = (1f - 2f * abs(front.distance(p.id) ?: 1f)).coerceIn(0f, 1f) }.then(if (p.id == pick.id) Modifier else Modifier.clearAndSetSemantics {})) { PickText(p, wide = true) }
                } }
            }
            PickButtons(pick, actions, Modifier.padding(top = 20.dp))
        }
        if (pageWidth() >= SongsFrom) PickSongs(front, actions, Modifier.align(Alignment.BottomStart).padding(start = pageWidth() * 0.43f, bottom = 18.dp).width((pageWidth() * 0.24f).coerceIn(300.dp, 460.dp)))
    }
}

/** A few songs of the pick to begin with: the ones you play most, or else the first. */
@Composable
private fun PickSongs(front: Front, actions: Actions, modifier: Modifier) {
    val container = LocalAppContainer.current; val pick = front.pick ?: return
    val library by container.library.state.collectAsStateWithLifecycle(); val pages by container.history.pages.collectAsStateWithLifecycle()
    val now by container.player.now.collectAsStateWithLifecycle()
    val some by produceState<Triple<String, List<Song>, Boolean>?>(null, pick, library.songs, pages) {
        value = withContext(Dispatchers.Default) {
            val all = container.songsOf(pick)
            val played = Listening.since(0, pages, library).songs.map { it.what.id }.withIndex().associate { it.value to it.index }
            val best = all.filter { it.id in played }.distinctBy { it.id }.sortedBy { played[it.id] }
            // One or two played songs say little about what you like most.
            val known = all.size > SONGS && best.size >= SONGS
            Triple(pick.id, (if (known) best else all).take(SONGS), known)
        }
    }
    val (_, songs, known) = some?.takeIf { it.first == pick.id && it.second.size > 1 } ?: return
    Column(modifier.graphicsLayer { alpha = (1f - 2f * abs(front.distance(pick.id) ?: 1f)).coerceIn(0f, 1f) }) {
        Text(if (known) "You play these most" else "Songs", Modifier.padding(start = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        songs.forEach { s ->
            val here = now.songId == s.id
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "Play") {
                val all = container.songsOf(pick); actions.from(pick.id).play(all, all.indexOfFirst { it.id == s.id }.coerceAtLeast(0), false)
            }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(s.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pick.album == null) s.artist?.let { Text(it, Modifier.widthIn(max = 150.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}
