package app.materialbox.music.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.AppContainer
import app.materialbox.music.data.Album
import app.materialbox.music.data.Endless
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.Song
import app.materialbox.music.data.sameTitle
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What fills the player page above the controls. Those with an icon are parts of the pill at the bottom. */
enum class PlayerView(val label: String, val icon: ImageVector?) {
    COVER("Cover", null), LYRICS("Lyrics", Icons.Rounded.Lyrics), QUEUE("Queue", Icons.AutoMirrored.Rounded.QueueMusic), CONNECT("Connect", Icons.Rounded.Devices)
}

/** Secondary text and quiet icons on the player, over the darkened cover. */
internal val Soft = Color.White.copy(alpha = 0.7f)

/** The full player: the cover's own colours behind everything, always dark so the text can always be white. */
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
    LightStatusIcons(sheet)
    val prefs by LocalAppContainer.current.settings.prefs.collectAsStateWithLifecycle()
    val style = prefs?.playerStyle?.takeIf { isPhone } ?: PlayerStyle.MB
    val seed = rememberArtworkSeed(cover) ?: 0xFF606070.toInt()
    CompositionLocalProvider(LocalDarkTheme provides true, LocalPureBlack provides false) {
        ArtworkTheme(seed) {
            if (sleep) SleepSheet { sleep = false }
            if (equalizer) EqualizerSheet { equalizer = false }
            if (finding) FindLyricsSheet(song, now.durationMs.takeIf { it > 0 } ?: song.durationMs) { finding = false }
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalPlayerStyle provides style) {
                BoxWithConstraints(
                    // It covers the app, so taps must not reach what's underneath.
                    Modifier.fillMaxSize().graphicsLayer { translationY = (1f - sheet.open.value) * size.height }.sheetBackdrop(1f, always = true).pointerInput(Unit) {}.dragsSheet(sheet, height),
                ) {
                    val wide = maxWidth > maxHeight
                    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    Box(Modifier.fillMaxSize()) { if (style.header) SolidBackdrop(seed) else Backdrop(cover) }
                    val frame = Modifier.fillMaxSize().belowStatusBar().navigationBarsPadding()
                    val title: @Composable (Modifier, Boolean) -> Unit = { m, large -> SongTitle(now, song, album, sheet, actions, large, wide, { finding = true }, { sleep = true }, { equalizer = true }, m) }
                    val swipe = rememberSongSwipe(song)
                    val body: @Composable (Modifier) -> Unit = { m -> Body(view, now, song, { finding = true }, m) }
                    val menu: @Composable () -> Unit = { SongMenu(now, song, album, sheet, actions, { finding = true }, { sleep = true }, { equalizer = true }) }
                    if (wide) Row(frame.wrapContentWidth().widthIn(max = 1280.dp).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                        // There's no room for both, so lyrics and the queue take the cover's place.
                        Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { swipe.width = it.width.toFloat() }.clipToBounds().changesSongs(swipe, now, view == PlayerView.COVER), contentAlignment = Alignment.Center) {
                            if (view == PlayerView.COVER) swipe.places.forEach { p ->
                                key(p.key) { WideCover(style.moves, state.album(p.song.albumId), Modifier.graphicsLayer { translationX = swipe.offset(p); alpha = swipe.near(p) }.sizeIn(maxWidth = 620.dp, maxHeight = 620.dp), if (style == PlayerStyle.MB) MaterialTheme.shapes.large else RoundedCornerShape(style.corner), p.song, now.playing) }
                            } else body(Modifier.fillMaxSize())
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Grabber(sheet); SleepLine(Modifier.padding(start = 12.dp)) { sleep = true } }
                            Spacer(Modifier.weight(1f))
                            title(Modifier.padding(bottom = 16.dp), true)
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
                    val room = maxHeight
                    Column(if (scrolls) Modifier.fillMaxSize().pullsSheet(sheet, height) { view == PlayerView.COVER }.verticalScroll(scroll, enabled = view == PlayerView.COVER) else Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().height(room - (inset + 72.dp) * peek).onPlaced { page = it }.belowStatusBar().padding(bottom = lerp(inset + 24.dp, 12.dp, peek))) {
                        // Above the cover, which can reach up behind them.
                        Box(Modifier.zIndex(1f)) {
                            if (style != PlayerStyle.SPOTIFY) Grabber(sheet)
                            if (style.header) Column(Modifier.padding(top = if (style == PlayerStyle.TIDAL) (if (isPhone) 28.dp else 48.dp) else 0.dp)) {
                                PlayerHeader(song, view, sheet, song.artist?.let { a -> { sheet.close(); actions.artist(state.artistOf(song) ?: a) } }, { view = if (view == it) PlayerView.COVER else it }, menu)
                            }
                        }
                        SleepLine(Modifier.align(Alignment.CenterHorizontally).zIndex(1f)) { sleep = true }
                        Stage(now, song, swipe, state, { page }, view, { view = PlayerView.COVER }, title, body, Modifier.weight(1f).fillMaxWidth())
                        Controls(now, song, view, Modifier.padding(horizontal = style.side), menu = {
                            Row(Modifier.height(40.dp).background(Disc, CircleShape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
}

@Composable
private fun WideCover(moves: Boolean, album: Album?, modifier: Modifier, shape: Shape, song: Song, playing: Boolean) =
    if (moves) MovingCover(album, modifier, shape, song, playing) else Cover(album, modifier.aspectRatio(1f), shape, song)

/** Almost black, with the blurred cover glowing in from the edges. */
@Composable
private fun Backdrop(cover: String?) = Box(Modifier.fillMaxSize().background(Night)) {
    Dissolve(rememberSoftArt(cover), FADE_MS, Modifier.fillMaxSize()) { art, alpha ->
        val shade = remember(art) { shade(art) }
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }.background(Night)) {
            Image(art, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = 1f - shade }, contentScale = ContentScale.Crop, colorFilter = Vivid)
        }
    }
    val style = LocalPlayerStyle.current
    Box(Modifier.fillMaxSize().drawBehind {
        when (style) {
            // The colours stay strong: they were darkened enough for white text already.
            PlayerStyle.APPLE -> return@drawBehind drawRect(Night.copy(alpha = 0.12f))
            else -> Unit
        }
        // Darkest behind the text and buttons in the middle.
        drawRect(Brush.radialGradient(0f to Night.copy(alpha = 0.8f), 0.55f to Night.copy(alpha = 0.6f), 1f to Night.copy(alpha = 0f), center = Offset(size.width / 2, size.height * 0.52f), radius = size.maxDimension * 0.6f))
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
        Box(Modifier.size(width = 40.dp, height = 5.dp).background(Color.White.copy(alpha = 0.4f), CircleShape))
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
 * One cover that shrinks into the corner when lyrics or the queue take its place. One that moves fills the
 * top of the page instead, from edge to edge, and fades out towards the title.
 */
@Composable
private fun Stage(
    now: NowPlaying, song: Song, swipe: SongSwipe, library: LibraryState, page: () -> LayoutCoordinates?, view: PlayerView, onCover: () -> Unit,
    title: @Composable (Modifier, Boolean) -> Unit, body: @Composable (Modifier) -> Unit, modifier: Modifier,
) {
    // How far down the page this starts: a moving cover begins at the very top, behind the clock.
    var above by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(modifier.onGloballyPositioned { me -> page()?.takeIf { it.isAttached }?.let { above = it.localPositionOf(me).y } }.onSizeChanged { swipe.width = it.width.toFloat() }.changesSongs(swipe, now, view == PlayerView.COVER)) {
    val aside by animateFloatAsState(if (view == PlayerView.COVER) 0f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "aside")
    // It leans back while nothing plays.
    val style = LocalPlayerStyle.current
    val rest by animateFloatAsState(if (now.playing || now.loading || style != PlayerStyle.MB) 1f else 0.82f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow), label = "rest")
    val side = style.side
    val apart by remember { derivedStateOf { aside > 0.5f } }
    val density = LocalDensity.current
    val tall = (with(density) { above.toDp() } + maxHeight - TitleHeight + 16.dp).coerceIn(maxWidth, maxWidth * 1.35f)
    val across = maxWidth
    // This one fills the top of the page with every cover, moving or not.
    val always = style == PlayerStyle.APPLE
    val big = if (always) tall else min(min(maxWidth - side * 2, maxHeight - TitleHeight - 16.dp), 520.dp).coerceAtLeast(SmallCover)
    val left = (maxWidth - big) / 2
    // A little above the middle, closer to the edge than to the title.
    val top = (maxHeight - TitleHeight - big) * 0.42f
    if (apart) body(Modifier.padding(top = SmallCover + 12.dp).fillMaxSize().graphicsLayer { alpha = (aside * 2 - 1).coerceIn(0f, 1f) })
    if (apart) title(Modifier.padding(start = side + SmallCover + 14.dp, end = side).height(SmallCover).graphicsLayer { alpha = (aside * 2 - 1).coerceIn(0f, 1f) }, false)
    else title(Modifier.align(Alignment.BottomCenter).zIndex(1f).padding(horizontal = side).height(TitleHeight).graphicsLayer { alpha = (1 - aside * 2).coerceIn(0f, 1f) }, true)
    swipe.places.forEach { place -> key(place.key) {
        val album = library.album(place.song.albumId); val picture = rememberCover(album, place.song)
        // The next cover fades in over the last one, inside the same frame. One that was swiped in is there already.
        val shown = remember(picture, album?.id) { album to place.song }
        val here = place.song.id == song.id
        val clip = rememberClip(album, place.song, tall = true, wanted = here && style.moves).takeIf { style.moves }
        var broken by remember(clip) { mutableStateOf(false) }
        var started by remember(clip) { mutableStateOf(false) }
        // It keeps playing while it's swiped away.
        var used by remember(clip) { mutableStateOf(false) }
        if (here && !used) used = true
        val full by animateFloatAsState(if ((always || clip != null && !broken) && view == PlayerView.COVER) 1f else 0f, spring(stiffness = Spring.StiffnessLow), label = "full")
        val moving by animateFloatAsState(if (started) 1f else 0f, tween(CLIP_FADE_MS), label = "clip")
        Dissolve(
            shown, FADE_MS,
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(big).graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                val f = full.coerceIn(0f, 1f)
                val lean = lerp(rest, 1f, aside.coerceIn(0f, 1f))
                val scale = lerp(lerp(1f, SmallCover / big, aside) * lean, tall / big, f)
                alpha = 1f - (moving * f * 2 - 1).coerceIn(0f, 1f)
                scaleX = scale; scaleY = scale
                val inset = big.toPx() * (1 - lean) / 2 * (1 - aside)
                translationX = lerp(lerp(left.toPx(), side.toPx(), aside) + inset, (across - tall).toPx() / 2, f) + swipe.offset(place)
                translationY = lerp(lerp(top.toPx(), 0f, aside) + inset, -above, f)
                // The corners are scaled down with it, so they start out larger.
                shape = Middle(((tall - across).toPx() / 2 * f / scale), lerp(lerp(style.corner.value, style.smallCorner.value, aside).coerceAtLeast(0f), 0f, f).dp.toPx() / scale)
                this.clip = true
                if (f > 0f) compositingStrategy = CompositingStrategy.Offscreen
            }.drawWithContent { drawContent(); fadeOut(full.coerceIn(0f, 1f)) }.then(if (apart) Modifier.clickable(onClickLabel = "Show the cover", onClick = onCover) else Modifier),
        ) { (of, one), alpha -> Cover(of, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }, RectangleShape, one) }
        if (clip != null && used && !broken && full > 0f) LocalClipPlayer.current(
            clip, now.playing,
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).graphicsLayer {
                translationX = swipe.offset(place); translationY = -above
                alpha = (moving * full).coerceIn(0.01f, 1f)
                this.clip = true
                compositingStrategy = CompositingStrategy.Offscreen
            }.drawWithContent { drawContent(); fadeOut(1f) }.size(across, tall),
        ) { if (it) started = true else broken = true }
    } }
    }
}

/** The middle of a cover without its sides, [inset] wide each. */
private class Middle(private val inset: Float, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(inset, 0f, size.width - inset, size.height, CornerRadius(corner)))
}

/** Dark enough at the top for the clock, and gone at the bottom, where the title begins. [much] is 0 for a cover in its frame. */
private fun DrawScope.fadeOut(much: Float) {
    if (much <= 0f) return
    drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f * much), 0.2f to Color.Transparent))
    fun keep(a: Float) = Color.Black.copy(alpha = 1f - (1f - a) * much)
    drawRect(Brush.verticalGradient(0.6f to Color.Black, 0.72f to keep(0.82f), 0.86f to keep(0.35f), 0.95f to keep(0.06f), 1f to keep(0f)), blendMode = BlendMode.DstIn)
}

