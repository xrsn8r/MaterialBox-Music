package app.materialbox.music.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.dropShadow
import app.materialbox.common.sheetBackdrop
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying

/** What fills the player page above the controls. Those with an icon are parts of the pill at the bottom. */
enum class PlayerView(val label: String, val icon: ImageVector?) {
    COVER("Cover", null), LYRICS("Lyrics", Icons.Rounded.Lyrics), QUEUE("Queue", Icons.AutoMirrored.Rounded.QueueMusic), CONNECT("Connect", Icons.Rounded.Devices)
}

/** The full player: the cover's own colours behind everything. */
@Composable
fun NowPlayingPage(now: NowPlaying, song: Song, sheet: PlayerSheet, height: Float, actions: Actions) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val album = state.album(song.albumId)
    val cover = rememberCover(album, song)
    var view by rememberSaveable { mutableStateOf(PlayerView.COVER) }
    LaunchedEffect(sheet.asked) { sheet.asked?.let { view = it; sheet.asked = null } }
    var finding by remember(song.id) { mutableStateOf(false) }
    var sleep by remember { mutableStateOf(false) }
    var equalizer by remember { mutableStateOf(false) }
    OnBackSwipe(sheet.shown, { sheet.open.snapTo(1f - it * 0.25f) }, onCancel = { sheet.open() }) { sheet.close() }
    OnBack(sheet.shown && view != PlayerView.COVER) { view = PlayerView.COVER }
    val prefs by LocalAppContainer.current.settings.prefs.collectAsStateWithLifecycle()
    val style = prefs?.playerStyle?.takeIf { isPhone } ?: PlayerStyle.MB
    val seed = rememberArtworkSeed(cover) ?: 0xFF606070.toInt()
    PlayerTheme(style, seed) {
        if (sleep) SleepSheet { sleep = false }
        if (equalizer) EqualizerSheet { equalizer = false }
        if (finding) FindLyricsSheet(song, now.durationMs.takeIf { it > 0 } ?: song.durationMs) { finding = false }
        BoxWithConstraints(
            // It covers the app, so taps must not reach what's underneath.
            Modifier.fillMaxSize().graphicsLayer { translationY = (1f - sheet.open.value) * size.height }.then(if (LocalLiquidGlass.current) Modifier else Modifier.sheetBackdrop(1f, always = true)).pointerInput(Unit) {}.dragsSheet(sheet, height),
        ) {
            val wide = maxWidth > maxHeight
            var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
            val glow = remember { ClipGlow() }
            val back = @Composable { Box(Modifier.fillMaxSize()) { when (style) { PlayerStyle.SPOTIFY -> SolidBackdrop(seed); PlayerStyle.TIDAL -> BlobBackdrop(cover, seed, now.playing && sheet.shown); else -> Backdrop(cover, glow, now.playing && sheet.shown, even = style == PlayerStyle.APPLE) } } }
            LiquidUnder(Modifier.fillMaxSize(), back, clear = true) {
            val frame = Modifier.fillMaxSize().belowStatusBar().navigationBarsPadding()
            val title: @Composable (Modifier, Boolean, Song) -> Unit = { m, large, of -> SongTitle(now, of, state.album(of.albumId), sheet, actions, large, wide, { finding = true }, { sleep = true }, { equalizer = true }, m) }
            val swipe = rememberSongSwipe(song)
            val body: @Composable (Modifier) -> Unit = { m -> Body(view, now, song, { finding = true }, m) }
            val menu: @Composable () -> Unit = { SongMenu(now, song, album, sheet, actions, { finding = true }, { sleep = true }, { equalizer = true }, disc = false) }
            if (wide) Row(frame.wrapContentWidth().widthIn(max = 1280.dp).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                // There's no room for both, so lyrics and the queue take the cover's place.
                Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { swipe.width = it.width.toFloat() }.clipToBounds().changesSongs(swipe, now, view == PlayerView.COVER), contentAlignment = Alignment.Center) {
                    if (view == PlayerView.COVER) swipe.places.forEach { p ->
                        key(p.key) { MovingCover(state.album(p.song.albumId), Modifier.graphicsLayer { translationX = swipe.offset(p); alpha = swipe.near(p) }.sizeIn(maxWidth = 620.dp, maxHeight = 620.dp), if (style == PlayerStyle.MB) MaterialTheme.shapes.large else RoundedCornerShape(style.corner), p.song, now.playing) }
                    } else body(Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Grabber(sheet); SleepLine(Modifier.padding(start = 12.dp)) { sleep = true } }
                    Spacer(Modifier.weight(1f))
                    title(Modifier.padding(bottom = 16.dp), true, song)
                    Controls(now, song, view, volume = this@BoxWithConstraints.maxHeight >= 480.dp) { view = it }
                    // Next to the middle of the cover, where there's room for that.
                    Spacer(Modifier.weight(1f))
                }
            } else {
            // The Spotify style has a card with the lyrics below everything else, of which the top can be seen.
            val scrolls = style == PlayerStyle.SPOTIFY
            val answer = if (scrolls && sheet.shown) rememberLyrics(now, song, rememberArtist(song)) else null
            val words = answer?.getOrNull()?.lyrics?.takeIf { !it.instrumental }
            // The card stays while the next song's words are looked up, so the page doesn't jump.
            var card by remember { mutableStateOf(false) }
            LaunchedEffect(answer) { if (answer != null) card = words != null }
            val peek by animateFloatAsState(if (scrolls && card && view == PlayerView.COVER) 1f else 0f, spring(stiffness = Spring.StiffnessMediumLow), label = "peek")
            val scroll = rememberScrollState()
            LaunchedEffect(view, song.id) { if (view != PlayerView.COVER) scroll.scrollTo(0) else scroll.animateScrollTo(0) }
            val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val room = this@BoxWithConstraints.maxHeight
            Column(if (scrolls) Modifier.fillMaxSize().pullsSheet(sheet, height) { view == PlayerView.COVER }.verticalScroll(scroll, enabled = view == PlayerView.COVER) else Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().height(room - (inset + 44.dp) * peek).onPlaced { page = it }.belowStatusBar().padding(bottom = lerp(inset + 24.dp, 12.dp, peek))) {
                // Above the cover, which can reach up behind them.
                Box(Modifier.zIndex(1f)) {
                    if (style.header) PlayerHeader(song, view, sheet, { view = if (view == it) PlayerView.COVER else it }, menu) else Grabber(sheet)
                }
                SleepLine(Modifier.align(Alignment.CenterHorizontally).zIndex(1f).then(if (style.fills && view == PlayerView.COVER) Modifier.background(Night.copy(alpha = 0.7f), CircleShape) else Modifier)) { sleep = true }
                Stage(now, song, swipe, state, { page }, glow, view, { view = PlayerView.COVER }, title, body, if (style != PlayerStyle.MB) null else ({ m -> LyricsOnOneLine(now, song, sheet.shown, m) { view = PlayerView.LYRICS } }), Modifier.weight(1f).fillMaxWidth())
                Controls(now, song, view, Modifier.padding(horizontal = style.side), menu = {
                    if (style != PlayerStyle.TIDAL) menu() else Row(Modifier.height(40.dp).then(if (LocalLiquidGlass.current) Modifier else Modifier.background(Disc, CircleShape)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Round(Icons.Rounded.GraphicEq, "Equalizer") { equalizer = true }
                        menu()
                    }
                }) { view = it }
            }
            if (peek > 0f) LyricsCard(now, words, seed, Modifier.padding(start = 16.dp, end = 16.dp, bottom = inset + 24.dp).graphicsLayer { alpha = peek }) { view = PlayerView.LYRICS }
            }
            }
            }
        }
    }
}

