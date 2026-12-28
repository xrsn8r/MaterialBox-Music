package app.materialbox.music.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyHorizontalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sin

/** How far the cover reaches past the sides and the top of the page. */
private val Over = 16.dp
/** Wider than this, the page has no room for a cover as wide as itself. */
internal val FrontWidth = 600.dp
/** The height of the swipe area for each part of the page's width. */
private const val TALL = 1.065f

/**
 * Behind Home: the cover of the pick that's shown, as wide as the page, which melts into a deep shade of its own
 * colour. Everything that follows the finger or the page only draws again, and nothing moves by itself.
 */
@Composable
internal fun FrontBackdrop(front: Front, scrolled: () -> Float) {
    val dark = LocalDarkTheme.current
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind {
        val from = front.look ?: return@drawBehind
        val to = front.coming?.let { front.looks[it.id] } ?: from; val p = abs(front.offset)
        drawRect(Brush.verticalGradient(0f to lerp(from.top, to.top, p), 0.6f to lerp(from.bottom, to.bottom, p)))
    }) {
        val width = maxWidth
        Box(Modifier.fillMaxWidth().height(width + Over * 2).graphicsLayer {
            val y = scrolled()
            alpha = (1f - y / 420.dp.toPx()).coerceIn(0f, 1f)
            translationY = if (y.isFinite()) -y * 0.45f else 0f
        }) {
            front.near.forEach { pick -> key(pick.id) { PickArt(front, pick, width, dark) } }
        }
    }
}

@Composable
private fun PickArt(front: Front, pick: Pick, width: Dp, dark: Boolean) {
    val soft = rememberSoftArt(rememberPickCover(pick))
    val look = front.looks[pick.id]
    val pale = remember(soft) { soft?.let(::brightness) ?: 0f }
    val side = width + Over * 2
    fun d() = front.distance(pick.id) ?: 2f
    // Largest halfway, when both covers are on the screen.
    fun meet(d: Float) = if (abs(d) >= 1f) 0f else sin(Math.PI * abs(d)).toFloat()
    Box(Modifier.requiredSize(side).offset(y = -Over).graphicsLayer {
        val d = d()
        alpha = if (abs(d) >= 1f) 0f else 1f
        compositingStrategy = CompositingStrategy.Offscreen
        translationX = d * width.toPx() - d.sign * 95.dp.toPx() * meet(d)
    }.drawWithContent {
        drawContent()
        // Text needs something dark (or light) behind it, more so on a pale cover. Many small steps, or the bends show as lines.
        val veil = if (dark) Color.Black else look?.bottom ?: Color.White
        fun v(a: Float) = veil.copy(alpha = if (dark) a else (a + 0.12f).coerceAtMost(1f))
        drawRect(Brush.verticalGradient(0f to v(0.48f), 0.1f to v(0.38f), 0.2f to v(0.27f), 0.3f to v(0.19f), 0.4f to v(0.18f), 0.5f to v(0.26f), 0.6f to v(0.38f), 0.7f to v(0.48f), 1f to v(0.5f)), blendMode = BlendMode.SrcAtop)
        val more = if (dark) ((pale - 0.5f) / 0.45f).coerceIn(0f, 1f) * 0.85f else ((0.6f - pale) / 0.5f).coerceIn(0f, 1f) * 0.6f
        if (more > 0f) drawRect(Brush.verticalGradient(0f to veil.copy(alpha = 0.66f), 0.15f to veil.copy(alpha = 0.52f), 0.3f to veil.copy(alpha = 0.46f), 0.45f to veil.copy(alpha = 0.54f), 0.66f to veil.copy(alpha = 0.72f), 1f to veil.copy(alpha = 0.72f)), alpha = more, blendMode = BlendMode.SrcAtop)
        // The edge that meets the other cover is soft, so the two melt together.
        val d = d(); val edge = 190.dp.toPx() * meet(d)
        if (edge > 1f) drawRect(
            if (d > 0) Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, edge) else Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - edge, size.width),
            blendMode = BlendMode.DstIn,
        )
    }) {
        val slide = Modifier.graphicsLayer { translationX = -d() * 70.dp.toPx() }
        if (soft != null) Image(soft, null, Modifier.fillMaxSize().melt(0.68f, 0.95f).then(slide), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().melt(0.48f, 0.9f).then(slide)) {
            PickPicture(front, pick, side)
        }
    }
}

/** The cover itself, or a star for Liked Songs. */
@Composable
internal fun PickPicture(front: Front, pick: Pick, side: Dp) {
    val look = front.looks[pick.id]
    when {
        pick.album != null -> Cover(pick.album, Modifier.fillMaxSize(), RectangleShape)
        pick.playlist != null -> PlaylistCover(pick.playlist, Modifier.fillMaxSize(), RectangleShape)
        look != null -> Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(look.scheme.primaryContainer, look.scheme.tertiaryContainer)))) {
            Icon(Icons.Rounded.Star, null, Modifier.align(Alignment.TopCenter).padding(top = side * 0.33f).size(side * 0.26f), tint = look.scheme.onPrimaryContainer)
        }
    }
}