private val TitleHeight = 88.dp
private val SmallCover = 64.dp

@Composable
private fun SongTitle(now: NowPlaying, song: Song, album: Album?, sheet: PlayerSheet, actions: Actions, large: Boolean, wide: Boolean, onFindLyrics: () -> Unit, onSleep: () -> Unit, onEqualizer: () -> Unit, modifier: Modifier) {
    val container = LocalAppContainer.current
    val style = LocalPlayerStyle.current
    val own = style == PlayerStyle.MB
    val error by container.connect.problem.collectAsStateWithLifecycle()
    val artist = song.artist
    val toArtist: (() -> Unit)? = if (artist == null) null else ({ sheet.close(); actions.artist(container.library.state.value.artistOf(song) ?: artist) })
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(song.title, Modifier.basicMarquee(), style = if (large) (if (own) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge).copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            if (error != null) Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                if (artist != null) Text(
                    artist, Modifier.clip(MaterialTheme.shapes.small).clickable { toArtist?.invoke() },
                    style = if (large) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium, color = if (large && own) Color.White.copy(alpha = 0.85f) else Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // Not when it only repeats the title.
                val from = listOfNotNull(song.album.takeIf { album?.id != MusicParser.LOOSE && it.isNotBlank() && !sameTitle(it, song.title) }, album?.year?.toString())
                if (large && (own || wide) && from.isNotEmpty()) Text(
                    (if (artist != null) "  ·  " else "") + from.joinToString(" · ").uppercase(), Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row {
            // That menu is somewhere else already.
            val menu = @Composable { if (!style.header || wide) SongMenu(now, song, album, sheet, actions, onFindLyrics, onSleep, onEqualizer) }
            if (style != PlayerStyle.APPLE) menu()
            val liked = isLiked(song)
            val spot = style == PlayerStyle.SPOTIFY
            Round(if (spot) (if (liked) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline) else if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Star", Modifier.semantics { stateDescription = if (liked) "On" else "Off" }, if (spot && liked) Green else null) { container.liked.toggle(song) }
            if (style == PlayerStyle.APPLE) menu()
        }
    }
}

@Composable
private fun SongMenu(now: NowPlaying, song: Song, album: Album?, sheet: PlayerSheet, actions: Actions, onFindLyrics: () -> Unit, onSleep: () -> Unit, onEqualizer: () -> Unit) {
    val library = LocalAppContainer.current.library
    val artist = song.artist
    More(now, song, artist?.let { a -> { sheet.close(); actions.artist(library.state.value.artistOf(song) ?: a) } }, album?.let { a -> { sheet.close(); actions.album(a) } }, onFindLyrics, onSleep, onEqualizer)
}

/** The circle is small, but what you can hit isn't. */
@Composable
private fun Round(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color? = null, onClick: () -> Unit) = IconButton(onClick, modifier.size(width = 44.dp, height = 48.dp)) {
    Box(Modifier.size(34.dp).background(Color.White.copy(alpha = if (LocalPlayerStyle.current == PlayerStyle.MB) 0.1f else 0f), CircleShape), contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(if (LocalPlayerStyle.current == PlayerStyle.MB) 22.dp else 26.dp), tint = tint ?: LocalContentColor.current) }
}

@Composable
private fun More(now: NowPlaying, song: Song, toArtist: (() -> Unit)?, toAlbum: (() -> Unit)?, onFindLyrics: () -> Unit, onSleep: () -> Unit, onEqualizer: () -> Unit) {
    val container = LocalAppContainer.current
    val player = container.player
    val offline = container.offline
    val saved = offline.songs.collectAsStateWithLifecycle().value[song.id]
    var open by remember { mutableStateOf(false) }
    Box {
        Round(Icons.Rounded.MoreHoriz, "More") { open = true }
        GlassMenu(open, { open = false }) {
            // These two stay open, so you can see what you've set.
            DropdownMenuItem({ Text("Shuffle") }, { player.shuffle(!now.shuffle) }, Modifier.semantics { stateDescription = if (now.shuffle) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.Shuffle, null) }, trailingIcon = { if (now.shuffle) Icon(Icons.Rounded.Check, null) })
            val repeat = when (now.repeat) { Repeat.ONE -> "Repeat this song"; Repeat.ALL -> "Repeat the queue"; else -> "Repeat" }
            DropdownMenuItem({ Text(repeat) }, { player.repeat(Repeat.next(now.repeat)) }, leadingIcon = { Icon(if (now.repeat == Repeat.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, null) }, trailingIcon = { if (now.repeat != Repeat.OFF) Icon(Icons.Rounded.Check, null) })
            val prefs by container.settings.prefs.collectAsStateWithLifecycle()
            val endless = prefs?.endless == true
            DropdownMenuItem({ Text("Endless queue") }, { setEndless(container, !endless) }, Modifier.semantics { stateDescription = if (endless) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.AllInclusive, null) }, trailingIcon = { if (endless) Icon(Icons.Rounded.Check, null) })
            val sleeps = rememberSleep()
            DropdownMenuItem({ Text(sleeps ?: "Sleep timer") }, { open = false; onSleep() }, leadingIcon = { Icon(Icons.Rounded.Bedtime, null) })
            val shaped = container.sound.equalizer.collectAsStateWithLifecycle().value.on
            DropdownMenuItem({ Text("Equalizer") }, { open = false; onEqualizer() }, Modifier.semantics { stateDescription = if (shaped) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.GraphicEq, null) }, trailingIcon = { if (shaped) Icon(Icons.Rounded.Check, null) })
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            if (toArtist != null) StartRadioItem(song) { open = false }
            AddToPlaylistItem(song) { open = false }
            EditDetailsItem(song) { open = false }
            if (toAlbum != null) DropdownMenuItem({ Text("Go to album") }, { open = false; toAlbum() }, leadingIcon = { Icon(Icons.Rounded.Album, null) })
            if (toArtist != null) DropdownMenuItem({ Text("Go to artist") }, { open = false; toArtist() }, leadingIcon = { Icon(Icons.Rounded.Person, null) })
            DropdownMenuItem({ Text("Search lyrics") }, { open = false; onFindLyrics() }, leadingIcon = { Icon(Icons.Rounded.Lyrics, null) })
            if (saved == null || saved.failed) DropdownMenuItem({ Text("Download") }, { open = false; container.download(listOf(song)) }, leadingIcon = { Icon(Icons.Rounded.Download, null) })
            else DropdownMenuItem({ Text(if (saved.done) "Remove download" else "Cancel download") }, { open = false; offline.remove(listOf(song.id)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
        }
    }
}

@Composable
private fun Body(view: PlayerView, now: NowPlaying, song: Song, onFindLyrics: () -> Unit, modifier: Modifier) = Crossfade(view, modifier.fadedEdges(), label = "body") {
    when (it) {
        PlayerView.COVER -> Unit
        PlayerView.LYRICS -> LyricsView(now, song, onFindLyrics)
        PlayerView.QUEUE -> Queue(now)
        PlayerView.CONNECT -> ConnectView(now)
    }
}

/** Lists run out softly at the top and bottom, as there's nothing for them to disappear behind. */
internal fun Modifier.fadedEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = 28.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, edge), size = size.copy(height = edge), blendMode = BlendMode.DstIn)
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - edge, size.height), topLeft = Offset(0f, size.height - edge), blendMode = BlendMode.DstIn)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Controls(now: NowPlaying, song: Song, view: PlayerView, modifier: Modifier = Modifier, volume: Boolean = true, menu: (@Composable () -> Unit)? = null, onView: (PlayerView) -> Unit) {
    val player = LocalAppContainer.current.player
    val style = LocalPlayerStyle.current
    fun turn(to: PlayerView) = onView(if (view == to) PlayerView.COVER else to)
    Column(modifier.fillMaxWidth()) {
        Position(now, song)
        if (style != PlayerStyle.MB) {
            Transport(now)
            // A phone has buttons for this.
            if (volume && (style == PlayerStyle.APPLE || !isPhone)) VolumeLine(Modifier.padding(bottom = 10.dp))
            ViewRow(view, now, menu) { turn(it) }
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp).height(84.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val light = accent()
            Tile("Previous", 28.dp, Tint, Modifier.weight(1f), { player.previous() }) { Icon(Icons.Rounded.SkipPrevious, null, Modifier.size(32.dp)) }
            // It rounds off while nothing plays.
            val corner by animateDpAsState(if (now.playing || now.loading) 28.dp else 42.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "corner")
            Tile(if (now.loading) "Loading" else if (now.playing) "Pause" else "Play", corner.coerceAtLeast(0.dp), light, Modifier.weight(1.25f), { player.toggle() }) {
                if (now.loading) LoadingIndicator(Modifier.size(44.dp), color = Night)
                else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(38.dp), tint = Night)
            }
            Tile("Next", 28.dp, Tint, Modifier.weight(1f), { player.next() }) { Icon(Icons.Rounded.SkipNext, null, Modifier.size(32.dp)) }
        }
        if (volume) VolumeLine(Modifier.padding(bottom = 10.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val parts = PlayerView.entries.filter { it.icon != null }
            val elsewhere = rememberElsewhere()
            parts.forEach { p -> PillPart(p.icon!!, elsewhere?.name?.takeIf { p == PlayerView.CONNECT } ?: p.label, view == p, first = p == parts.first(), last = p == parts.last(), Modifier.weight(1f), lit = elsewhere != null && p == PlayerView.CONNECT) { turn(p) } }
        }
    }
}

