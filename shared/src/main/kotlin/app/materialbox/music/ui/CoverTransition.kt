package app.materialbox.music.ui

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

/** Where a cover was on the screen when it was tapped. */
class CoverSpot(val cover: Rect, val screen: Size)

/** Remembers which cover opened which page, so going back can close the page into it. */
class CoverSpots {
    private var tapped: CoverSpot? = null
    private val pages = HashMap<String, CoverSpot>()

    fun tap(cover: LayoutCoordinates?) {
        tapped = cover?.takeIf { it.isAttached }?.let {
            val root = it.findRootCoordinates()
            CoverSpot(root.localBoundingBoxOf(it, clipBounds = false), Size(root.size.width.toFloat(), root.size.height.toFloat()))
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

/** A page that grows out of the cover it was opened from, and folds back into it. The back swipe moves it along. */
@Composable
fun AnimatedVisibilityScope.FromCover(spot: CoverSpot?, inside: @Composable () -> Unit) {
    val content = @Composable { GlassPage(inside) }
    if (spot == null) return content()
    val folded by transition.animateFloat({ tween(COVER_MS, easing = Fold) }, label = "folded") { if (it == EnterExitState.Visible) 0f else 1f }
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var cover by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = folded
            // Turned the phone since: the cover isn't there any more, so the page just fades.
            if (spot.screen != size) { alpha = 1 - p; return@graphicsLayer }
            if (p == 0f) return@graphicsLayer
            val art = page?.takeIf { it.isAttached }?.let { me -> cover?.takeIf { it.isAttached }?.let { me.localBoundingBoxOf(it, clipBounds = false) } }?.takeIf { it.width > 0 }
            val target = art ?: Rect(0f, 0f, size.width, size.width)
            val scale = lerp(1f, spot.cover.width / target.width, p)
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = scale; scaleY = scale
            translationX = lerp(target.center.x, spot.cover.center.x, p) - target.center.x * scale
            translationY = lerp(target.center.y, spot.cover.center.y, p) - target.center.y * scale
            // With the cover scrolled away there's nothing to land on the other one, so the page dissolves over it.
            if (art == null) alpha = ((1 - p) * 2).coerceAtMost(1f)
            clip = true
            shape = Window(lerp(Rect(0f, 0f, size.width, size.height), target, p), lerp(32f, 20f, p).dp.toPx() * (p * 6).coerceAtMost(1f) / scale)
        }.onPlaced { page = it },
    ) { CompositionLocalProvider(LocalPageCover provides { cover = it }, content) }
}

private fun lerp(a: Rect, b: Rect, p: Float) = Rect(lerp(a.left, b.left, p), lerp(a.top, b.top, p), lerp(a.right, b.right, p), lerp(a.bottom, b.bottom, p))

private class Window(private val part: Rect, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(part, CornerRadius(corner)))
}
