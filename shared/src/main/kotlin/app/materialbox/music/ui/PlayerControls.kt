package app.materialbox.music.ui

import app.materialbox.common.LocalPowerSave
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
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
internal fun Controls(now: NowPlaying, song: Song, view: PlayerView, modifier: Modifier = Modifier, volume: Boolean = true, menu: (@Composable () -> Unit)? = null, onView: (PlayerView) -> Unit) {
    val style = LocalPlayerStyle.current
    fun turn(to: PlayerView) = onView(if (view == to) PlayerView.COVER else to)
    Column(modifier.fillMaxWidth()) {
        Position(now, song)
        if (style == PlayerStyle.MB) MainButtons(now) else Transport(now)
        // A phone has buttons for its own.
        if (volume && (style == PlayerStyle.APPLE || !isPhone || rememberElsewhere() != null)) VolumeLine(Modifier.padding(bottom = 10.dp))
        ViewRow(view, now, menu) { turn(it) }
    }
}

/** A wide bright pill between two circles. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MainButtons(now: NowPlaying) = Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp).height(76.dp), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
    val player = LocalAppContainer.current.player
    Press("Previous", Tint, 76.dp, { player.previous() }) { Icon(Icons.Rounded.SkipPrevious, null, Modifier.size(32.dp)) }
    // Narrower while nothing plays.
    val wide by animateDpAsState(if (now.playing || now.loading) 128.dp else 104.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "wide")
    Press(if (now.loading) "Loading" else if (now.playing) "Pause" else "Play", Color.White, wide, { player.toggle() }) {
        if (now.loading) LoadingIndicator(Modifier.size(44.dp), color = Night)
        else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(40.dp), tint = Night)
    }
    Press("Next", Tint, 76.dp, { player.next() }) { Icon(Icons.Rounded.SkipNext, null, Modifier.size(32.dp)) }
}

private val Tint = Color.White.copy(alpha = 0.13f)

/** Nearly white, with a hint of the cover's colour. */
@Composable
internal fun accent() = lerp(MaterialTheme.colorScheme.primary, Color.White, 0.55f)

@Composable
private fun Press(label: String, fill: Color, width: Dp, onClick: () -> Unit, content: @Composable () -> Unit) = Box(
    Modifier.fillMaxHeight().width(width).clip(CircleShape).background(fill).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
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
    val capsule = style == PlayerStyle.APPLE
    val thick = (if (capsule) 7f + 5f * held else if (style == PlayerStyle.TIDAL) 3f else 4f).coerceAtLeast(1f).dp.toPx()
    val y = (size.height - thick) / 2; val x = value * size.width
    val round = CornerRadius(thick / 2)
    drawRoundRect(ink.copy(alpha = 0.28f), Offset(0f, y), Size(size.width, thick), round)
    // A capsule fills with a straight edge, inside its round ends.
    if (capsule) clipPath(Path().apply { addRoundRect(RoundRect(0f, y, size.width, y + thick, round)) }) { drawRect(ink.copy(alpha = 0.85f), Offset(0f, y), Size(x, thick)) }
    else drawRoundRect(ink, Offset(0f, y), Size(x, thick), round)
    val dot = when (style) { PlayerStyle.SPOTIFY -> 6f + 2f * held; PlayerStyle.TIDAL -> 7f * held; else -> 0f }.dp.toPx()
    if (dot > 0f) drawCircle(ink, dot, Offset(x.coerceIn(dot, (size.width - dot).coerceAtLeast(dot)), size.height / 2))
}

/** Where the song is, or where the finger holds it. It only goes there once it's let go. */
internal class Seek(val ms: Long, val length: Long, val part: Float, val held: Boolean, /** Like [part], but without steps. For drawing. */ val glide: () -> Float, val drag: (Float) -> Unit, val done: () -> Unit)

@Composable
internal fun rememberSeek(now: NowPlaying, song: Song): Seek {
    val player = LocalAppContainer.current.player
    val at = rememberPosition(now)
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    val glide = rememberGlide(now, length)
    var dragged by remember(song.id) { mutableStateOf<Float?>(null) }
    return Seek(
        dragged?.let { (it * length).toLong() } ?: if (length > 0) at.coerceAtMost(length) else at, length,
        dragged ?: if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f, dragged != null,
        { dragged ?: glide.value }, { dragged = it }, { dragged?.let { player.seekTo((it * length).toLong()) }; dragged = null },
    )
}

@Composable
private fun Position(now: NowPlaying, song: Song) {
    val at = rememberSeek(now, song); val shown = at.ms; val length = at.length
    val ink = if (at.held) Color.White else Soft
    Line(at.part, "Position", time(shown), enabled = length > 0, wave = now.playing, glide = at.glide, onDone = at.done, onChange = at.drag)
    Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(time(shown), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = ink)
        val style = LocalPlayerStyle.current
        remember(song, length, now.sound) { FileSound.of(song, length, now.sound) }?.let { SoundBadge(it) }
        Text(if (length <= 0) "" else if (style == PlayerStyle.SPOTIFY) time(length) else "-" + time(length - shown), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

/** How good the file is. The better it is, the livelier the shape in front, which holds a wave in the cover's colour. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SoundBadge(sound: FileSound) {
    val light = accent(); val paper = Night
    val shape = when { sound.hiRes -> MaterialShapes.SoftBurst; sound.lossless -> MaterialShapes.Cookie9Sided; sound.level == 2 -> MaterialShapes.Cookie4Sided; else -> MaterialShapes.Circle }.toShape()
    Row(
        Modifier.height(26.dp).background(if (LocalPlayerStyle.current == PlayerStyle.APPLE) Color.Transparent else Tint, CircleShape).clearAndSetSemantics { contentDescription = "Sound quality: ${sound.label}" }.padding(start = 4.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(19.dp).background(if (sound.lossless) light else light.copy(alpha = 0.3f), shape)) {
            val ink = if (sound.lossless) paper else light; val wide = 1.7.dp.toPx(); val step = 3.1.dp.toPx()
            // More of it moves in a better file.
            val bars = when (sound.level) { 3 -> WAVE_FULL; 2 -> WAVE_HALF; else -> WAVE_LOW }
            bars.forEachIndexed { i, h -> val tall = h * size.height; drawRoundRect(ink, Offset(center.x + (i - 1) * step - wide / 2, center.y - tall / 2), Size(wide, tall), CornerRadius(wide / 2)) }
        }
        Text(sound.label, style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp), color = lerp(light, Color.White, 0.4f), maxLines = 1)
    }
}
private val WAVE_FULL = floatArrayOf(0.3f, 0.52f, 0.36f)
private val WAVE_HALF = floatArrayOf(0.2f, 0.4f, 0.2f)
private val WAVE_LOW = floatArrayOf(0.12f, 0.26f, 0.12f)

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
    Row(modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, Modifier.size(20.dp), tint = Soft)
        Line(volume.level, "Volume", "${(volume.level * 100).roundToInt()}%", Modifier.weight(1f)) { volume.set(it) }
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(20.dp), tint = Soft)
    }
}