private val Tint = Color.White.copy(alpha = 0.08f)

/** Nearly white, with a hint of the cover's colour. */
@Composable
internal fun accent() = lerp(MaterialTheme.colorScheme.primary, Color.White, 0.55f)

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
internal fun Line(value: Float, label: String, state: String, modifier: Modifier = Modifier, enabled: Boolean = true, /** Null for a straight line. */ wave: Boolean? = null, touch: MutableInteractionSource = remember { MutableInteractionSource() }, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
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
                if (!own) return@Canvas plain(style, s.value.coerceIn(0f, 1f), (tall.value - 16f) / 10f, ink)
                val line = 4.dp.toPx(); val handle = 4.dp.toPx(); val gap = 5.dp.toPx(); val middle = size.height / 2
                val x = handle / 2 + s.value.coerceIn(0f, 1f) * (size.width - handle)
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
    val apple = style == PlayerStyle.APPLE
    val thick = (if (apple) 7f + 5f * held else if (style == PlayerStyle.TIDAL) 3f else 4f).coerceAtLeast(1f).dp.toPx()
    val y = (size.height - thick) / 2; val x = value * size.width
    val round = CornerRadius(thick / 2)
    drawRoundRect(ink.copy(alpha = 0.28f), Offset(0f, y), Size(size.width, thick), round)
    // A capsule fills with a straight edge, inside its round ends.
    if (apple) clipPath(Path().apply { addRoundRect(RoundRect(0f, y, size.width, y + thick, round)) }) { drawRect(ink.copy(alpha = 0.8f), Offset(0f, y), Size(x, thick)) }
    else drawRoundRect(ink, Offset(0f, y), Size(x, thick), round)
    val dot = when (style) { PlayerStyle.SPOTIFY -> 6f + 2f * held; PlayerStyle.TIDAL -> 7f * held; else -> 0f }.dp.toPx()
    if (dot > 0f) drawCircle(ink, dot, Offset(x.coerceIn(dot, (size.width - dot).coerceAtLeast(dot)), size.height / 2))
}