/** Whole down to [from], and gone at [to]. */
internal fun Modifier.melt(from: Float, to: Float) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { melted(from, to) }
private fun ContentDrawScope.melted(from: Float, to: Float) {
    drawContent()
    drawRect(Brush.verticalGradient(from to Color.Black, (from + to) / 2 to Color.Black.copy(alpha = 0.5f), to to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** How bright the brighter parts of a picture are, from 0 to 1. */
private fun brightness(art: ImageBitmap): Float {
    val map = art.toPixelMap()
    val luma = FloatArray(map.width * map.height) { i -> map[i % map.width, i / map.width].let { 0.299f * it.red + 0.587f * it.green + 0.114f * it.blue } }
    luma.sort()
    return luma[luma.size * 7 / 10]
}

/** The top of Home on a phone: swipe the cover for another pick, or tap one of the pills below it. */
@Composable
internal fun FrontPager(front: Front, actions: Actions, title: @Composable () -> Unit) {
    val container = LocalAppContainer.current; val haptics = LocalHapticFeedback.current; val spots = LocalCoverSpots.current
    var area by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val pick = front.picks.getOrNull(front.chosen) ?: return
    fun open(p: Pick) { if (p.album != null) spots.tap(area); actions.open(p) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth.toFloat()
        val drag = rememberDraggableState { front.drag(-it / width) }
        Box(
            Modifier.fillMaxWidth().height(maxWidth * TALL).draggable(drag, Orientation.Horizontal, enabled = front.picks.size > 1, onDragStopped = { speed ->
                if (front.release(-speed / width)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }).semantics {
                customActions = listOf(CustomAccessibilityAction("Next") { front.next(1); true }, CustomAccessibilityAction("Previous") { front.next(-1); true })
            }.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open ${pick.title}") { open(pick) },
        ) {
            // The part of the cover that isn't hidden, which is where an album's page grows from.
            Box(Modifier.fillMaxWidth().aspectRatio(1f).onPlaced { area = it })
            Box(Modifier.belowStatusBar()) { title() }
            listOfNotNull(front.pick, front.coming).forEach { p -> key(p.id) {
                Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 96.dp, bottom = 20.dp).graphicsLayer {
                    val d = front.distance(p.id) ?: 1f
                    alpha = (1f - 2f * abs(d)).coerceIn(0f, 1f); translationX = d * 150.dp.toPx()
                }.then(if (p.id == pick.id) Modifier else Modifier.clearAndSetSemantics {})) {
                    Text(p.title, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    p.by?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            } }
            if (pick.hasSongs) PlayPick(pick, Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 18.dp)) {
                container.songsOf(pick).takeIf { it.isNotEmpty() }?.let { actions.from(pick.id).play(it, 0, false) }
            }
        }
    }
}

internal fun Actions.open(p: Pick) = when { p.album != null -> album(p.album); p.playlist != null -> playlist(p.playlist.id); else -> liked() }

/** The one bright button on the page. It pauses while the pick is what's playing. */
@Composable
internal fun PlayPick(pick: Pick, modifier: Modifier, play: () -> Unit) {
    val container = LocalAppContainer.current
    val now by container.player.now.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val last = prefs?.recent?.firstOrNull() == pick.id
    val mine = last && remember(pick, now.songId) { now.songId != null && container.songsOf(pick).any { it.id == now.songId } }
    val playing = mine && now.wanted
    val touch = remember { MutableInteractionSource() }; val pressed by touch.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 20.dp else if (playing) 22.dp else 32.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner")
    Surface({ if (mine) container.player.toggle() else play() }, modifier.size(64.dp), shape = RoundedCornerShape(corner.coerceIn(0.dp, 32.dp)), color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, interactionSource = touch) {
        Box(contentAlignment = Alignment.Center) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "${if (playing) "Pause" else "Play"} ${pick.title}", Modifier.size(32.dp)) }
    }
}

/** The other picks in two rows, the next ones first. They glide to their new places when another one is shown. */
@Composable
internal fun FrontPills(front: Front) {
    val haptics = LocalHapticFeedback.current
    val rest = (1 until front.picks.size).map { front.picks[(front.chosen + it) % front.picks.size] }
    if (rest.isEmpty()) return
    val grid = rememberLazyStaggeredGridState()
    // It would otherwise scroll along with the pill that was first.
    LaunchedEffect(front.chosen) { grid.requestScrollToItem(0) }
    LazyHorizontalStaggeredGrid(
        StaggeredGridCells.Fixed(if (rest.size > 2) 2 else 1),
        Modifier.fillMaxWidth().height(if (rest.size > 2) 92.dp else 42.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent(); drawRect(Brush.horizontalGradient(0.88f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        },
        grid, PaddingValues(start = 16.dp, end = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalItemSpacing = 8.dp,
    ) {
        items(rest, key = { it.id }) { p ->
            val tap = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); front.go(p.id) }
            Box(Modifier.animateItem(tween(200), tween(380), tween(120))) {
                if (p.playlist != null) Pinnable(p.playlist) { hold -> Pill(p, tap, hold) } else Pill(p, tap, null)
            }
        }
    }
}

@Composable
private fun Pill(pick: Pick, onClick: () -> Unit, onHold: (() -> Unit)?) = Row(
    Modifier.height(42.dp).clip(CircleShape).background(seeThrough()).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), CircleShape)
        .combinedClickable(onClick = onClick, onClickLabel = "Show", onLongClickLabel = onHold?.let { "Pin or unpin" }, onLongClick = onHold).padding(start = 4.5.dp, end = 14.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
) {
    when {
        pick.album != null -> Cover(pick.album, Modifier.size(33.dp), CircleShape)
        pick.playlist != null -> PlaylistCover(pick.playlist, Modifier.size(33.dp), CircleShape)
        else -> LikedCover(33.dp, CircleShape)
    }
    Text(pick.title, Modifier.widthIn(max = 190.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun HistoryButton(actions: Actions) = FilledTonalIconButton(actions.history) { Icon(Icons.Rounded.History, "Listening history") }
