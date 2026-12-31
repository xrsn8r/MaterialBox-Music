package app.materialbox.music.ui

import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.snapshots.Snapshot
import java.util.WeakHashMap
import android.view.ViewTreeObserver
import android.view.View
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.drawPlainBackdrop
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.BoxScope
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.materialbox.common.LocalPowerSave
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.abs
import kotlin.math.tanh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// Liquid glass: a lens over the page. It bends what's behind it at its edges, splits its colours a little, catches
// light on its rim, and swells and stretches under a finger. The optics are Backdrop's (github.com/Kyant0).

/** Lenses need Android 13. Before that, and in Battery Saver, glass is a dark pane. */
internal val bends: Boolean @Composable get() = Build.VERSION.SDK_INT >= 33 && !LocalPowerSave.current

/** What's behind glass: a page that's drawn once, into a layer that every piece of glass over it can show again. */
@Stable
internal class LiquidSource(val layer: GraphicsLayer) : Backdrop {
    override val isCoordinatesDependent = true
    var place: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    /** Once it knows its window. */
    var pulse: Pulse? by mutableStateOf(null)
    /** How many need it, for a source that isn't always kept. */
    var wanted by mutableIntStateOf(0)

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?) = show(coordinates) { drawLayer(layer) }

    /** For a sheet, which reaches past the edges of the page. The page goes on there as in a mirror, or its glass would fade out towards them. */
    internal val mirrored = object : Backdrop {
        override val isCoordinatesDependent = true
        override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?) = show(coordinates) {
            val w = layer.size.width.toFloat(); val h = layer.size.height.toFloat()
            fun across() { drawLayer(layer); scale(-1f, 1f, Offset.Zero) { drawLayer(layer) }; scale(-1f, 1f, Offset(w, 0f)) { drawLayer(layer) } }
            across(); scale(1f, -1f, Offset(0f, h)) { across() }; scale(1f, -1f, Offset.Zero) { across() }
        }
    }

    private fun DrawScope.show(coordinates: LayoutCoordinates?, page: DrawScope.() -> Unit) {
        pulse?.beat
        val here = coordinates?.takeIf { it.isAttached } ?: return
        val there = place?.takeIf { it.isAttached } ?: return
        // Menus and sheets are in windows of their own.
        val same = here.findRootCoordinates() == there.findRootCoordinates()
        fun at(p: Offset) = if (same) there.localPositionOf(here, p) else there.screenToLocal(here.localToScreen(p))
        // The page stays as it is while the glass over it grows, so that's undone here.
        val middle = Offset(here.size.width / 2f, here.size.height / 2f); val m = at(middle)
        val wide = ((at(middle + Offset(100f, 0f)) - m).x / 100f).takeIf { it > 0.01f } ?: 1f
        val tall = ((at(middle + Offset(0f, 100f)) - m).y / 100f).takeIf { it > 0.01f } ?: 1f
        withTransform({ scale(1f / wide, 1f / tall, middle); translate(middle.x - m.x, middle.y - m.y) }) { page() }
    }
}

/**
 * Draws glass again along with its window. Android keeps the picture it made of a lens, and doesn't notice when only
 * something inside of what it shows has changed, such as a page that scrolls or a video.
 *
 * Drawing it asks for another frame, so every so often one is left out. If none follows that, nothing moves any more,
 * and it's drawn one last time.
 */
internal class Pulse private constructor(private val window: View) : ViewTreeObserver.OnPreDrawListener {
    var beat by mutableIntStateOf(0); private set
    private var users = 0
    private var left = RUN
    private var last = false
    private val over = Runnable { last = false }
    private val finish = Runnable { last = true; next(); window.postDelayed(over, WAIT_MS) }

    private fun next() { beat++; Snapshot.sendApplyNotifications() }

    override fun onPreDraw(): Boolean {
        if (last) { last = false; return true }
        window.removeCallbacks(finish)
        if (left-- > 0) next() else { left = RUN; window.postDelayed(finish, WAIT_MS) }
        return true
    }