@Composable
internal fun Position(now: NowPlaying, song: Song) {
    val player = LocalAppContainer.current.player
    val at = rememberPosition(now)
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    var dragged by remember(song.id) { mutableStateOf<Float?>(null) }
    val held = dragged != null
    val shown = dragged?.let { (it * length).toLong() } ?: at.coerceAtMost(length.takeIf { it > 0 } ?: Long.MAX_VALUE)
    Line(
        dragged ?: if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f, "Position", time(shown), enabled = length > 0, wave = now.playing,
        onDone = { dragged?.let { player.seekTo((it * length).toLong()) }; dragged = null },
    ) { dragged = it }
    Row(Modifier.fillMaxWidth()) {
        Text(time(shown), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = if (held) Color.White else Soft)
        val style = LocalPlayerStyle.current
        if (style == PlayerStyle.TIDAL && song.format.isNotBlank()) Text(song.format.uppercase(), style = MaterialTheme.typography.labelMedium, color = Soft)
        if (length > 0) Text(if (style == PlayerStyle.SPOTIFY) time(length) else "-" + time(length - shown), if (style == PlayerStyle.TIDAL) Modifier.weight(1f) else Modifier, textAlign = if (style == PlayerStyle.TIDAL) TextAlign.End else null, style = MaterialTheme.typography.labelMedium, color = if (held) Color.White else Soft)
    }
}

