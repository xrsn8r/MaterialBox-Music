package app.materialbox.music.ui

import kotlin.math.abs
import app.materialbox.music.data.Album
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.layout.size
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** Where a cover was on the screen when it was tapped, and what it looked like. */
class CoverSpot internal constructor(val cover: Rect, val screen: Size, internal val from: CoverSource? = null)

/** A cover that opens a page. The page grows out of it and folds back into it. */
@Stable
internal class CoverSource(private val spots: CoverSpots, private val shape: Shape, /** Off when only a part of the cover can be seen, so a whole one can't land on it. */ val lands: Boolean, val picture: @Composable (Modifier) -> Unit) {
    internal var at: LayoutCoordinates? = null
    fun tap() = spots.tap(at, this)
    fun corner(density: Density) = at?.let { c -> (shape as? CornerBasedShape)?.topStart?.toPx(Size(c.size.width.toFloat(), c.size.height.toFloat()), density) } ?: 0f
}

@Composable
internal fun rememberCoverSource(album: Album, shape: Shape = MaterialTheme.shapes.large, lands: Boolean = true): CoverSource {
    val spots = LocalCoverSpots.current
    return remember(spots, album, shape, lands) { CoverSource(spots, shape, lands) { Cover(album, it, RectangleShape) } }
}

/** The place of a cover's own picture. It's empty while that picture is on its way to or from the page. */
@Composable
internal fun Modifier.opensFrom(source: CoverSource): Modifier {
    val spots = LocalCoverSpots.current; val density = LocalDensity.current
    return onPlaced { source.at = it }.graphicsLayer {
        val f = spots.flight?.takeIf { source.lands && it.folded.value < LANDED } ?: return@graphicsLayer
        val here = source.at?.takeIf { it.isAttached }?.let { it.findRootCoordinates().localBoundingBoxOf(it, clipBounds = false) } ?: return@graphicsLayer
        if ((here.center - f.spot.cover.center).getDistance() < 8 * density.density && abs(here.width - f.spot.cover.width) < 2) alpha = 0f
    }
}

/** A cover on its way: 0 is on its page, 1 back in its place. */
internal class Flight(val spot: CoverSpot, val folded: State<Float>)
/** From here on the cover in its place shows too, so there's no moment without one. */
private const val LANDED = 0.995f

/** Remembers which cover opened which page, so going back can close the page into it. */
class CoverSpots {
    private var tapped: CoverSpot? = null
    private val pages = HashMap<String, CoverSpot>()
    internal var flight by mutableStateOf<Flight?>(null)

    internal fun tap(cover: LayoutCoordinates?, from: CoverSource? = null) {
        tapped = cover?.takeIf { it.isAttached }?.let {
            val root = it.findRootCoordinates()
            CoverSpot(root.localBoundingBoxOf(it, clipBounds = false), Size(root.size.width.toFloat(), root.size.height.toFloat()), from)
        }
    }

    /** Opens a page and ties it to the cover that was just tapped. Pages opened in other ways have none. */
    fun opening(open: () -> String?) {
        val from = tapped; tapped = null
        val page = open() ?: return
        if (from != null) pages.putIfAbsent(page, from)
    }

    operator fun get(page: String) = pages[page]
}

val LocalCoverSpots = staticCompositionLocalOf { CoverSpots() }

/** Tells the page around it where its big cover is. */
val LocalPageCover = staticCompositionLocalOf<(LayoutCoordinates) -> Unit> { {} }

const val COVER_MS = 380
/** Gentle at both ends, so a back swipe doesn't run ahead of the finger. */
private val Fold = CubicBezierEasing(0.45f, 0f, 0.4f, 1f)

/**
 * A page that grows out of the cover it was opened from, and folds back into it. The cover itself makes the whole way;
 * everything else on the page fades out around it. The back swipe moves it along.
 */
@Composable
fun AnimatedVisibilityScope.FromCover(spot: CoverSpot?, inside: @Composable () -> Unit) {
    val content = @Composable { GlassPage(inside) }
    if (spot == null) return content()
    val fold = transition.animateFloat({ tween(COVER_MS, easing = Fold) }, label = "folded") { if (it == EnterExitState.Visible) 0f else 1f }
    val folded by fold
    val spots = LocalCoverSpots.current; val density = LocalDensity.current
    val moving by remember { derivedStateOf { fold.value > 0f } }
    if (moving) DisposableEffect(spot) { val f = Flight(spot, fold); spots.flight = f; onDispose { if (spots.flight === f) spots.flight = null } }
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var cover by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun art(size: Size) = (page?.takeIf { it.isAttached }?.let { me -> cover?.takeIf { it.isAttached }?.let { me.localBoundingBoxOf(it, clipBounds = false) } }?.takeIf { it.width > 0 }) ?: Rect(0f, 0f, size.width, size.width)
    val end = spot.from?.corner(density) ?: with(density) { 20.dp.toPx() }
    // Round soon after it sets off, and at the end exactly as round as the cover in its place.
    fun corner(p: Float) = with(density) { lerp(32.dp.toPx(), end, p) } * (p * 6).coerceAtMost(1f)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = folded
                // Turned the phone since: the cover isn't there any more, so the page just fades.
                if (spot.screen != size) { alpha = 1 - p; return@graphicsLayer }
                if (p == 0f) return@graphicsLayer
                val target = art(size)
                val scale = lerp(1f, spot.cover.width / target.width, p)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale; scaleY = scale
                translationX = lerp(target.center.x, spot.cover.center.x, p) - target.center.x * scale
                translationY = lerp(target.center.y, spot.cover.center.y, p) - target.center.y * scale
                alpha = 1f - part(p, 0.22f, 0.6f)
                clip = true
                shape = Window(lerp(Rect(0f, 0f, size.width, size.height), target, p), corner(p) / scale)
            }.onPlaced { page = it },
        ) { CompositionLocalProvider(LocalPageCover provides { cover = it }, content) }
        val from = spot.from
        if (from != null && moving) Box(
            // As large as in its place, so the picture that was already loaded for it is used.
            Modifier.size(with(density) { spot.cover.width.toDp() }).graphicsLayer {
                val p = folded; val whole = page?.size?.toSize() ?: spot.screen
                if (spot.screen != whole) { alpha = 0f; return@graphicsLayer }
                val target = art(whole); val scale = lerp(target.width / spot.cover.width, 1f, p)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale; scaleY = scale
                translationX = lerp(target.center.x, spot.cover.center.x, p) - spot.cover.width / 2 * scale
                translationY = lerp(target.center.y, spot.cover.center.y, p) - spot.cover.width / 2 * scale
                alpha = part(p, 0.04f, 0.4f) * if (from.lands) 1f else 1f - part(p, 0.7f, 1f)
                // On a phone the cover is wider than its page, which mustn't show before the page is gone.
                val beyond = (-target.left * (1 - part(p, 0.35f, 1f))).coerceAtLeast(0f) * spot.cover.width / target.width
                clip = true; shape = Window(Rect(beyond, 0f, spot.cover.width - beyond, spot.cover.width), corner(p) / scale)
            }.clearAndSetSemantics {},
        ) { from.picture(Modifier.fillMaxSize()) }
    }
}

/** How far [p] is between [from] and [to], gently. */
private fun part(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private fun lerp(a: Rect, b: Rect, p: Float) = Rect(lerp(a.left, b.left, p), lerp(a.top, b.top, p), lerp(a.right, b.right, p), lerp(a.bottom, b.bottom, p))

private class Window(private val part: Rect, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(part, CornerRadius(corner)))
}