    fun use() { if (users++ == 0) window.viewTreeObserver.addOnPreDrawListener(this) }
    fun drop() { if (--users == 0) { window.viewTreeObserver.removeOnPreDrawListener(this); window.removeCallbacks(finish); all.remove(window) } }

    companion object {
        private const val RUN = 8
        private const val WAIT_MS = 80L
        // One for a window: two would keep each other going.
        private val all = WeakHashMap<View, Pulse>()
        fun of(view: View): Pulse = view.rootView.let { w -> all.getOrPut(w) { Pulse(w) } }
    }
}

@Composable
internal fun rememberLiquidSource(): LiquidSource {
    val layer = rememberGraphicsLayer(); val view = LocalView.current; val bends = bends
    val source = remember(layer) { LiquidSource(layer) }
    DisposableEffect(source, view, bends) { val pulse = if (bends) Pulse.of(view).also { it.use() } else null; source.pulse = pulse; onDispose { pulse?.drop(); source.pulse = null } }
    return source
}

/** Shows through glass that's over it. Never put that glass inside: it can't show itself. */
internal fun Modifier.liquidSource(source: LiquidSource, /** Only for the glass, not on the screen itself. */ hidden: Boolean = false, always: Boolean = true, /** Behind all of it. Null where glass may show the screen itself. */ ground: Color? = Color.Black) =
    onGloballyPositioned { source.place = it }.drawWithContent {
        if (!always && source.wanted == 0) return@drawWithContent drawContent()
        val content = this
        source.layer.record { if (ground != null) drawRect(ground); content.drawContent() }
        if (!hidden) drawLayer(source.layer)
    }

/** Shows one thing in front of another. */
internal class Both(private val back: Backdrop, private val front: Backdrop, /** Reads whatever moves the glass, so it's drawn again along with that. */ private val moves: () -> Unit) : Backdrop {
    override val isCoordinatesDependent = true
    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?) {
        moves()
        with(back) { drawBackdrop(density, coordinates, layerBlock) }; with(front) { drawBackdrop(density, coordinates, layerBlock) }
    }
}

/** How a piece of glass is cut. [edge] is how far in it bends, and [pull] how far it reaches for what it shows there. */
internal class Cut(val edge: Dp, val pull: Dp, val blur: Dp, /** What it adds to what's behind it, so white can be read on it. */ val tint: Color, /** No blur to hide behind: only a bend and a hairline. */ val thin: Boolean = false) {
    companion object {
        /** For the player's icons, over a picture or its colours. As clear and thin as it gets. */
        val Clear = Cut(12.dp, 20.dp, 0.6.dp, Color.Transparent, thin = true)
        /** Icons on it, over anything. */
        val Button = Cut(14.dp, 22.dp, 4.dp, Color(0xFF0B0B0D).copy(alpha = 0.3f))
        /** Text on it. */
        val Bar = Cut(22.dp, 28.dp, 6.dp, Color(0xFF101012).copy(alpha = 0.42f))
        /** A list on it. */
        val Sheet = Cut(24.dp, 36.dp, 14.dp, Color(0xFF101012).copy(alpha = 0.6f))
    }
}

internal val Capsule = RoundedCornerShape(percent = 50)
private val Thin = Highlight(width = 0.4.dp, blurRadius = 0.2.dp, alpha = 0.8f, style = HighlightStyle.Default(color = Color.White.copy(alpha = 0.55f), angle = 52f, falloff = 1.6f))
private val Light = Highlight(width = 0.8.dp, blurRadius = 0.4.dp, alpha = 0.95f, style = HighlightStyle.Default(color = Color.White.copy(alpha = 0.62f), angle = 52f, falloff = 1.4f))