/** The blurred cover, darker towards the bottom. */
@Composable
private fun Backdrop(cover: String?, glow: ClipGlow, playing: Boolean, /** Hardly any darker at the bottom, and its colours drift. */ even: Boolean) = Box(Modifier.fillMaxSize().background(Night)) {
    Dissolve(rememberSoftArt(cover), FADE_MS, Modifier.fillMaxSize()) { art, alpha ->
        val shade = remember(art) { shade(art) }
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }.background(Night)) {
            if (even) DriftingArt(art, playing, Modifier.graphicsLayer { this.alpha = 1f - shade }, Vivid)
            else Image(art, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = 1f - shade }, contentScale = ContentScale.Crop, colorFilter = Vivid)
        }
    }
    val amount = glow.amount()
    glow.Light(amount)
    Box(Modifier.fillMaxSize().drawBehind {
        // The cover melts into its own colours, and those into black.
        drawRect(Brush.verticalGradient(0f to Night.copy(alpha = 0.1f), 0.5f to Night.copy(alpha = 0.22f), 1f to if (even) Night.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.9f)), alpha = 1f - 0.4f * amount.value)
    })
}

/** How long one cover's colours take to become the next one's. */
private const val FADE_MS = 600

internal val Night = Color(0xFF0E0E11)

internal val Vivid = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.35f) })

/** How much a picture has to be darkened for white text on it. */
internal fun shade(art: ImageBitmap): Float {
    val map = art.toPixelMap()
    val luma = FloatArray(map.width * map.height) { i -> map[i % map.width, i / map.width].let { 0.299f * it.red + 0.587f * it.green + 0.114f * it.blue } }
    luma.sort()
    return shadeFor(luma[(luma.size * 9) / 10])
}

