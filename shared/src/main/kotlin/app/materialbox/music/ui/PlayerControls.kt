package app.materialbox.music.ui

import androidx.compose.runtime.MutableState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.toShape
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.FileSound
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Controls(now: NowPlaying, song: Song, view: PlayerView, modifier: Modifier = Modifier, volume: Boolean = true, menu: (@Composable () -> Unit)? = null, dragged: MutableState<Float?> = rememberDragged(song), /** The seek bar is around the cover. */ ring: Boolean = false, onView: (PlayerView) -> Unit) {
    val style = LocalPlayerStyle.current
    fun turn(to: PlayerView) = onView(if (view == to) PlayerView.COVER else to)
    Column(modifier.fillMaxWidth()) {
        if (ring) Times(now, song, dragged) else Position(now, song, dragged)
        when (style) {
            PlayerStyle.MB, PlayerStyle.PAGE, PlayerStyle.MELT -> Tiles(now)
            PlayerStyle.BLOOM -> PetalButtons(now)
            PlayerStyle.HAZE -> GlassButtons(now)
            else -> Transport(now)
        }
        // A phone has buttons for this.
        if (volume && (style == PlayerStyle.MB || style == PlayerStyle.APPLE || !isPhone)) VolumeLine(Modifier.padding(bottom = 10.dp))
        if (style == PlayerStyle.MB || style == PlayerStyle.PAGE) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val parts = PlayerView.entries.filter { it.icon != null }
            val elsewhere = rememberElsewhere()
            parts.forEach { p -> PillPart(p.icon!!, elsewhere?.name?.takeIf { p == PlayerView.CONNECT } ?: p.label, view == p, first = p == parts.first(), last = p == parts.last(), Modifier.weight(1f), lit = elsewhere != null && p == PlayerView.CONNECT) { turn(p) } }
        } else ViewRow(view, now, menu) { turn(it) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Tiles(now: NowPlaying) = Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp).height(84.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    val player = LocalAppContainer.current.player
    Tile("Previous", 28.dp, Tint, Modifier.weight(1f), { player.previous() }) { Icon(Icons.Rounded.SkipPrevious, null, Modifier.size(32.dp)) }
    // It rounds off while nothing plays.
    val corner by animateDpAsState(if (now.playing || now.loading) 28.dp else 42.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "corner")
    Tile(if (now.loading) "Loading" else if (now.playing) "Pause" else "Play", corner.coerceAtLeast(0.dp), accent(), Modifier.weight(1.25f), { player.toggle() }) {
        if (now.loading) LoadingIndicator(Modifier.size(44.dp), color = playerPaper)
        else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(38.dp), tint = playerPaper)
    }
    Tile("Next", 28.dp, Tint, Modifier.weight(1f), { player.next() }) { Icon(Icons.Rounded.SkipNext, null, Modifier.size(32.dp)) }
}

private val Tint: Color @Composable get() = playerInk.copy(alpha = 0.08f)

/** Nearly white, with a hint of the cover's colour. */
@Composable
internal fun accent() = lerp(MaterialTheme.colorScheme.primary, playerInk, 0.55f)

@Composable
private fun Tile(label: String, corner: Dp, fill: Color, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) = Box(
    modifier.fillMaxHeight().clip(RoundedCornerShape(corner)).background(fill).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
) { content() }

/** How long the wave takes to move on by one of its hills. */
private const val WAVE_NANOS = 2.4e9f

