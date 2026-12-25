package app.materialbox.music.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.materialbox.music.data.Album
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

/** What fills the player page above the controls. Those with an icon are parts of the pill at the bottom. */
enum class PlayerView(val label: String, val icon: ImageVector?) {
    COVER("Cover", null), LYRICS("Lyrics", Icons.Rounded.Lyrics), QUEUE("Queue", Icons.AutoMirrored.Rounded.QueueMusic)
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
    var finding by remember(song.id) { mutableStateOf(false) }
    PredictiveBackHandler(sheet.shown) { progress ->
        try {
            progress.collect { sheet.open.snapTo(1f - it.progress * 0.25f) }
            sheet.close()
        } catch (e: CancellationException) { sheet.open(); throw e }
    }
    BackHandler(sheet.shown && view != PlayerView.COVER) { view = PlayerView.COVER }
    LightStatusIcons(sheet)
    CompositionLocalProvider(LocalDarkTheme provides true, LocalPureBlack provides false) {
        ArtworkTheme(rememberArtworkSeed(cover) ?: 0xFF606070.toInt()) {
            if (finding) FindLyricsSheet(song, now.durationMs.takeIf { it > 0 } ?: song.durationMs) { finding = false }
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                BoxWithConstraints(
                    // It covers the app, so taps must not reach what's underneath.
                    Modifier.fillMaxSize().graphicsLayer { translationY = (1f - sheet.open.value) * size.height }.pointerInput(Unit) {}.dragsSheet(sheet, height),
                ) {
                    val wide = maxWidth > maxHeight
                    if (wide) Backdrop(cover) else Box(Modifier.fillMaxSize().background(Night))
                    val frame = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    val title: @Composable (Modifier, Boolean) -> Unit = { m, large -> SongTitle(now, song, album, sheet, actions, large, { finding = true }, m) }
                    val body: @Composable (Modifier) -> Unit = { m -> Body(view, now, song, { finding = true }, m) }
                    if (wide) Row(frame.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                        // There's no room for both, so lyrics and the queue take the cover's place.
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            if (view == PlayerView.COVER) Cover(album, Modifier.fillMaxHeight(), MaterialTheme.shapes.large, song) else body(Modifier.fillMaxSize())
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Grabber(sheet)
                            title(Modifier, true)
                            Spacer(Modifier.weight(1f))
                            Controls(now, song, view, volume = this@BoxWithConstraints.maxHeight >= 480.dp) { view = it }
                        }
                    } else {
                        // The cover runs up behind the clock.
                        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 32.dp)) {
                            Stage(song, album, cover, this@BoxWithConstraints.maxHeight, view, { view = PlayerView.COVER }, title, body, Modifier.weight(1f).fillMaxWidth())
                            Controls(now, song, view, Modifier.padding(horizontal = 28.dp)) { view = it }
                        }
                        Grabber(sheet, Modifier.statusBarsPadding())
                    }
                }
            }
        }
    }
}

/** The page is dark in light mode too, so the clock above it has to turn white while it's open. */
@Composable
private fun LightStatusIcons(sheet: PlayerSheet) {
    val window = LocalActivity.current?.window ?: return
    val light = !LocalDarkTheme.current
    val covering by remember { derivedStateOf { sheet.open.value > 0.9f } }
    DisposableEffect(window, light, covering) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        fun set(on: Boolean) { bars.isAppearanceLightStatusBars = on; bars.isAppearanceLightNavigationBars = on }
        set(light && !covering)
        onDispose { set(light) }
    }
}

/** The blurred cover, darkened just enough for white text. Bright covers need more of that than dark ones. */
@Composable
private fun Backdrop(cover: String?) = Box(Modifier.fillMaxSize().background(Night)) {
    Dissolve(rememberSoftArt(cover), FADE_MS, Modifier.fillMaxSize()) { art, alpha ->
        val shade = remember(art) { shade(art) }
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }) {
            Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = Vivid)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = shade), 0.55f to Color.Black.copy(alpha = shade), 1f to Color.Black.copy(alpha = (shade + 0.15f).coerceAtMost(0.88f)))))
        }
    }
}

