package app.materialbox.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.player.Equalizer
import app.materialbox.music.player.Filter
import app.materialbox.music.player.Preset
import kotlin.math.abs
import kotlin.math.roundToInt

/** "More bass", "Your own", or "Off". */
internal fun Equalizer.label() = if (!on) "Off" else preset?.label ?: "Your own"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EqualizerSheet(onDismiss: () -> Unit) = GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { EqualizerControls() }

@Composable
internal fun EqualizerControls() {
    val container = LocalAppContainer.current
    val sound = container.sound
    val now by sound.equalizer.collectAsStateWithLifecycle()
    val elsewhere = container.connect.state.collectAsStateWithLifecycle().value.elsewhere
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().toggleable(now.on, role = Role.Switch) { sound.set(now.copy(on = it)) }.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text("Equalizer", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (elsewhere != null) "The music plays on ${elsewhere.name}. This is for this $thisDevice, which keeps its own" else "Each of your devices keeps its own",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(now.on, null)
        }
        Curve(now, Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) { band, gain -> sound.set(sound.equalizer.value.with(band, gain)) }
        val chosen = now.preset.takeIf { now.on }
        val presets = @Composable { Preset.entries.forEach { p -> FilterChip(p == chosen, { sound.set(Equalizer(true, p.gains)) }, { Text(p.label) }, shape = CircleShape) } }
        // A mouse can't push a row sideways.
        if (isPhone) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { presets() }
        else FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { presets() }
    }
}

private fun hertz(hz: Int) = if (hz < 1000) "$hz" else if (hz % 1000 == 0) "${hz / 1000}k" else "${hz / 1000}.${hz % 1000 / 100}k"
/** "+3.5", with a real minus sign. */
private fun decibel(gain: Float) = (gain * 2).roundToInt().let { n -> (if (n > 0) "+" else if (n < 0) "\u2212" else "") + abs(n) / 2 + if (n % 2 != 0) ".5" else "" }

/** What the equalizer really does to the sound, with a handle for each band. */
@Composable
private fun Curve(now: Equalizer, modifier: Modifier, onChange: (Int, Float) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The handles glide to a preset, but stay under the finger.
    var held by remember { mutableIntStateOf(-1) }
    val gains = remember { now.gains.map { Animatable(it) } }
    gains.forEachIndexed { i, g -> LaunchedEffect(now.gains[i]) { if (held == i) g.snapTo(now.gains[i]) else g.animateTo(now.gains[i]) } }
    val strength by animateFloatAsState(if (now.on) 1f else 0.35f, label = "strength")
    val shown = gains.map { it.value }
    val curve = remember(shown) { Filter.curve(Filter.of(Equalizer(true, shown)), POINTS) }
    val set by rememberUpdatedState(onChange); val latest by rememberUpdatedState(now)

    Column(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(208.dp)) {
            val room = 20.dp; val wide = maxWidth; val column = wide / Equalizer.BANDS.size
            Canvas(Modifier.fillMaxSize()) {
                val top = room.toPx(); val tall = size.height - 2 * top
                fun y(gain: Float) = top + tall * (Equalizer.MOST - gain) / (2 * Equalizer.MOST)
                Equalizer.BANDS.forEach { hz -> Filter.place(hz).let { x -> drawLine(colors.outlineVariant.copy(alpha = 0.4f), Offset(x * size.width, top), Offset(x * size.width, size.height - top), 1.dp.toPx()) } }
                drawLine(colors.outlineVariant, Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx())
                val line = Path(); curve.forEachIndexed { i, g -> val x = size.width * i / (POINTS - 1); if (i == 0) line.moveTo(x, y(g)) else line.lineTo(x, y(g)) }
                val area = Path().apply { addPath(line); lineTo(size.width, y(0f)); lineTo(0f, y(0f)); close() }
                drawPath(area, Brush.verticalGradient(0f to colors.primary.copy(alpha = 0.45f * strength), 0.5f to colors.primary.copy(alpha = 0.04f * strength), 1f to colors.primary.copy(alpha = 0.45f * strength), startY = top, endY = size.height - top))
                drawPath(line, colors.primary.copy(alpha = strength), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                shown.forEachIndexed { i, g ->
                    val at = Offset(Filter.place(Equalizer.BANDS[i]) * size.width, y(g))
                    val r = if (held == i) 11.dp.toPx() else 8.dp.toPx()
                    drawCircle(colors.surfaceContainerLow, r + 2.dp.toPx(), at); drawCircle(if (now.on) colors.primary else colors.outline, r, at)
                }
            }
            Equalizer.BANDS.forEachIndexed { i, hz ->
                val source = remember { MutableInteractionSource() }
                val hovered by source.collectIsHoveredAsState(); val focused by source.collectIsFocusedAsState()
                Box(
                    Modifier.offset(x = wide * Filter.place(hz) - column / 2).width(column).fillMaxHeight()
                        .semantics {
                            contentDescription = if (hz < 1000) "$hz hertz" else "${hertz(hz).dropLast(1)} kilohertz"; stateDescription = "${decibel(latest.gains[i])} decibels"
                            progressBarRangeInfo = ProgressBarRangeInfo(latest.gains[i], -Equalizer.MOST..Equalizer.MOST, 47)
                            setProgress { set(i, (it * 2).roundToInt() / 2f); true }
                        }
                        .onKeyEvent { e ->
                            val by = when (e.key) { Key.DirectionUp -> 0.5f; Key.DirectionDown -> -0.5f; else -> return@onKeyEvent false }
                            if (e.type == KeyEventType.KeyDown) set(i, latest.gains[i] + by); true
                        }
                        .hoverable(source).focusable(interactionSource = source)
                        .pointerInput(i) {
                            // It takes the finger from the sheet, which would otherwise be pulled down.
                            awaitEachGesture {
                                val down = awaitFirstDown(); down.consume(); held = i
                                var gain = latest.gains[i]; val step = 2 * Equalizer.MOST / (size.height - 2 * room.toPx())
                                try {
                                    while (true) {
                                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) { change.consume(); break }
                                        gain = (gain - change.positionChange().y * step).coerceIn(-Equalizer.MOST, Equalizer.MOST); change.consume()
                                        val snapped = (gain * 2).roundToInt() / 2f
                                        if (snapped != latest.gains[i]) set(i, snapped)
                                    }
                                } finally { held = -1 }
                            }
                        },
                ) {
                    if (held == i || hovered || focused) Text(
                        "${decibel(now.gains[i])} dB", Modifier.align(Alignment.TopCenter).offset(y = labelAt(now.gains[i], room.value, 208f).dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurface, maxLines = 1, softWrap = false,
                    )
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val column = maxWidth / Equalizer.BANDS.size
            Equalizer.BANDS.forEach { hz -> Text(hertz(hz), Modifier.offset(x = maxWidth * Filter.place(hz) - column / 2).width(column), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1) }
        }
    }
}

/** Above the handle, or below it when there's no room. */
private fun labelAt(gain: Float, room: Float, tall: Float): Float {
    val y = room + (tall - 2 * room) * (Equalizer.MOST - gain) / (2 * Equalizer.MOST)
    return if (y > 46f) y - 34f else y + 16f
}

private const val POINTS = 120