/** A thin line with a small upright handle that grows under the finger, or what the chosen player style has instead. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Line(value: Float, label: String, state: String, modifier: Modifier = Modifier, enabled: Boolean = true, /** Null for a straight line. */ wave: Boolean? = null, /** Where to draw it when that moves more smoothly than [value]. */ glide: (() -> Float)? = null, touch: MutableInteractionSource = remember { MutableInteractionSource() }, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val held by touch.collectIsDraggedAsState()
    val tall by animateDpAsState(if (held) 26.dp else 16.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "tall")
    // Waves while music plays, and straightens out under the finger so you can aim.
    val style = LocalPlayerStyle.current
    val own = style == PlayerStyle.MB
    val height by animateFloatAsState(if (wave == true && own && !held) 1f else 0f, tween(500), label = "wave")
    val moving = wave == true && own && !held && !LocalPowerSave.current
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        var before = 0L
        // About 30 times a second is smooth enough for something this slow, and easier on the battery.
        while (moving) { withInfiniteAnimationFrameNanos { t -> if (before != 0L) phase = (phase + (t - before) / WAVE_NANOS) % 1f; before = t }; delay(25) }
    }
    val ink = LocalContentColor.current
    val path = remember { Path() }
    val slider = remember { SliderState() }
    slider.value = value
    Slider(
        slider, onChange, modifier.height(32.dp).semantics { contentDescription = label; stateDescription = state }, enabled,
        onValueChangeFinished = onDone, interactionSource = touch,
        thumb = { Spacer(Modifier.height(32.dp)) },
        track = { s ->
            Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                val part = (glide?.invoke() ?: s.value).coerceIn(0f, 1f)
                if (!own) return@Canvas plain(style, part, (tall.value - 16f) / 10f, ink)
                val line = 4.dp.toPx(); val handle = 4.dp.toPx(); val gap = 5.dp.toPx(); val middle = size.height / 2
                val x = handle / 2 + part * (size.width - handle)
                fun bar(from: Float, to: Float, color: Color) { if (to - from > line) drawLine(color, Offset(from + line / 2, middle), Offset(to - line / 2, middle), line, StrokeCap.Round) }
                val end = x - handle / 2 - gap - line / 2; val start = line / 2
                if (height > 0.01f && end > start) {
                    val length = 32.dp.toPx(); val rise = 3.5.dp.toPx() * height
                    path.rewind()
                    var at = start
                    while (true) {
                        // Calm at both ends, so it starts on the line and meets the handle.
                        val calm = (minOf(at - start, end - at) / (length / 2)).coerceIn(0f, 1f)
                        val y = middle + sin((at / length - phase) * 2 * PI.toFloat()) * rise * calm
                        if (at == start) path.moveTo(at, y) else path.lineTo(at, y)
                        if (at >= end) break
                        at = (at + 2.dp.toPx()).coerceAtMost(end)
                    }
                    drawPath(path, ink.copy(alpha = 0.9f), style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
                } else bar(0f, x - handle / 2 - gap, ink.copy(alpha = 0.9f))
                bar(x + handle / 2 + gap, size.width, ink.copy(alpha = 0.28f))
                val h = tall.toPx().coerceAtLeast(line)
                drawRoundRect(ink, Offset(x - handle / 2, middle - h / 2), Size(handle, h), CornerRadius(handle / 2))
            }
        },
    )
}

/** [held] goes from 0 to 1 under the finger. */
private fun DrawScope.plain(style: PlayerStyle, value: Float, held: Float, ink: Color) {
    val capsule = style != PlayerStyle.SPOTIFY && style != PlayerStyle.TIDAL
    val thick = (if (capsule) (if (style.toned) 8f else if (style.own) 6f else 7f) + 5f * held else if (style == PlayerStyle.TIDAL) 3f else 4f).coerceAtLeast(1f).dp.toPx()
    val y = (size.height - thick) / 2; val x = value * size.width
    val round = CornerRadius(thick / 2)
    drawRoundRect(ink.copy(alpha = 0.28f), Offset(0f, y), Size(size.width, thick), round)
    // A capsule fills with a straight edge, inside its round ends.
    if (capsule) clipPath(Path().apply { addRoundRect(RoundRect(0f, y, size.width, y + thick, round)) }) { drawRect(ink.copy(alpha = if (style.own) 1f else 0.8f), Offset(0f, y), Size(x, thick)) }
    else drawRoundRect(ink, Offset(0f, y), Size(x, thick), round)
    val dot = when (style) { PlayerStyle.SPOTIFY -> 6f + 2f * held; PlayerStyle.TIDAL -> 7f * held; else -> 0f }.dp.toPx()
    if (dot > 0f) drawCircle(ink, dot, Offset(x.coerceIn(dot, (size.width - dot).coerceAtLeast(dot)), size.height / 2))
}

/** Where the finger holds the seek bar, while it does. */
@Composable
internal fun rememberDragged(song: Song) = remember(song.id) { mutableStateOf<Float?>(null) }

/** Where the song is, or where the finger holds it. It only goes there once it's let go. */
internal class Seek(val ms: Long, val length: Long, val part: Float, val held: Boolean, /** Like [part], but without steps. For drawing. */ val glide: () -> Float, val drag: (Float) -> Unit, val done: () -> Unit)

@Composable
internal fun rememberSeek(now: NowPlaying, song: Song, hold: MutableState<Float?> = rememberDragged(song)): Seek {
    val player = LocalAppContainer.current.player
    val at = rememberPosition(now)
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    val glide = rememberGlide(now, length)
    var dragged by hold
    return Seek(
        dragged?.let { (it * length).toLong() } ?: if (length > 0) at.coerceAtMost(length) else at, length,
        dragged ?: if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f, dragged != null,
        { dragged ?: glide.value }, { dragged = it }, { dragged?.let { player.seekTo((it * length).toLong()) }; dragged = null },
    )
}