/** How long one cover's colours take to become the next one's. */
private const val FADE_MS = 600
private val Night = Color(0xFF1B1B21)
private val Vivid = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.2f) })

private fun shade(art: ImageBitmap): Float {
    val map = art.toPixelMap()
    val luma = FloatArray(map.width * map.height) { i -> map[i % map.width, i / map.width].let { 0.299f * it.red + 0.587f * it.green + 0.114f * it.blue } }
    luma.sort()
    return shadeFor(luma[(luma.size * 9) / 10])
}

/** How much black to put over a picture whose bright parts are this bright (0 to 1). */
internal fun shadeFor(bright: Float) = (1f - 0.34f / bright.coerceAtLeast(0.01f)).coerceIn(0.25f, 0.75f)

@Composable
private fun Grabber(sheet: PlayerSheet, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(GrabberHeight), contentAlignment = Alignment.Center) {
    Box(Modifier.size(width = 96.dp, height = 28.dp).clip(CircleShape).clickable(onClickLabel = "Close") { sheet.close() }.semantics { contentDescription = "Close player" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 40.dp, height = 5.dp).background(Color.White.copy(alpha = 0.6f), CircleShape))
    }
}

/**
 * The cover fills the top of the screen from edge to edge. Where it ends it carries on upside down, more and
 * more blurred, behind the controls. When lyrics or the queue take its place, it shrinks into the corner.
 */
