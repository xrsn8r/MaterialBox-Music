package app.materialbox.music.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.State
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.util.lerp
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** What the player writes with, and the colour for what's on top of that where it fills something. */
internal class Inks(val ink: Color, val paper: Color)
private val LocalInks = staticCompositionLocalOf { Inks(Color.White, Night) }
internal val playerInk: Color @Composable get() = LocalInks.current.ink
internal val playerPaper: Color @Composable get() = LocalInks.current.paper
/** Secondary text and quiet icons on the player. */
internal val Soft: Color @Composable get() = playerInk.copy(alpha = 0.7f)

/** The app's own styles, unlike those that look like another app. */
internal val PlayerStyle.own get() = this != PlayerStyle.SPOTIFY && this != PlayerStyle.TIDAL && this != PlayerStyle.APPLE
/** The whole page has the cover's colour, so it can be light. */
internal val PlayerStyle.toned get() = this == PlayerStyle.PAGE || this == PlayerStyle.MELT
/** The cover always fills the top of the page and fades into it. */
internal val PlayerStyle.fills get() = this == PlayerStyle.APPLE || this == PlayerStyle.MELT
/** The title is the largest thing on the page. */
internal val PlayerStyle.headed get() = this == PlayerStyle.PAGE || this == PlayerStyle.MELT || this == PlayerStyle.HAZE

/** The colours of the player: white on a dark page, or one ink on the cover's own colour. */
@Composable
internal fun PlayerTheme(style: PlayerStyle, seed: Int, tone: CoverTone, content: @Composable () -> Unit) {
    if (style.toned) PageToneTheme(tone, seed, clear = false) {
        val inks = remember(tone.page) { Inks(PageTone.ink(tone.page), tone.page) }
        CompositionLocalProvider(LocalContentColor provides inks.ink, LocalInks provides inks, LocalPlayerStyle provides style, content = content)
    } else CompositionLocalProvider(LocalDarkTheme provides true, LocalPureBlack provides false) {
        ArtworkTheme(seed) { CompositionLocalProvider(LocalContentColor provides Color.White, LocalPlayerStyle provides style, content = content) }
    }
}