/** Glass over [source]. */
@Composable
internal fun Modifier.liquid(source: Backdrop?, cut: Cut = Cut.Bar, shape: Shape = Capsule, touch: Touch? = null, shadow: Boolean = true, /** Whether it's this that feels the finger, rather than what's around it. */ feels: Boolean = true): Modifier {
    if (source == null || !bends) return then(if (touch != null && feels) touch.feel else Modifier).pane(shape, Color(0xFF161618).copy(alpha = 0.95f))
    return drawBackdrop(
        source, { shape },
        effects = {
            // Black becomes a little lighter and white darker, so it's seen on both, and white can be read on it.
            if (cut.thin) colorControls(brightness = -0.07f, contrast = 0.7f, saturation = 1.3f) else vibrancy()
            blur(cut.blur.toPx())
            lens(cut.edge.toPx().coerceAtMost(size.minDimension / 2), cut.pull.toPx(), chromaticAberration = true)
        },
        highlight = { if (cut.thin) Thin else Light },
        shadow = if (shadow && !cut.thin) ({ Shadow(radius = 18.dp, color = Color.Black.copy(alpha = 0.35f)) }) else null,
        innerShadow = if (cut.thin) null else ({ InnerShadow(radius = 10.dp, color = Color.White.copy(alpha = 0.07f)) }),
        layerBlock = touch?.let { t -> { with(t) { stretch() } } },
        onDrawSurface = { drawRect(cut.tint) },
    ).then(if (touch != null) (if (feels) touch.light.then(touch.feel) else touch.light) else Modifier)
}

/** A finger on glass. It swells, leans after the finger, and lights up below it. */
@Stable
internal class Touch(private val scope: CoroutineScope) {
    private val on = Animatable(0f)
    private val at = Animatable(Offset.Zero, Offset.VectorConverter)
    private var start = Offset.Zero

    fun GraphicsLayerScope.stretch() {
        val p = on.value; if (p == 0f && at.value == start) return
        val by = at.value - start; val room = size.minDimension
        // It has no size until it has been laid out.
        if (!(room > 0f)) return
        translationX = room * tanh(0.05f * by.x / room); translationY = room * tanh(0.05f * by.y / room)
        val grow = 6.dp.toPx() * p; val far = 5.dp.toPx()
        scaleX = 1f + (grow + far * tanh(abs(by.x) / size.maxDimension)) / size.width
        scaleY = 1f + (grow + far * tanh(abs(by.y) / size.maxDimension)) / size.height
    }

    val light = Modifier.drawWithContent {
        val p = on.value.coerceIn(0f, 1f)
        if (p > 0f) {
            drawRect(Color.White.copy(alpha = 0.06f * p), blendMode = BlendMode.Plus)
            drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f * p), Color.Transparent), at.value, size.maxDimension.coerceAtMost(size.minDimension * 2.4f)), blendMode = BlendMode.Plus)
        }
        drawContent()
    }

    /** Only watches, so taps and drags still reach what's on the glass. */
    val feel = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            start = down.position
            scope.launch { at.snapTo(start) }; scope.launch { on.animateTo(1f, spring(0.5f, 380f)) }
            try {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!e.pressed) break
                    scope.launch { at.snapTo(e.position) }
                }
            } finally {
                scope.launch { on.animateTo(0f, spring(0.45f, 260f)) }; scope.launch { at.animateTo(start, spring(0.45f, 260f)) }
            }
        }
    }
}

@Composable
internal fun rememberTouch(): Touch { val scope = rememberCoroutineScope(); return remember(scope) { Touch(scope) } }

/** The whole app, for the glass of menus and sheets. It's only kept while one is open. */
internal val LocalLiquidApp = staticCompositionLocalOf<LiquidSource?> { null }

/** The glass of a menu or sheet, which is in a window of its own. */
@Composable
internal fun Modifier.windowGlass(shape: Shape, /** Clipped by what it's in. */ inside: Boolean = false): Modifier {
    val app = LocalLiquidApp.current
    if (app != null) DisposableEffect(app) { app.wanted++; onDispose { app.wanted-- } }
    return liquid(app?.mirrored, Cut.Sheet, shape, shadow = !inside)
}

