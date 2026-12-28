package app.materialbox.music.ui

import androidx.compose.ui.unit.min
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
/** The height of the cover on Home for each part of the page's width, and of the screen's height at most. */
private const val TALL = 1.4f
private const val TALL_MOST = 0.64f

/** The side of the cover on Home. What's cut off is at its sides. */
@Composable
private fun frontSide(width: Dp): Dp = min(width * TALL, with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * TALL_MOST).coerceAtLeast(width)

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
        val side = frontSide(maxWidth) + Over * 2
        Box(Modifier.fillMaxWidth().height(side).graphicsLayer {
            val y = scrolled()
            alpha = (1f - y / 560.dp.toPx()).coerceIn(0f, 1f)
            translationY = if (y.isFinite()) -y * 0.45f else 0f
        }) {
            front.near.forEach { pick -> key(pick.id) { PickArt(front, pick, side, dark) } }
        }
    }
}

@Composable
private fun PickArt(front: Front, pick: Pick, side: Dp, dark: Boolean) {
    val soft = rememberSoftArt(rememberPickCover(pick))
    val look = front.looks[pick.id]
    val pale = remember(soft) { soft?.let(::brightness) ?: 0f }
    fun d() = front.distance(pick.id) ?: 2f
    // Largest halfway, when both covers are on the screen.
    fun meet(d: Float) = if (abs(d) >= 1f) 0f else sin(Math.PI * abs(d)).toFloat()
    Box(Modifier.requiredSize(side).offset(y = -Over).graphicsLayer {
        val d = d()
        alpha = if (abs(d) >= 1f) 0f else 1f
        compositingStrategy = CompositingStrategy.Offscreen
        translationX = d * (side - Over * 2).toPx() - d.sign * 95.dp.toPx() * meet(d)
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
        if (soft != null) Image(soft, null, Modifier.fillMaxSize().melt(0.62f, 0.97f).then(slide), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().melt(0.46f, 0.92f).then(slide)) {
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

/** How bright the brighter parts of a picture are, from 0 to 1. */
private fun brightness(art: ImageBitmap): Float {
    val map = art.toPixelMap()
    val luma = FloatArray(map.width * map.height) { i -> map[i % map.width, i / map.width].let { 0.299f * it.red + 0.587f * it.green + 0.114f * it.blue } }
    luma.sort()
    return luma[luma.size * 7 / 10]
}

/** The top of Home on a phone: swipe the cover for another pick, or tap one of the cards below it. */
@Composable
internal fun FrontPager(front: Front, actions: Actions, title: @Composable () -> Unit) {
    val haptics = LocalHapticFeedback.current; val spots = LocalCoverSpots.current
    var area by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val pick = front.picks.getOrNull(front.chosen) ?: return
    fun open(p: Pick) { if (p.album != null) spots.tap(area); actions.open(p) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth.toFloat()
        val drag = rememberDraggableState { front.drag(-it / width) }
        Box(
            Modifier.fillMaxWidth().height(frontSide(maxWidth)).draggable(drag, Orientation.Horizontal, enabled = front.picks.size > 1, onDragStopped = { speed ->
                if (front.release(-speed / width)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }).semantics {
                customActions = listOf(CustomAccessibilityAction("Next") { front.next(1); true }, CustomAccessibilityAction("Previous") { front.next(-1); true })
            }.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open ${pick.title}") { open(pick) },
        ) {
            // The part of the cover that isn't hidden, which is where an album's page grows from.
            Box(Modifier.fillMaxWidth().aspectRatio(1f).onPlaced { area = it })
            Box(Modifier.belowStatusBar()) { title() }
            Column(Modifier.align(Alignment.BottomStart)) {
                Box {
                    listOfNotNull(front.pick, front.coming).forEach { p -> key(p.id) {
                        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp).graphicsLayer {
                            val d = front.distance(p.id) ?: 1f
                            alpha = (1f - 2f * abs(d)).coerceIn(0f, 1f); translationX = d * 150.dp.toPx()
                        }.then(if (p.id == pick.id) Modifier else Modifier.clearAndSetSemantics {})) { PickText(p, wide = false) }
                    } }
                }
                PickButtons(pick, actions, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 22.dp))
            }
        }
    }
}

/** What it is, its name, and who it's by. */
@Composable
internal fun PickText(p: Pick, wide: Boolean) {
    val prefs by LocalAppContainer.current.settings.prefs.collectAsStateWithLifecycle()
    Text(p.label(prefs?.recent?.firstOrNull() == p.id), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    val size = if (wide) 64 else if (p.title.length <= 16) 42 else 34
    Text(p.title, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.headlineLarge.copy(fontSize = size.sp, lineHeight = (size * 1.08f).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    p.by?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Playing the pick, in order or not, and asking for something else. */
@Composable
internal fun PickButtons(pick: Pick, actions: Actions, modifier: Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    val container = LocalAppContainer.current
    if (pick.hasSongs) {
        fun play(shuffled: Boolean) { container.songsOf(pick).takeIf { it.isNotEmpty() }?.let { actions.from(pick.id).play(it, 0, shuffled) } }
        PlayPick(pick) { play(false) }
        RoundButton(Icons.Rounded.Shuffle, "Shuffle ${pick.title}") { play(true) }
    }
    RoundButton(Icons.Rounded.AutoAwesome, "Describe a playlist", onClick = actions.ask)
}

internal fun Actions.open(p: Pick) = when { p.album != null -> album(p.album); p.playlist != null -> playlist(p.playlist.id); else -> liked() }

/** It pauses while the pick is what's playing. */
@Composable
private fun PlayPick(pick: Pick, play: () -> Unit) {
    val container = LocalAppContainer.current
    val now by container.player.now.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val last = prefs?.recent?.firstOrNull() == pick.id
    val mine = last && remember(pick, now.songId) { now.songId != null && container.songsOf(pick).any { it.id == now.songId } }
    val what = if (mine && now.wanted) "Pause" else "Play"
    BrightButton(what, if (what == "Pause") Icons.Rounded.Pause else Icons.Rounded.PlayArrow, label = "$what ${pick.title}") { if (mine) container.player.toggle() else play() }
}

/** All the picks. The one that's shown has a line around it, and tapping that opens it. */
@Composable
internal fun FrontCards(front: Front, actions: Actions, side: Dp) {
    val haptics = LocalHapticFeedback.current; val row = rememberLazyListState()
    if (front.picks.size < 2) return
    // Also when something new comes in at the start.
    LaunchedEffect(front.chosen, front.picks.first().id) { row.animateScrollToItem(front.chosen) }
    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(front.picks, key = { _, p -> p.id }) { i, p ->
            val shown = i == front.chosen
            val tap = { if (shown) actions.open(p) else { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); front.go(p.id) } }
            if (p.playlist != null) Pinnable(p.playlist) { hold -> PickCard(p, shown, side, tap, hold) } else PickCard(p, shown, side, tap, null)
        }
    }
}

@Composable
private fun PickCard(pick: Pick, shown: Boolean, side: Dp, onClick: () -> Unit, onHold: (() -> Unit)?) {
    val line by animateFloatAsState(if (shown) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "line")
    val ink = MaterialTheme.colorScheme.onSurface
    Box(Modifier.drawBehind {
        if (line > 0f) { val w = 3.dp.toPx(); drawRoundRect(ink, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(28.dp.toPx()), Stroke(w), alpha = line) }
    }.padding(6.dp)) {
        Box(
            Modifier.size(side).clip(RoundedCornerShape(23.dp)).combinedClickable(onClick = onClick, onClickLabel = if (shown) "Open" else "Show", onLongClickLabel = onHold?.let { "Pin or unpin" }, onLongClick = onHold)
                .semantics { selected = shown },
        ) {
            when {
                pick.album != null -> Cover(pick.album, Modifier.fillMaxSize(), RectangleShape)
                pick.playlist != null -> PlaylistCover(pick.playlist, Modifier.fillMaxSize(), RectangleShape)
                else -> LikedCover(side, RectangleShape)
            }
            // White on dark, whatever the cover and the theme.
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f))).padding(start = 14.dp, end = 14.dp, top = 30.dp, bottom = 12.dp)) {
                Text(pick.title, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                pick.by?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
internal fun HistoryButton(actions: Actions) = FilledTonalIconButton(actions.history) { Icon(Icons.Rounded.History, "Listening history") }
