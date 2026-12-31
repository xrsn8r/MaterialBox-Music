package app.materialbox.music.ui

import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat

/** How the full player looks. Everything outside it keeps the app's own look. */
internal val LocalPlayerStyle = staticCompositionLocalOf { PlayerStyle.MB }

/** The corners of the large cover, and of the small one beside lyrics and the queue. */
internal val PlayerStyle.corner: Dp get() = when (this) { PlayerStyle.SPOTIFY, PlayerStyle.APPLE -> 12.dp; PlayerStyle.TIDAL -> 0.dp; else -> 28.dp }
internal val PlayerStyle.smallCorner: Dp get() = when (this) { PlayerStyle.SPOTIFY -> 6.dp; PlayerStyle.TIDAL -> 0.dp; PlayerStyle.APPLE -> 8.dp; else -> 12.dp }
internal val PlayerStyle.side: Dp get() = when (this) { PlayerStyle.APPLE -> 28.dp; else -> 24.dp }
/** These have a bar at the top, and the song menu outside the title. */
internal val PlayerStyle.header get() = this == PlayerStyle.SPOTIFY || this == PlayerStyle.TIDAL

/** Whether a moving cover carries on behind the controls. The others have a background of their own. */
internal val PlayerStyle.mirrors get() = this == PlayerStyle.MB || this == PlayerStyle.APPLE

/** Whether a still cover has a shadow, as if it lies a little above the page. */
internal val PlayerStyle.lifted get() = this == PlayerStyle.APPLE

/** The cover's colour, dark enough for white text. */
internal fun solid(seed: Int): Color {
    val color = Color(seed)
    return (0..20).asSequence().map { lerp(color, Color.Black, it / 20f) }.first { it.luminance() <= 0.11f }
}

/** The cover's colour, halfway between light and dark, so both white and black text can be read on it. */
internal fun medium(seed: Int): Color {
    val color = Color(seed); val light = color.luminance() < 0.17f
    return (0..40).asSequence().map { lerp(color, if (light) Color.White else Color.Black, it / 40f) }.firstOrNull { it.luminance() in 0.15f..0.21f } ?: Color(0xFF747474)
}

@Composable
internal fun SolidBackdrop(seed: Int) {
    val color by animateColorAsState(remember(seed) { solid(seed) }, tween(600), label = "solid")
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to color, 1f to lerp(color, Night, 0.88f))) })
}

/** The bar above the cover, for the styles that have one. */
@Composable
internal fun PlayerHeader(song: Song, view: PlayerView, sheet: PlayerSheet, onView: (PlayerView) -> Unit, menu: @Composable () -> Unit) {
    val style = LocalPlayerStyle.current
    if (style == PlayerStyle.SPOTIFY) return Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ sheet.close() }) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player", Modifier.size(30.dp)) }
        Text(song.album.ifBlank { "Now playing" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        menu()
    }
    val elsewhere = rememberElsewhere()
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = style.side), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).disc().clickable(role = Role.Button) { sheet.close() }.semantics { contentDescription = "Close player" }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(26.dp)) }
        Spacer(Modifier.weight(1f))
        val open = view == PlayerView.LYRICS
        Box(
            Modifier.height(40.dp).then(if (open) Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.9f)) else Modifier.disc()).toggleable(open, role = Role.Button) { onView(PlayerView.LYRICS) }.padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Lyrics", style = MaterialTheme.typography.labelLarge, color = if (open) Night else Color.White) }
        ViewIcon(PlayerView.CONNECT, view == PlayerView.CONNECT, elsewhere != null, elsewhere?.name, disc = true) { onView(PlayerView.CONNECT) }
    }
}

/** Behind the round buttons of the Tidal style. */
internal val Disc = Color.White.copy(alpha = 0.16f)

@Composable
internal fun Modifier.disc() = if (glassPlayer) clearGlass() else clip(CircleShape).background(Disc)

/** What's on in the Spotify style. */
internal val Green = Color(0xFF1ED760)
@Composable
internal fun lit() = if (LocalPlayerStyle.current == PlayerStyle.SPOTIFY) Green else accent()