/** How much to darken a picture whose bright parts are this bright (0 to 1). */
internal fun shadeFor(bright: Float) = (1f - 0.32f / bright.coerceAtLeast(0.01f)).coerceIn(0.45f, 0.78f)

@Composable
private fun Grabber(sheet: PlayerSheet) = if (!isPhone) Round(Icons.Rounded.KeyboardArrowDown, "Close player") { sheet.close() } else Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
    Box(Modifier.size(width = 96.dp, height = 28.dp).clip(CircleShape).clickable(onClickLabel = "Close") { sheet.close() }.semantics { contentDescription = "Close player" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 40.dp, height = 5.dp).background(Color.White.copy(alpha = 0.55f), CircleShape))
    }
}

/** Says when the music stops, while the sleep timer is on. */
@Composable
private fun SleepLine(modifier: Modifier, onClick: () -> Unit) {
    val text = rememberSleep()
    // Still there while it leaves.
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    AnimatedVisibility(text != null, modifier, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut(), label = "sleep") {
        Row(Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Bedtime, null, Modifier.size(16.dp), tint = Soft)
            Text(last, style = MaterialTheme.typography.labelLarge, color = Soft)
        }
    }
}

/**
 * The cover and the title, in the places the style has for them. The cover shrinks into the corner when lyrics or
 * the queue take its place. One that moves fills the top of the page, from edge to edge, and fades out towards the title.
 */