@Composable
internal fun Position(now: NowPlaying, song: Song, dragged: MutableState<Float?> = rememberDragged(song)) {
    val at = rememberSeek(now, song, dragged); val shown = at.ms; val length = at.length
    val ink = if (at.held) playerInk else Soft
    Line(at.part, "Position", time(shown), enabled = length > 0, wave = now.playing, glide = at.glide, onDone = at.done, onChange = at.drag)
    Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(time(shown), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = ink)
        val style = LocalPlayerStyle.current
        remember(song, length, now.sound) { FileSound.of(song, length, now.sound) }?.let { SoundBadge(it) }
        Text(if (length <= 0) "" else if (style == PlayerStyle.SPOTIFY) time(length) else "-" + time(length - shown), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

/** What's left to say when the seek bar is around the cover. As tall as [Position], so nothing jumps when that takes its place. */
@Composable
private fun Times(now: NowPlaying, song: Song, dragged: MutableState<Float?>) = Row(Modifier.fillMaxWidth().height(58.dp), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val at = rememberSeek(now, song, dragged)
    Text(time(at.ms) + if (at.length > 0) "  /  " + time(at.length) else "", style = MaterialTheme.typography.labelLarge, color = if (at.held) playerInk else Soft)
    remember(song, at.length, now.sound) { FileSound.of(song, at.length, now.sound) }?.let { SoundBadge(it) }
}

/** How good the file is. The better it is, the livelier the shape in front, which holds a wave in the cover's colour. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SoundBadge(sound: FileSound) {
    val light = accent(); val paper = playerPaper
    val shape = when { sound.hiRes -> MaterialShapes.SoftBurst; sound.lossless -> MaterialShapes.Cookie9Sided; sound.level == 2 -> MaterialShapes.Cookie4Sided; else -> MaterialShapes.Circle }.toShape()
    Row(
        Modifier.height(26.dp).background(Tint, CircleShape).clearAndSetSemantics { contentDescription = "Sound quality: ${sound.label}" }.padding(start = 4.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(19.dp).background(if (sound.lossless) light else light.copy(alpha = 0.3f), shape)) {
            val ink = if (sound.lossless) paper else light; val wide = 1.7.dp.toPx(); val step = 3.1.dp.toPx()
            // More of it moves in a better file.
            val bars = when (sound.level) { 3 -> WAVE_FULL; 2 -> WAVE_HALF; else -> WAVE_LOW }
            bars.forEachIndexed { i, h -> val tall = h * size.height; drawRoundRect(ink, Offset(center.x + (i - 1) * step - wide / 2, center.y - tall / 2), Size(wide, tall), CornerRadius(wide / 2)) }
        }
        Text(sound.label, style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp), color = lerp(light, playerInk, 0.4f), maxLines = 1)
    }
}
private val WAVE_FULL = floatArrayOf(0.3f, 0.52f, 0.36f)
private val WAVE_HALF = floatArrayOf(0.2f, 0.4f, 0.2f)
private val WAVE_LOW = floatArrayOf(0.12f, 0.26f, 0.12f)

/** One part of the split pill. The open one rounds off into a pill of its own. */
@Composable
private fun PillPart(icon: ImageVector, label: String, on: Boolean, first: Boolean, last: Boolean, modifier: Modifier, lit: Boolean, onClick: () -> Unit) {
    val inner by animateDpAsState(if (on) 24.dp else 6.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "inner")
    val fill by animateColorAsState(playerInk.copy(alpha = if (on) 0.9f else 0.08f), label = "fill")
    val ink = if (on) playerPaper else if (lit) accent() else playerInk
    val side = inner.coerceIn(0.dp, 24.dp)
    val left = if (first) 24.dp else side
    val right = if (last) 24.dp else side
    val shape = RoundedCornerShape(left, right, right, left)
    Row(
        modifier.height(48.dp).clip(shape).background(fill).toggleable(on, role = Role.Button) { onClick() }.padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = ink)
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** How loud music plays, on whichever device plays it. */
internal class Loudness(val level: Float, val set: (Float) -> Unit)

/** Null when it can't be changed. */
@Composable
internal fun rememberVolume(): Loudness? {
    val container = LocalAppContainer.current; val connect = container.connect
    if (rememberElsewhere() != null) return connect.level.collectAsStateWithLifecycle().value?.let { Loudness(it, connect::setLevel) }
    val volume = container.volume ?: return null
    return Loudness(volume.level.collectAsStateWithLifecycle().value, volume::set)
}

@Composable
private fun VolumeLine(modifier: Modifier) {
    val volume = rememberVolume() ?: return
    Row(modifier.fillMaxWidth().height(48.dp).then(if (LocalPlayerStyle.current == PlayerStyle.MB) Modifier.background(Tint, RoundedCornerShape(24.dp)).padding(horizontal = 18.dp) else Modifier), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, Modifier.size(20.dp), tint = Soft)
        Line(volume.level, "Volume", "${(volume.level * 100).roundToInt()}%", Modifier.weight(1f)) { volume.set(it) }
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(20.dp), tint = Soft)
    }
}