/** Previous, play and next, with shuffle and repeat beside them where that style has them. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Transport(now: NowPlaying) {
    val player = LocalAppContainer.current.player
    val style = LocalPlayerStyle.current
    val apple = style == PlayerStyle.APPLE
    val name = if (now.loading) "Loading" else if (now.playing) "Pause" else "Play"
    val glyph = if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp).height(84.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (apple) Arrangement.SpaceEvenly else Arrangement.SpaceBetween,
    ) {
        if (!apple) Glyph(Icons.Rounded.Shuffle, "Shuffle", 26.dp, on = now.shuffle, state = if (now.shuffle) "On" else "Off") { player.shuffle(!now.shuffle) }
        Glyph(if (apple) Icons.Rounded.FastRewind else Icons.Rounded.SkipPrevious, "Previous", if (apple) 52.dp else 42.dp) { player.previous() }
        val round = style == PlayerStyle.SPOTIFY
        Box(
            Modifier.size(if (round) 68.dp else 84.dp).clip(CircleShape).background(if (round) Color.White else Color.Transparent)
                .clickable(role = Role.Button) { player.toggle() }.semantics { contentDescription = name },
            contentAlignment = Alignment.Center,
        ) {
            val ink = if (round) Night else Color.White
            if (now.loading) LoadingIndicator(Modifier.size(44.dp), color = ink)
            else Icon(glyph, null, Modifier.size(if (round) 40.dp else if (apple) 72.dp else 64.dp), tint = ink)
        }
        Glyph(if (apple) Icons.Rounded.FastForward else Icons.Rounded.SkipNext, "Next", if (apple) 52.dp else 42.dp) { player.next() }
        if (!apple) Glyph(
            if (now.repeat == Repeat.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", 26.dp, on = now.repeat != Repeat.OFF,
            state = when (now.repeat) { Repeat.ONE -> "This song"; Repeat.ALL -> "The queue"; else -> "Off" },
        ) { player.repeat(Repeat.next(now.repeat)) }
    }
}

/** A bare icon. One that's on is coloured and has a dot under it, so the colour isn't all that tells. */
@Composable
private fun Glyph(icon: ImageVector, label: String, size: Dp, on: Boolean = false, state: String? = null, onClick: () -> Unit) = Box(
    Modifier.size(maxOf(48.dp, size + 8.dp)).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label; if (state != null) stateDescription = state },
    contentAlignment = Alignment.Center,
) {
    Icon(icon, null, Modifier.size(size), tint = if (on) lit() else if (state != null) Soft else Color.White)
    if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp).background(lit(), CircleShape))
}

/** Opens lyrics, the queue and Connect. [menu] is null where the menu and the bar at the top aren't there. */
@Composable
internal fun ViewRow(view: PlayerView, now: NowPlaying, menu: (@Composable () -> Unit)?, onView: (PlayerView) -> Unit) {
    val elsewhere = rememberElsewhere()
    @Composable fun part(p: PlayerView, disc: Boolean = false) = ViewIcon(p, view == p, p == PlayerView.CONNECT && elsewhere != null, elsewhere?.name, disc) { onView(p) }
    val style = LocalPlayerStyle.current
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), if (style == PlayerStyle.APPLE) Arrangement.SpaceEvenly else Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        when (style) {
            // One floating pill in the middle.
            PlayerStyle.MB -> {
                Spacer(Modifier.weight(1f))
                Row(Modifier.height(60.dp).then(if (glassPlayer) Modifier.clearGlass() else Modifier.background(Night.copy(alpha = 0.55f), CircleShape).border(1.dp, Color.White.copy(alpha = 0.13f), CircleShape)).padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    part(PlayerView.QUEUE); part(PlayerView.LYRICS); part(PlayerView.CONNECT); menu?.invoke()
                }
                Spacer(Modifier.weight(1f))
            }
            PlayerStyle.APPLE -> {
                part(PlayerView.LYRICS)
                part(PlayerView.CONNECT)
                Box {
                    part(PlayerView.QUEUE)
                    if (now.repeat != Repeat.OFF) Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(Color.White.copy(alpha = 0.25f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (now.repeat == Repeat.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, null, Modifier.size(12.dp))
                    }
                }
            }
            PlayerStyle.TIDAL -> {
                part(PlayerView.QUEUE, disc = true)
                if (menu == null) { part(PlayerView.LYRICS, disc = true); part(PlayerView.CONNECT, disc = true) }
                Spacer(Modifier.weight(1f))
                menu?.invoke()
            }
            else -> {
                part(PlayerView.CONNECT)
                if (elsewhere != null) Text(elsewhere.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = lit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                // Where there's a menu the page scrolls, down to a card with the lyrics.
                if (menu == null) part(PlayerView.LYRICS)
                part(PlayerView.QUEUE)
            }
        }
    }
}