@Composable
private fun Stage(
    song: Song, album: Album?, picture: String?, page: Dp, view: PlayerView, onCover: () -> Unit,
    title: @Composable (Modifier, Boolean) -> Unit, body: @Composable (Modifier) -> Unit, modifier: Modifier,
) = BoxWithConstraints(modifier) {
    val aside by animateFloatAsState(if (view == PlayerView.COVER) 0f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "aside")
    val side = 28.dp
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + GrabberHeight
    // Zoomed in on tall screens, so it reaches down to the title. The sides run off the screen.
    val end = maxHeight - TitleHeight + 8.dp
    val big = end.coerceIn(maxWidth, maxWidth * 1.35f)
    val left = (maxWidth - big) / 2
    val solid = (min(end, big) / big).coerceIn(0.1f, 1f)
    val apart by remember { derivedStateOf { aside > 0.5f } }
    val heavy = rememberSoftArt(picture)
    val shade by animateFloatAsState(remember(heavy) { heavy?.let(::shade) ?: 0f }, tween(FADE_MS), label = "shade")
    // The sharp picture comes in together with its colours, except when the page opens.
    val opened = remember { booleanArrayOf(false) }
    val sharp = remember(picture) { Animatable(if (opened[0]) 0f else 1f).also { opened[0] = true } }
    LaunchedEffect(sharp) { sharp.animateTo(1f, tween(FADE_MS)) }
    val whole = Modifier.wrapContentHeight(Alignment.Top, unbounded = true).fillMaxWidth().height(page)
    fun DrawScope.darken(amount: Float) {
        // The picture itself stays bright. Only what's behind the text has to be dark.
        val from = shade * aside.coerceIn(0f, 1f)
        fun at(f: Float) = Color.Black.copy(alpha = lerp(from, shade, f) * amount)
        drawRect(Brush.verticalGradient(0f to at(0f), 0.55f to at(0f), 0.7f to at(0.2f), 0.85f to at(0.68f), 1f to at(1f), startY = 0f, endY = (big * solid).toPx()))
    }
    Dissolve(heavy, FADE_MS, whole) { art, alpha ->
        val fill = rememberMirrored(art, big, left)
        Box(Modifier.fillMaxSize().drawBehind { drawRect(fill, alpha = alpha(), colorFilter = Vivid) })
    }
    // Halfway between sharp and blurred, or you'd see the picture and its blur on top of each other.
    val soft = rememberSoftArt(picture, SoftArt.LIGHT)
    if (!apart) Dissolve(soft, FADE_MS, whole.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = (1 - aside * 2).coerceIn(0f, 1f) }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0f to Color.Black, 0.74f to Color.Black, 0.9f to Color.Black.copy(alpha = 0.45f), 1f to Color.Transparent, startY = 0f, endY = (big * solid).toPx() * 1.08f), blendMode = BlendMode.DstIn)
    }) { art, alpha ->
        val fill = rememberMirrored(art, big, left)
        Box(Modifier.fillMaxSize().drawBehind { drawRect(fill, alpha = alpha()) })
    }
    Box(whole.drawBehind { darken(1f) })
    Cover(
        album,
        Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).graphicsLayer {
            alpha = sharp.value
            transformOrigin = TransformOrigin(0f, 0f)
            val scale = lerp(1f, SmallCover / big, aside)
            scaleX = scale; scaleY = scale
            translationX = lerp(left.toPx(), side.toPx(), aside)
            translationY = lerp(0f, top.toPx(), aside)
            // The corners are scaled down with it, so they start out larger.
            shape = RoundedCornerShape((aside * 12f).coerceAtLeast(0f).dp / scale)
            clip = true
            compositingStrategy = CompositingStrategy.Offscreen
        }.drawWithContent {
            drawContent()
            val full = (1f - aside).coerceIn(0f, 1f)
            if (full > 0f) {
                // Dark enough at the top for the clock, whatever the picture is.
                fun dim(a: Float) = Color.Black.copy(alpha = a * full)
                drawRect(Brush.verticalGradient(0f to dim(0.38f), 0.35f to dim(0.27f), 0.7f to dim(0.08f), 1f to dim(0f), startY = 0f, endY = (top + 40.dp).toPx()))
                darken(full)
                fun keep(a: Float) = Color.Black.copy(alpha = 1f - (1f - a) * full)
                drawRect(Brush.verticalGradient(solid * 0.6f to Color.Black, solid * 0.7f to keep(0.75f), solid * 0.8f to keep(0.25f), solid * 0.88f to keep(0f)), blendMode = BlendMode.DstIn)
            }
        }.size(big).then(if (apart) Modifier.clickable(onClickLabel = "Show the cover", onClick = onCover) else Modifier),
        RectangleShape, song,
    )
    if (apart) body(Modifier.padding(top = top + SmallCover + 12.dp).fillMaxSize().graphicsLayer { alpha = (aside * 2 - 1).coerceIn(0f, 1f) })
    if (apart) title(Modifier.padding(start = side + SmallCover + 14.dp, end = side, top = top).height(SmallCover).graphicsLayer { alpha = (aside * 2 - 1).coerceIn(0f, 1f) }, false)
    else title(Modifier.align(Alignment.BottomCenter).padding(horizontal = side).height(TitleHeight).graphicsLayer { alpha = (1 - aside * 2).coerceIn(0f, 1f) }, true)
}

/** The picture at the cover's place and size, continued as its own mirror image in every direction. */
@Composable
internal fun rememberMirrored(art: ImageBitmap, size: Dp, left: Dp): Brush {
    val density = LocalDensity.current
    return remember(art, size, left, density) {
        // Covers are shown square, whatever shape the file has.
        val whole = art.asAndroidBitmap()
        val edge = minOf(whole.width, whole.height)
        val square = if (whole.width == whole.height) whole else Bitmap.createBitmap(whole, (whole.width - edge) / 2, (whole.height - edge) / 2, edge, edge)
        val scale = with(density) { size.toPx() } / edge
        ShaderBrush(BitmapShader(square, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate(with(density) { left.toPx() }, 0f) })
        })
    }
}

private val GrabberHeight = 28.dp
private val TitleHeight = 84.dp
private val SmallCover = 64.dp