/** A flower with round petals. [depth] is 1 for full petals and 0 for a circle, and [square] goes from the flower to a rounded square. */
internal data class Blossom(private val petals: Int = PETALS, private val depth: Float = 1f, private val square: Float = 0f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Generic(Path().apply {
        val points = petals * 24
        for (i in 0 until points) {
            val a = i * 2 * PI.toFloat() / points
            // In halves of its width: 1 is the edge.
            val flower = lerp(1f, petal(a, petals), depth)
            val box = (abs(cos(a)).pow(7) + abs(sin(a)).pow(7)).pow(-1f / 7)
            val r = lerp(flower, box, square)
            val x = size.width / 2 * (1 + r * sin(a)); val y = size.height / 2 * (1 - r * cos(a))
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    })
}
private const val PETALS = 12
private fun petal(angle: Float, petals: Int) = 0.949f + 0.051f * cos(petals * angle)

/** How far a record has turned, in degrees. */
@Composable
internal fun rememberSpin(on: Boolean) = rememberDrift(on, TURN)
/** Seconds for one turn. That's slower than a real one, so the cover can still be made out. */
private const val TURN = 7.5f

/** A record with the cover as its label. [open] goes from 0 to 1 as only the cover is left. The disc itself looks the same however far it has turned, so only the label does. */
@Composable
internal fun Record(angle: State<Float>, open: () -> Float, modifier: Modifier, label: @Composable (Modifier) -> Unit) {
    val shine = lerp(MaterialTheme.colorScheme.primary, Color.White, 0.6f)
    Box(modifier.drawBehind { disc(shine) }.drawWithContent {
        drawContent()
        val gone = 1f - open().coerceIn(0f, 1f)
        if (gone > 0f) { drawCircle(Color.Black, 6.5.dp.toPx(), alpha = 0.35f * gone); drawCircle(Night, 5.dp.toPx(), alpha = gone) }
    }) {
        label(Modifier.fillMaxSize().graphicsLayer {
            val o = open().coerceIn(0f, 1f)
            // The short way back to upright.
            rotationZ = (angle.value / TURN * 360f).let { if (it > 180f) it - 360f else it } * (1f - o)
            scaleX = lerp(LABEL, 1f, o); scaleY = scaleX
            shape = Blossom(depth = 0f, square = o); clip = true
        })
    }
}
private const val LABEL = 0.62f

private fun DrawScope.disc(shine: Color) {
    val r = size.minDimension / 2
    drawCircle(Color(0xFF0B0B0D), r)
    // Grooves, with a wider gap between the songs.
    val step = 2.6.dp.toPx(); val line = 0.8.dp.toPx(); var at = r * LABEL + step * 2.5f; var n = 0
    while (at < r - step * 1.5f) { if (n % 9 != 8) drawCircle(Color.White, at, alpha = 0.05f + 0.035f * (n * 7 % 5) / 4f, style = Stroke(line)); at += step; n++ }
    // Light falls on it from two sides.
    val none = shine.copy(alpha = 0f)
    drawCircle(Brush.sweepGradient(0.02f to none, 0.1f to shine.copy(alpha = 0.26f), 0.19f to none, 0.52f to none, 0.6f to shine.copy(alpha = 0.32f), 0.7f to none), r)
    drawCircle(shine, r - line, alpha = 0.22f, style = Stroke(line * 1.6f))
    drawCircle(Color.Black, r * LABEL + 2.dp.toPx(), alpha = 0.6f)
}

/** How much of the ring's width the cover inside it has. */
internal const val INSIDE_RING = 0.8f
/** Where the ring's line runs: halfway between its hills and valleys, and how high those are, in halves of its width. */
private const val RING = 0.893f
private const val HILL = 0.048f

/** The seek bar of the Bloom style, around the cover. Only a finger that moves along it takes hold, so covers can still be swiped and the page pulled down. */
@Composable
internal fun SeekRing(now: NowPlaying, song: Song, dragged: MutableState<Float?>, modifier: Modifier) {
    val at = rememberSeek(now, song, dragged)
    val seek by rememberUpdatedState(at)
    val held by animateFloatAsState(if (at.held) 1f else 0f, label = "held")
    val light = accent(); val rest = playerInk.copy(alpha = 0.2f)
    val whole = remember { Path() }; val done = remember { Path() }
    Canvas(
        modifier.semantics {
            contentDescription = "Position"; stateDescription = time(at.ms); progressBarRangeInfo = ProgressBarRangeInfo(at.part, 0f..1f)
            if (at.length > 0) setProgress { at.drag(it.coerceIn(0f, 1f)); at.done(); true }
        }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val middle = Offset(size.width / 2f, size.height / 2f); val start = down.position - middle; val away = start.getDistance()
                if (seek.length <= 0 || abs(away - middle.x * RING) > 28.dp.toPx()) return@awaitEachGesture
                var taken = false; var last = turn(start)
                while (true) {
                    val p = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val moved = p.position - down.position; val far = moved.getDistance() >= viewConfiguration.touchSlop
                    if (!taken && p.isConsumed) break
                    if (!p.pressed) { if (!taken && !far) { seek.drag(turn(p.position - middle)); taken = true }; p.consume(); break }
                    if (!taken) {
                        if (!far) continue
                        // Along the ring, or across it?
                        if (abs(moved.y * start.x - moved.x * start.y) / away < moved.getDistance() * 0.7f) break
                        taken = true
                    }
                    // It stops at the top instead of going from the end to the start.
                    last = turn(p.position - middle).let { if (it - last > 0.5f) 0f else if (last - it > 0.5f) 1f else it }
                    seek.drag(last); p.consume()
                }
                if (taken) seek.done()
            }
        },
    ) {
        val half = size.width / 2
        fun point(part: Float): Offset { val a = part * 2 * PI.toFloat(); val r = half * (RING + HILL * cos(PETALS * a)); return Offset(half + r * sin(a), half - r * cos(a)) }
        fun Path.along(to: Float) { rewind(); val steps = (to * STEPS).toInt(); for (i in 0..steps) point(i / STEPS.toFloat()).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }; point(to).let { lineTo(it.x, it.y) } }
        val part = at.glide().coerceIn(0f, 1f)
        whole.along(1f); drawPath(whole, rest, style = Stroke(5.dp.toPx(), join = StrokeJoin.Round))
        done.along(part); drawPath(done, light, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(light, (8f + 2.5f * held).dp.toPx(), point(part))
    }
}
private const val STEPS = 288