/** One part of the split pill. The open one rounds off into a pill of its own. */
@Composable
private fun PillPart(icon: ImageVector, label: String, on: Boolean, first: Boolean, last: Boolean, modifier: Modifier, lit: Boolean, onClick: () -> Unit) {
    val inner by animateDpAsState(if (on) 24.dp else 6.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "inner")
    val fill by animateColorAsState(Color.White.copy(alpha = if (on) 0.9f else 0.08f), label = "fill")
    val ink = if (on) Night else if (lit) accent() else Color.White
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

@Composable
private fun Queue(now: NowPlaying) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val known = rememberSongs()
    // The first song that joined by itself gets a title above it.
    val joined = remember(now.queue, now.added) { now.queue.indexOfFirst { it in now.added } }
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(now.index.coerceAtLeast(0) + if (joined in 0 until now.index) 1 else 0), contentPadding = PaddingValues(vertical = 20.dp)) {
        now.queue.forEachIndexed { i, id ->
            if (i == joined) item { Text("Related songs", Modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium) }
            item {
                val song = known(id)
                val current = i == now.index
                Row(
                    Modifier.fillMaxWidth().background(if (current) Color.White.copy(alpha = 0.1f) else Color.Transparent).clickable { container.player.skipTo(i) }.padding(start = 28.dp, end = 16.dp).height(64.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Cover(state.album(song?.albumId), Modifier.size(46.dp), MaterialTheme.shapes.small, song)
                    Column(Modifier.weight(1f)) {
                        Text(song?.title ?: "No longer available", style = MaterialTheme.typography.bodyLarge, fontWeight = if (current) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        song?.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (!current) IconButton({ container.player.remove(i) }) { Icon(Icons.Rounded.Close, "Remove from queue", tint = Soft) }
                }
            }
        }
        item { EndlessRow(now) }
    }
}

/** Turning it on also stops repeating, since a queue that starts over never needs more songs. */
/** Not while another device plays: that one looks for its own songs. */
@Composable
internal fun StartRadioItem(song: Song, close: () -> Unit) {
    if (rememberElsewhere() != null) return
    val container = LocalAppContainer.current; val say = rememberToast()
    DropdownMenuItem({ Text("Start radio") }, { close(); container.startRadio(song); say("Radio: songs that go with ${song.title}") }, leadingIcon = { Icon(Icons.Rounded.Radio, null) })
}

private fun setEndless(container: AppContainer, on: Boolean) {
    if (!on) container.endless.radio.value = null
    container.scope.launch { container.settings.setEndless(on) }
    if (on) container.player.repeat(Repeat.OFF)
}

@Composable
private fun EndlessRow(now: NowPlaying) {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.endless.state.collectAsStateWithLifecycle()
    val radio = container.endless.radio.collectAsStateWithLifecycle().value?.takeIf { it.number == now.number && rememberElsewhere() == null }
    val on = prefs?.endless == true || radio != null
    val from = radio?.song?.let(rememberSongs())?.title
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(on, role = Role.Switch) { setEndless(container, it) }.padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { Icon(if (radio != null) Icons.Rounded.Radio else Icons.Rounded.AllInclusive, null, tint = Soft) }
        Column(Modifier.weight(1f)) {
            Text(if (radio != null) "Radio" else "Endless queue", style = MaterialTheme.typography.bodyLarge)
            Text(when {
                !on -> "The music stops after the last song"
                now.repeat != Repeat.OFF -> "Waits while repeat is on"
                state == Endless.State.LOOKING -> "Looking for related songs…"
                state == Endless.State.NOTHING -> "No related songs found so far"
                from != null -> "Songs that go with $from"
                else -> "Related songs join before the last one ends"
            }, style = MaterialTheme.typography.bodyMedium, color = Soft)
        }
        Switch(on, null)
    }
}