@Composable
private fun SongTitle(now: NowPlaying, song: Song, album: Album?, sheet: PlayerSheet, actions: Actions, large: Boolean, onFindLyrics: () -> Unit, modifier: Modifier) {
    val container = LocalAppContainer.current
    val error by container.playbackError.collectAsStateWithLifecycle()
    val artist = song.artist
    val toArtist: (() -> Unit)? = if (artist == null) null else ({ sheet.close(); actions.artist(container.library.state.value.artistOf(song) ?: artist) })
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(song.title, Modifier.basicMarquee(), style = if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            if (error != null) Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
            else if (artist != null) Text(
                artist, if (toArtist != null) Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = toArtist) else Modifier,
                style = if (large) MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal) else MaterialTheme.typography.bodyMedium, color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row {
            More(now, song, toArtist, album?.let { a -> { sheet.close(); actions.album(a) } }, onFindLyrics)
            val liked = isLiked(song)
            Round(if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Star", Modifier.semantics { stateDescription = if (liked) "On" else "Off" }) { container.liked.toggle(song) }
        }
    }
}

/** The circle is small, but what you can hit isn't. */
@Composable
private fun Round(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = IconButton(onClick, modifier.size(width = 44.dp, height = 48.dp)) {
    Box(Modifier.size(34.dp).background(Color.White.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(22.dp)) }
}

@Composable
private fun More(now: NowPlaying, song: Song, toArtist: (() -> Unit)?, toAlbum: (() -> Unit)?, onFindLyrics: () -> Unit) {
    val container = LocalAppContainer.current
    val player = container.player
    val offline = container.offline
    val saved = offline.songs.collectAsStateWithLifecycle().value[song.id]
    var open by remember { mutableStateOf(false) }
    Box {
        Round(Icons.Rounded.MoreHoriz, "More") { open = true }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            // These two stay open, so you can see what you've set.
            DropdownMenuItem({ Text("Shuffle") }, { player.toggleShuffle() }, Modifier.semantics { stateDescription = if (now.shuffle) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.Shuffle, null) }, trailingIcon = { if (now.shuffle) Icon(Icons.Rounded.Check, null) })
            val repeat = when (now.repeat) { Player.REPEAT_MODE_ONE -> "Repeat this song"; Player.REPEAT_MODE_ALL -> "Repeat the queue"; else -> "Repeat" }
            DropdownMenuItem({ Text(repeat) }, { player.cycleRepeat() }, leadingIcon = { Icon(if (now.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, null) }, trailingIcon = { if (now.repeat != Player.REPEAT_MODE_OFF) Icon(Icons.Rounded.Check, null) })
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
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
    }
}

/** Lists run out softly at the top and bottom, as there's nothing for them to disappear behind. */
private fun Modifier.fadedEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = 28.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, edge), size = size.copy(height = edge), blendMode = BlendMode.DstIn)
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - edge, size.height), topLeft = Offset(0f, size.height - edge), blendMode = BlendMode.DstIn)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Controls(now: NowPlaying, song: Song, view: PlayerView, modifier: Modifier = Modifier, volume: Boolean = true, onView: (PlayerView) -> Unit) {
    val player = LocalAppContainer.current.player
    Column(modifier.fillMaxWidth()) {
        Position(now, song)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ player.previous() }, Modifier.size(72.dp)) { Icon(Icons.Rounded.FastRewind, "Previous", Modifier.size(46.dp)) }
            IconButton({ player.toggle() }, Modifier.size(88.dp)) {
                if (now.loading) LoadingIndicator(Modifier.size(64.dp).semantics { contentDescription = "Loading" }, color = Color.White)
                else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(68.dp))
            }
            IconButton({ player.next() }, Modifier.size(72.dp)) { Icon(Icons.Rounded.FastForward, "Next", Modifier.size(46.dp)) }
        }
        if (volume) Volume(Modifier.padding(bottom = 20.dp))
        fun turn(to: PlayerView) = onView(if (view == to) PlayerView.COVER else to)
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val parts = PlayerView.entries.filter { it.icon != null }
            parts.forEach { p -> PillPart(p.icon!!, p.label, view == p, first = p == parts.first(), last = p == parts.last(), Modifier.weight(1f)) { turn(p) } }
        }
    }
}