/** How far around the ring this is, from the top: 0 to 1. */
internal fun turn(at: Offset) = (atan2(at.x, -at.y) / (2 * PI.toFloat())).let { if (it < 0) it + 1 else it }

/** A title as large as its words allow. [height] is what its lines need. */
internal class Heading(val style: TextStyle, val lines: Int, val height: Dp)

/** As large as fits in [width] and [height], without breaking a word. */
@Composable
internal fun rememberHeading(title: String, look: PlayerStyle, width: Dp, height: Dp): Heading {
    val measurer = rememberTextMeasurer(); val density = LocalDensity.current
    val base = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.035).em, lineHeight = 1.em, lineBreak = LineBreak.Heading)
    return remember(title, look, width, height, density, base) {
        val lines = if (look == PlayerStyle.HAZE) 3 else 2
        val most = width.value * when (look) { PlayerStyle.HAZE -> 0.24f; PlayerStyle.PAGE -> 0.17f; else -> 0.148f }
        with(density) {
            var size = most.coerceAtLeast(SMALLEST)
            while (true) {
                val style = base.copy(fontSize = size.dp.toSp())
                val laid = measurer.measure(title, style, maxLines = lines, constraints = Constraints(maxWidth = width.roundToPx().coerceAtLeast(1)))
                val whole = !laid.hasVisualOverflow && (0 until laid.lineCount - 1).none { splits(title, laid.getLineEnd(it)) }
                if (size <= SMALLEST || whole && laid.size.height.toDp() <= height) return@remember Heading(style, lines, laid.size.height.toDp())
                size = (size - 2f).coerceAtLeast(SMALLEST)
            }
            @Suppress("UNREACHABLE_CODE") error("")
        }
    }
}
private const val SMALLEST = 26f

/** Whether a new line at [at] would cut a word in two. */
internal fun splits(text: String, at: Int): Boolean {
    if (at <= 0 || at >= text.length) return false
    val before = text[at - 1]; val after = text[at]
    // Some languages have no spaces between words.
    return before.isLetterOrDigit() && after.isLetterOrDigit() && !Character.isIdeographic(before.code) && !Character.isIdeographic(after.code) && before.code !in 0x3040..0x30FF
}

/** Two circles beside a flower, which closes to a circle while nothing plays. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PetalButtons(now: NowPlaying) = Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp).height(96.dp), Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val player = LocalAppContainer.current.player
    val side = Modifier.size(76.dp).clip(CircleShape).background(playerInk.copy(alpha = 0.1f))
    Press(Icons.Rounded.SkipPrevious, "Previous", 32.dp, side) { player.previous() }
    val open by animateFloatAsState(if (now.playing || now.loading) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "open")
    PlayPress(now, 40.dp, playerPaper, Modifier.size(96.dp).clip(Blossom(9, open.coerceIn(0f, 1.6f))).background(accent()))
    Press(Icons.Rounded.SkipNext, "Next", 32.dp, side) { player.next() }
}

/** Only the icons. */
@Composable
internal fun BareButtons(now: NowPlaying) = Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp).height(90.dp), Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val player = LocalAppContainer.current.player
    Press(Icons.Rounded.SkipPrevious, "Previous", 44.dp, Modifier.size(72.dp).clip(CircleShape)) { player.previous() }
    PlayPress(now, 76.dp, playerInk, Modifier.size(90.dp).clip(CircleShape))
    Press(Icons.Rounded.SkipNext, "Next", 44.dp, Modifier.size(72.dp).clip(CircleShape)) { player.next() }
}

@Composable
private fun Press(icon: ImageVector, label: String, size: Dp, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) { Icon(icon, null, Modifier.size(size)) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlayPress(now: NowPlaying, size: Dp, tint: Color, modifier: Modifier) {
    val player = LocalAppContainer.current.player
    Box(modifier.clickable(role = Role.Button) { player.toggle() }.semantics { contentDescription = if (now.loading) "Loading" else if (now.playing) "Pause" else "Play" }, Alignment.Center) {
        if (now.loading) LoadingIndicator(Modifier.size(44.dp), color = tint)
        else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(size), tint = tint)
    }
}