@Composable
private fun Stage(
    now: NowPlaying, song: Song, swipe: SongSwipe, library: LibraryState, page: () -> LayoutCoordinates?, glow: ClipGlow, view: PlayerView, onCover: () -> Unit,
    title: @Composable (Modifier, Boolean, Song) -> Unit, body: @Composable (Modifier) -> Unit, /** What's right above the title. */ words: (@Composable (Modifier) -> Unit)?, modifier: Modifier,
) {
    // How far down the page this starts: a moving cover begins at the very top, behind the clock.
    var above by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(modifier.onGloballyPositioned { me -> page()?.takeIf { it.isAttached }?.let { above = it.localPositionOf(me).y } }.onSizeChanged { swipe.width = it.width.toFloat() }.changesSongs(swipe, now, view == PlayerView.COVER)) {
    val aside by animateFloatAsState(if (view == PlayerView.COVER) 0f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "aside")
    val style = LocalPlayerStyle.current
    val side = style.side
    val apart by remember { derivedStateOf { aside > 0.5f } }
    val density = LocalDensity.current
    val across = maxWidth
    val room = (maxHeight - TitleHeight - 16.dp).coerceAtLeast(SmallCover)
    // The title stands on where it melts away.
    val tall = (with(density) { above.toDp() } + maxHeight - if (style == PlayerStyle.APPLE) 40.dp else 0.dp).coerceIn(maxWidth, maxWidth * 1.6f)
    // These fill the top of the page with every cover, moving or not.
    val always = style.fills
    val big = (if (always) tall else min(min(maxWidth - side * 2, room), 520.dp)).coerceAtLeast(SmallCover)
    val left = (maxWidth - big) / 2
    // A little above the middle, closer to the edge than to the title.
    val top = (maxHeight - TitleHeight - big) * 0.42f
    // While the music is paused, the cover rests a little further away.
    val rest by animateFloatAsState(if (style == PlayerStyle.APPLE && !now.playing && !now.loading) 0.24f else 0f, spring(0.8f, Spring.StiffnessLow), label = "rest")
    if (apart) body(Modifier.padding(top = SmallCover + 12.dp).fillMaxSize().graphicsLayer { alpha = (aside * 2 - 1).coerceIn(0f, 1f) })
    if (apart) title(Modifier.padding(start = side + SmallCover + 14.dp, end = side).height(SmallCover).graphicsLayer { alpha = (aside * 2 - 1).coerceIn(0f, 1f) }, false, song)
    else title(Modifier.align(Alignment.BottomCenter).zIndex(1f).padding(horizontal = side).height(TitleHeight).graphicsLayer { alpha = (1 - aside * 2).coerceIn(0f, 1f) }, true, song)
    if (words != null && !apart) words(Modifier.align(Alignment.BottomCenter).zIndex(1f).padding(start = side, end = side, bottom = TitleHeight).graphicsLayer { alpha = (1 - aside * 2).coerceIn(0f, 1f) })
    DisposableEffect(glow) { onDispose { glow.follow(null) } }
    Box(Modifier.fillMaxSize().seenThroughGlass()) { swipe.places.forEach { place -> key(place.key) {
        val album = library.album(place.song.albumId); val picture = rememberCover(album, place.song)
        // The next cover fades in over the last one, inside the same frame. One that was swiped in is there already.
        val shown = remember(picture, album?.id) { album to place.song }
        val here = place.song.id == song.id
        val clip = rememberClip(album, place.song, tall = true, wanted = here)
        var broken by remember(clip) { mutableStateOf(false) }
        var started by remember(clip) { mutableStateOf(false) }
        // It keeps playing while it's swiped away.
        var used by remember(clip) { mutableStateOf(false) }
        if (here && !used) used = true
        val follows = clip.takeIf { style.mirrors && here && !broken && view == PlayerView.COVER }
        if (here) LaunchedEffect(follows) { glow.follow(follows) }
        val full by animateFloatAsState(if ((always || clip != null && !broken) && view == PlayerView.COVER) 1f else 0f, spring(stiffness = Spring.StiffnessLow), label = "full")
        val moving by animateFloatAsState(if (started) 1f else 0f, tween(CLIP_FADE_MS), label = "clip")
        // It lies on the page, a little above it.
        if (style.lifted) Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(big).graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            val whole = lerp(1f, SmallCover / big, aside); val less = rest * (1f - aside).coerceIn(0f, 1f); val scale = whole * (1f - less); val inwards = big.toPx() * whole * less / 2
            scaleX = scale; scaleY = scale
            translationX = lerp(left.toPx(), side.toPx(), aside) + swipe.offset(place) + inwards; translationY = lerp(top.toPx(), 0f, aside) + inwards
            // One that moves has no edges to lift. In the corner there's no room for it.
            alpha = ((1f - full) * (1f - aside * 0.6f)).coerceIn(0f, 1f)
        }.dropShadow(RoundedCornerShape(style.corner.value.coerceAtLeast(0f).dp)) { radius = 30.dp.toPx(); offset = Offset(0f, 12.dp.toPx()); color = Color.Black; alpha = 0.42f })
        Dissolve(
            shown, FADE_MS,
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(big).graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                val f = full.coerceIn(0f, 1f)
                val less = rest * (1f - aside).coerceIn(0f, 1f) * (1f - f); val whole = lerp(lerp(1f, SmallCover / big, aside), tall / big, f)
                val scale = whole * (1f - less); val inwards = big.toPx() * whole * less / 2
                alpha = 1f - (moving * f * 2 - 1).coerceIn(0f, 1f)
                scaleX = scale; scaleY = scale
                translationX = lerp(lerp(left.toPx(), side.toPx(), aside), (across - tall).toPx() / 2, f) + swipe.offset(place) + inwards
                translationY = lerp(lerp(top.toPx(), 0f, aside), -above, f) + inwards
                // The corners are scaled down with it, so they start out larger.
                shape = Middle((tall - across).toPx() / 2 * f / scale, lerp(lerp(style.corner.value, style.smallCorner.value, aside).coerceAtLeast(0f), 0f, f).dp.toPx() / scale)
                this.clip = true
                if (f > 0f) compositingStrategy = CompositingStrategy.Offscreen
            }.drawWithContent { drawContent(); fadeOut(full.coerceIn(0f, 1f)) }.then(if (apart) Modifier.clickable(onClickLabel = "Show the cover", onClick = onCover) else Modifier),
        ) { (of, one), alpha ->
            Cover(of, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }, RectangleShape, one)
        }
        if (clip != null && used && !broken && full > 0f) LocalClipPlayer.current(
            clip, now.playing,
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).graphicsLayer {
                translationX = swipe.offset(place); translationY = -above
                alpha = (moving * full).coerceIn(0.01f, 1f)
                this.clip = true
                compositingStrategy = CompositingStrategy.Offscreen
            }.drawWithContent { drawContent(); fadeOut(1f) }.size(across, tall),
            if (!style.mirrors) null else { picture -> page()?.takeIf { it.isAttached }?.size?.let { p -> glow.take(clip, picture, with(density) { tall.toPx() } / p.height, p.height / p.width.toFloat()) } },
        ) { if (it) started = true else broken = true }
    } } }
    }
}

/** The middle of a cover, without [sides] of that width. */
private data class Middle(private val sides: Float, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(sides, 0f, size.width - sides, size.height, CornerRadius(corner)))
}

/** Dark enough at the top for the clock, and gone at the bottom, where the title begins. [much] is 0 for a cover in its frame. */
private fun DrawScope.fadeOut(much: Float) {
    if (much <= 0f) return
    drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f * much), 0.2f to Color.Transparent))
    fun keep(a: Float) = Color.Black.copy(alpha = 1f - (1f - a) * much)
    drawRect(Brush.verticalGradient(0.52f to Color.Black, 0.66f to keep(0.82f), 0.8f to keep(0.38f), 0.92f to keep(0.08f), 1f to keep(0f)), blendMode = BlendMode.DstIn)
}

private val TitleHeight = 88.dp

private val SmallCover = 64.dp