/** A thin line that grows under the finger. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Line(value: Float, label: String, state: String, modifier: Modifier = Modifier, enabled: Boolean = true, touch: MutableInteractionSource = remember { MutableInteractionSource() }, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val held by touch.collectIsDraggedAsState()
    val thick by animateDpAsState(if (held) 14.dp else 7.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "thick")
    val slider = remember { SliderState() }
    slider.value = value
    Slider(
        slider, onChange, modifier.height(32.dp).semantics { contentDescription = label; stateDescription = state }, enabled,
        onValueChangeFinished = onDone, interactionSource = touch,
        thumb = { Spacer(Modifier.height(32.dp)) },
        track = { s ->
            Box(Modifier.fillMaxWidth().height(thick.coerceAtLeast(1.dp)).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(s.value.coerceIn(0f, 1f)).background(if (held) Color.White else Color.White.copy(alpha = 0.8f)))
            }
        },
    )
}

@Composable
private fun Position(now: NowPlaying, song: Song) {
    val player = LocalAppContainer.current.player
    val at = rememberPosition(now)
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    var dragged by remember(song.id) { mutableStateOf<Float?>(null) }
    val held = dragged != null
    val shown = dragged?.let { (it * length).toLong() } ?: at.coerceAtMost(length.takeIf { it > 0 } ?: Long.MAX_VALUE)
    Line(
        dragged ?: if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f, "Position", time(shown), enabled = length > 0,
        onDone = { dragged?.let { player.seekTo((it * length).toLong()) }; dragged = null },
    ) { dragged = it }
    Row(Modifier.fillMaxWidth()) {
        Text(time(shown), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = if (held) Color.White else Soft)
        if (length > 0) Text("-" + time(length - shown), style = MaterialTheme.typography.labelMedium, color = if (held) Color.White else Soft)
    }
}

/** One part of the split pill. The open one rounds off into a pill of its own. */
@Composable
private fun PillPart(icon: ImageVector, label: String, on: Boolean, first: Boolean, last: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val inner by animateDpAsState(if (on) 24.dp else 6.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "inner")
    val fill by animateColorAsState(Color.White.copy(alpha = if (on) 0.9f else 0.14f), label = "fill")
    val ink = if (on) Color(0xFF1B1B21) else Color.White
    val side = inner.coerceIn(0.dp, 24.dp)
    val left = if (first) 24.dp else side
    val right = if (last) 24.dp else side
    val shape = RoundedCornerShape(left, right, right, left)
    Row(
        modifier.height(48.dp).clip(shape).background(fill).toggleable(on, role = Role.Button) { onClick() },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = ink)
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
    }
}

/** The phone's own media volume, so the buttons on its side move this too. */
@Composable
private fun Volume(modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    if (audio.isVolumeFixed) return
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    fun real() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    var shown by remember { mutableFloatStateOf(real().toFloat() / max) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            // The phone only has so many steps. Between two of them the line stays where the finger left it.
            override fun onReceive(c: Context?, i: Intent?) { if ((shown * max).roundToInt() != real()) shown = real().toFloat() / max }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, Modifier.size(20.dp), tint = Soft)
        Line(shown, "Volume", "${(shown * 100).roundToInt()}%", Modifier.weight(1f)) {
            shown = it
            val step = (it * max).roundToInt()
            if (step != real()) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
        }
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(20.dp), tint = Soft)
    }
}

@Composable
private fun Queue(now: NowPlaying) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val added by container.addons.songs.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(now.index.coerceAtLeast(0)), contentPadding = PaddingValues(vertical = 20.dp)) {
        itemsIndexed(now.queue) { i, id ->
            val song = state.songs[id] ?: added[id]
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
}