@Composable
private fun ViewIcon(view: PlayerView, on: Boolean, lit: Boolean, device: String?, disc: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).toggleable(on, role = Role.Button) { onClick() }.semantics { contentDescription = view.label; if (lit && device != null) stateDescription = "Playing on $device" },
    contentAlignment = Alignment.Center,
) {
    val style = LocalPlayerStyle.current
    if (style == PlayerStyle.APPLE) Box(Modifier.size(42.dp).background(if (on) Color.White.copy(alpha = 0.9f) else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
        val icon = when (view) { PlayerView.LYRICS -> if (on) QuoteBubbleFull else QuoteBubble; PlayerView.CONNECT -> PlayElsewhere; else -> Icons.AutoMirrored.Rounded.FormatListBulleted }
        Icon(icon, null, Modifier.size(26.dp), tint = if (on) Night else if (lit) lit() else Color.White.copy(alpha = 0.8f))
    } else if (glassPlayer && style == PlayerStyle.TIDAL) Box(Modifier.size(40.dp).then(if (on) Modifier.background(Color.White.copy(alpha = 0.9f), CircleShape) else Modifier.clearGlass()), contentAlignment = Alignment.Center) {
        Icon(view.icon!!, null, Modifier.size(21.dp), tint = if (on) Night else if (lit) lit() else Color.White)
    } else Box(Modifier.size(if (disc) 40.dp else 36.dp).background(if (on) Color.White.copy(alpha = 0.9f) else if (disc) Disc else Color.Transparent, if (disc || style == PlayerStyle.MB) CircleShape else RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Icon(view.icon!!, null, Modifier.size(if (disc) 21.dp else 24.dp), tint = if (on) Night else if (lit) lit() else Color.White.copy(alpha = 0.85f))
    }
}

/** A small drawing of each style to choose from. */
@Composable
internal fun StylePicker(chosen: PlayerStyle?, onChoose: (PlayerStyle) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).selectableGroup()) {
    val scheme = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { PlayerStyle.entries.forEach { s ->
        val on = s == chosen
        Column(
            Modifier.weight(1f).widthIn(max = 108.dp).clip(MaterialTheme.shapes.medium).selectable(on, role = Role.RadioButton) { onChoose(s) }.padding(3.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(
                Modifier.widthIn(max = 102.dp).fillMaxWidth().aspectRatio(0.52f).border(if (on) 2.dp else 1.dp, if (on) scheme.primary else scheme.outlineVariant, RoundedCornerShape(14.dp)).padding(if (on) 4.dp else 1.dp).clip(RoundedCornerShape(if (on) 10.dp else 13.dp)),
            ) { sketch(s, scheme.primary) }
            Text(s.label, style = MaterialTheme.typography.labelMedium, color = if (on) scheme.primary else scheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2)
        }
    } }
}

private fun DrawScope.sketch(style: PlayerStyle, seed: Color) {
    val w = size.width; val h = size.height
    val tone = lerp(seed, Color.Black, 0.5f)
    val white = Color.White; val soft = white.copy(alpha = 0.35f); val tile = white.copy(alpha = 0.18f)
    fun box(x: Float, y: Float, bw: Float, bh: Float, color: Color, corner: Float = bh / 2) = drawRoundRect(color, Offset(x * w, y * h), Size(bw * w, bh * h), CornerRadius(corner * if (corner == bh / 2) h else w))
    fun dot(x: Float, y: Float, r: Float, color: Color) = drawCircle(color, r * w, Offset(x * w, y * h))
    drawRect(Night)
    when (style) {
        PlayerStyle.SPOTIFY -> drawRect(Brush.verticalGradient(listOf(tone, lerp(tone, Night, 0.8f))))
        PlayerStyle.TIDAL -> drawRect(lerp(tone, Night, 0.6f))
        PlayerStyle.APPLE -> drawRect(Brush.verticalGradient(listOf(lerp(seed, Night, 0.35f), lerp(tone, Night, 0.3f))))
        else -> drawRect(Brush.verticalGradient(listOf(seed, tone, Night)))
    }
    val edge = when (style) { PlayerStyle.TIDAL -> 0.06f; PlayerStyle.APPLE -> 0.11f; else -> 0.08f }
    val wide = 1 - edge * 2
    val art = listOf(lerp(seed, white, 0.35f), seed)
    if (style.fills) drawRect(Brush.verticalGradient(0f to art[0], 0.75f to seed, 1f to Color.Transparent, endY = 0.6f * h), size = Size(w, 0.6f * h))
    else drawRoundRect(Brush.linearGradient(art), Offset(edge * w, (if (style.header) 0.13f else 0.09f) * h), Size(wide * w, wide * w), CornerRadius(w * if (style == PlayerStyle.TIDAL) 0f else 0.05f))
    when (style) {
        PlayerStyle.SPOTIFY -> { dot(0.13f, 0.06f, 0.025f, soft); box(0.33f, 0.052f, 0.34f, 0.016f, soft); dot(0.87f, 0.06f, 0.025f, soft) }
        PlayerStyle.TIDAL -> { dot(0.12f, 0.065f, 0.055f, tile); box(0.56f, 0.043f, 0.2f, 0.044f, tile); dot(0.87f, 0.065f, 0.055f, tile) }
        else -> box(0.41f, 0.035f, 0.18f, 0.012f, white.copy(alpha = 0.5f))
    }
    box(edge, 0.61f, 0.5f, 0.022f, white); box(edge, 0.645f, 0.32f, 0.015f, soft)
    val line = if (style == PlayerStyle.APPLE) 0.02f else 0.01f
    box(edge, 0.705f - line / 2, wide, line, soft); box(edge, 0.705f - line / 2, wide * 0.4f, line, white)
    if (style == PlayerStyle.SPOTIFY) dot(edge + wide * 0.4f, 0.705f, 0.025f, white)
    if (style == PlayerStyle.MB) {
        box(edge + wide * 0.4f, 0.69f, 0.018f, 0.03f, white)
        dot(0.2f, 0.805f, 0.085f, tile); box(0.33f, 0.761f, 0.34f, 0.088f, white); dot(0.8f, 0.805f, 0.085f, tile)
        box(0.18f, 0.9f, 0.64f, 0.058f, tile)
    } else {
        dot(0.5f, 0.805f, if (style == PlayerStyle.SPOTIFY) 0.095f else 0.06f, white)
        dot(0.29f, 0.805f, 0.04f, white); dot(0.71f, 0.805f, 0.04f, white)
        if (style.header) { dot(edge + 0.03f, 0.805f, 0.025f, if (style == PlayerStyle.SPOTIFY) Green else soft); dot(1 - edge - 0.03f, 0.805f, 0.025f, soft) }
        when (style) {
            PlayerStyle.TIDAL -> { dot(0.12f, 0.925f, 0.055f, tile); box(0.7f, 0.903f, 0.24f, 0.044f, tile) }
            PlayerStyle.APPLE -> { box(edge, 0.875f, wide, 0.014f, soft); for (x in listOf(0.22f, 0.5f, 0.78f)) dot(x, 0.94f, 0.03f, soft) }
            else -> { dot(0.12f, 0.885f, 0.028f, soft); dot(0.88f, 0.885f, 0.028f, soft); box(edge * 0.6f, 0.94f, 1 - edge * 1.2f, 0.2f, seed, 0.05f) }
        }
    }
}