/** The knob turns to glass while it's on its way, and shows the track bent below it. */
@Composable
internal fun GlassSwitch(on: Boolean, modifier: Modifier = Modifier) {
    val track by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color(0xFF39393D), label = "track")
    val at by animateFloatAsState(if (on) 1f else 0f, spring(0.72f, 320f), label = "knob")
    val clear = remember { Animatable(0f) }; var before by remember { mutableStateOf(on) }
    LaunchedEffect(on) { if (on != before) { before = on; clear.animateTo(1f, spring(1f, 1400f)); clear.animateTo(0f, spring(0.8f, 160f)) } }
    val source = rememberLiquidSource(); val glass = bends
    Box(modifier.size(62.dp, 28.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.size(62.dp, 28.dp).liquidSource(source, ground = null).background(track, CircleShape))
        val knob = Modifier.graphicsLayer { translationX = 2.dp.toPx() + at * 20.dp.toPx() }
        if (!glass) Box(knob.size(38.dp, 24.dp).background(Color.White, CircleShape))
        else Box(knob.drawBackdrop(
            source, { Capsule },
            effects = { val c = clear.value.coerceIn(0f, 1f); lens(6.dp.toPx() * c, 12.dp.toPx() * c, chromaticAberration = true) },
            highlight = { Light.copy(alpha = clear.value.coerceIn(0f, 1f)) }, shadow = { Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.25f)) },
            layerBlock = { val s = 1f + 0.42f * clear.value; scaleX = s; scaleY = s },
            onDrawSurface = { drawRect(Color.White.copy(alpha = (1f - 0.92f * clear.value).coerceIn(0f, 1f))) },
        ).size(38.dp, 24.dp))
    }
}

// What the shared pages need of all this. The Windows app has no such style, and only stands in for it.

/** What's behind the glass on this part of a page. */
private val LocalBehind = staticCompositionLocalOf<Pair<Backdrop, Cut>?> { null }
/** For what's in front of that, and still behind the glass. */
private val LocalFront = staticCompositionLocalOf<LiquidSource?> { null }

/** [behind], and over it [over], in which [clearGlass] shows it. */
@Composable
internal fun LiquidUnder(modifier: Modifier = Modifier, behind: @Composable () -> Unit, /** Its glass is as clear as it gets, and also shows what's [seenThroughGlass]. */ clear: Boolean = false, over: @Composable BoxScope.() -> Unit) {
    val source = rememberLiquidSource(); val front = rememberLiquidSource()
    val all = remember(source, front, clear) { if (clear) Both(source, front) {} to Cut.Clear else source to Cut.Button }
    Box(modifier) {
        Box(Modifier.liquidSource(source)) { behind() }
        CompositionLocalProvider(LocalBehind provides all, LocalFront provides front.takeIf { clear }) { over() }
    }
}

/** Something in the front of a clear [LiquidUnder] that its glass bends as well. No glass can be inside, and it's drawn before all of it. */
@Composable
internal fun Modifier.seenThroughGlass(): Modifier = LocalFront.current?.let { liquidSource(it, ground = null) } ?: this

/** Glass for a button or a few. Where nothing is known to be behind it, it's a dark pane. */
@Composable
internal fun Modifier.clearGlass(shape: Shape = CircleShape): Modifier = LocalBehind.current.let { if (it == null) pane(shape) else liquid(it.first, it.second, shape, rememberTouch()) }

/** The page grows softer and darker where it slides below the clock and the buttons beside it. */
@Composable
internal fun LiquidEdge(amount: () -> Float) {
    val source = LocalBehind.current?.first; val tall = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 76.dp
    val soft = source != null && !LocalPowerSave.current
    Box(Modifier.fillMaxWidth().height(tall).graphicsLayer { alpha = amount(); compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent(); drawRect(Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black.copy(alpha = 0.85f), 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }.then(if (soft) Modifier.drawPlainBackdrop(source!!, { RectangleShape }, { blur(9.dp.toPx()) }, onDrawSurface = { drawRect(Color.Black.copy(alpha = 0.5f)) }) else Modifier.background(Color.Black.copy(alpha = 0.85f))))
}
