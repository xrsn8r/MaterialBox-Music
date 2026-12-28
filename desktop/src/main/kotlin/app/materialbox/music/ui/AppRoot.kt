package app.materialbox.music.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay

private class Place(val route: Any, val label: String, val icon: ImageVector, val chosen: ImageVector)
private val places = listOf(
    Place(HomeRoute, "Home", Icons.Outlined.Home, Icons.Rounded.Home),
    Place(SearchRoute, "Search", Icons.Rounded.Search, Icons.Rounded.Search),
    Place(LibraryRoute, "Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    Place(SettingsRoute, "Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
)

/** Lets the window's shortcuts reach the pages. */
class Shortcuts { var search: () -> Unit = {} }

@Composable
fun AppRoot(signedIn: Boolean, shortcuts: Shortcuts = remember { Shortcuts() }) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    val chrome = LocalWindowChrome.current
    val sheet = rememberPlayerSheet()
    Box(Modifier.fillMaxSize()) {
        if (signedIn) WithPlaylistTools { Player(sheet, shortcuts) } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Box(Modifier.widthIn(max = 520.dp)) { SignInScreen() } }
        // The top of the window moves it, on every page.
        Row(Modifier.fillMaxWidth().height(TitleStrip)) {
            Box(Modifier.weight(1f).fillMaxHeight().windowDrag(chrome))
            if (chrome != null) WindowButtons(chrome, light = sheet.shown)
        }
        ToastLine(Modifier.align(Alignment.BottomCenter).padding(bottom = 112.dp))
        if (chrome != null) ResizeEdges(chrome)
    }
}

@Composable
private fun Player(sheet: PlayerSheet, shortcuts: Shortcuts) {
    val container = LocalAppContainer.current
    val app = rememberAppNav()
    shortcuts.search = { sheet.close(); app.go(SearchRoute) }
    val entry by app.nav.currentBackStackEntryAsState()
    // Registered first, so everything that opens later is closed before it.
    OnBack(entry != null && app.nav.previousBackStackEntry != null) { app.nav.popBackStack() }
    val now by container.player.now.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val song = now.songId?.let(rememberSongs())
    LaunchedEffect(now.songId, library.loaded) { if (now.songId == null) sheet.close() }
    val haze = rememberHazeState()
    SkippedNotice()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = constraints.maxHeight.toFloat()
        val roomy = maxWidth >= 1000.dp
        val bar = if (song != null) BarHeight + 24.dp else 12.dp
        AnimatedContent(entry?.destination.tab(), Modifier.fillMaxSize().hazeSource(haze), { fadeIn(tween(400)) togetherWith fadeOut(tween(400)) }, label = "background") { tab ->
            if (tab != null) Backdrop(tab, { app.scrolls.of(tab) }) else Box(Modifier.fillMaxSize())
        }
        AppPages(app, PaddingValues(start = MenuGap + if (roomy) MenuWidth else SmallMenuWidth, bottom = bar + 12.dp), Modifier.hazeSource(haze))
        SideMenu(app, places.indexOfFirst { entry?.destination?.hasRoute(it.route::class) == true }, roomy, haze, Modifier.padding(start = MenuGap, top = MenuGap, bottom = bar))
        if (song != null) {
            PlayerBar(now, song, sheet, app.actions, haze, roomy, Modifier.align(Alignment.BottomCenter).padding(12.dp))
            if (sheet.shown) NowPlayingPage(now, song, sheet, height, app.actions)
        }
    }
    AppSheets(app)
}

private val MenuGap = 12.dp
private val MenuWidth = 220.dp
private val SmallMenuWidth = 64.dp

/** The way around the app, on the same glass as the player bar. Pages go on behind it. */
@Composable
private fun SideMenu(app: AppNav, at: Int, roomy: Boolean, haze: HazeState, modifier: Modifier) = Column(modifier.fillMaxHeight().width(if (roomy) MenuWidth else SmallMenuWidth).frosted(haze, RoundedCornerShape(28.dp)).padding(horizontal = 8.dp)) {
    if (roomy) Box(Modifier.height(52.dp).padding(start = 14.dp), contentAlignment = Alignment.CenterStart) { Text("MB Music", style = MaterialTheme.typography.titleMedium) }
    else Spacer(Modifier.height(8.dp))
    places.forEachIndexed { i, p ->
        val on = i == at
        BarItem(roomy, p.label, on, { app.go(p.route) }) { Icon(if (on) p.chosen else p.icon, if (roomy) null else p.label, Modifier.size(24.dp)) }
        Spacer(Modifier.height(4.dp))
    }
    val container = LocalAppContainer.current
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    val tools = LocalPlaylistTools.current
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (roomy) Arrangement.Start else Arrangement.Center) {
        if (roomy) Text("Playlists", Modifier.weight(1f).padding(start = 14.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (tools != null) IconButton({ tools.make(app.actions.playlist) }, Modifier.size(40.dp)) { Icon(Icons.Rounded.Add, "New playlist", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    LazyColumn(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)), contentPadding = PaddingValues(bottom = 8.dp)) {
        if (liked.isNotEmpty()) item { BarItem(roomy, "Liked Songs", false, app.actions.liked, inset = 8.dp) { LikedCover(36.dp, RoundedCornerShape(10.dp)) } }
        items(playlists, key = { it.id }) { p -> BarItem(roomy, p.name, false, { app.actions.playlist(p.id) }, inset = 8.dp) { PlaylistCover(p, Modifier.size(36.dp), RoundedCornerShape(10.dp)) } }
    }
}

@Composable
private fun BarItem(roomy: Boolean, label: String, on: Boolean, onClick: () -> Unit, inset: androidx.compose.ui.unit.Dp = 14.dp, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth(), shape = CircleShape.takeIf { inset > 8.dp } ?: MaterialTheme.shapes.medium, color = if (on) colors.onSurface else Color.Transparent, contentColor = if (on) colors.surface else colors.onSurface) {
        Row(Modifier.height(48.dp).padding(horizontal = inset), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (roomy) Arrangement.spacedBy(14.dp) else Arrangement.Center) {
            icon()
            if (roomy) Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val BarHeight = 80.dp

/** What's playing, floating at the bottom of every page. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlayerBar(now: NowPlaying, song: Song, sheet: PlayerSheet, actions: Actions, haze: HazeState, roomy: Boolean, modifier: Modifier) {
    val container = LocalAppContainer.current; val player = container.player
    val library by container.library.state.collectAsStateWithLifecycle()
    val error by container.connect.problem.collectAsStateWithLifecycle()
    val elsewhere = rememberElsewhere()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth().height(BarHeight).frosted(haze, RoundedCornerShape(28.dp)).padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(library.album(song.albumId), Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Open the player", role = Role.Button) { sheet.open() }, RoundedCornerShape(16.dp), song)
            Column(Modifier.weight(1f, fill = false)) {
                Text(song.title, Modifier.clip(RoundedCornerShape(6.dp)).clickable { sheet.open() }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val artist = song.artist
                if (error != null) Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
                else if (elsewhere != null) PlayingOn(elsewhere)
                else if (artist != null) Text(artist, Modifier.clip(RoundedCornerShape(6.dp)).clickable { actions.artist(library.artistOf(song) ?: artist) }, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val liked = isLiked(song)
            IconButton({ container.liked.toggle(song) }, Modifier.semantics { stateDescription = if (liked) "On" else "Off" }) { Icon(if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Star", tint = if (liked) MaterialTheme.colorScheme.primary else quiet) }
        }
        IconButton({ player.previous() }) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(28.dp)) }
        FilledIconButton({ player.toggle() }, Modifier.size(52.dp), colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.surface)) {
            if (now.loading) LoadingIndicator(Modifier.size(32.dp), color = MaterialTheme.colorScheme.surface)
            else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(28.dp))
        }
        IconButton({ player.next() }) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(28.dp)) }
        BarPosition(now, song, Modifier.weight(if (roomy) 1.3f else 0.9f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ sheet.asked = PlayerView.LYRICS; sheet.open() }) { Icon(Icons.Rounded.Lyrics, "Lyrics", tint = quiet) }
            IconButton({ sheet.asked = PlayerView.QUEUE; sheet.open() }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = quiet) }
            IconButton({ sheet.asked = PlayerView.CONNECT; sheet.open() }) { Icon(Icons.Rounded.Devices, "Connect", tint = if (elsewhere != null) MaterialTheme.colorScheme.primary else quiet) }
            val volume = rememberVolume() ?: return@Row
            var before by remember { mutableStateOf(0.8f) }
            IconButton({ if (volume.level > 0f) { before = volume.level; volume.set(0f) } else volume.set(before) }) { Icon(if (volume.level > 0f) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff, if (volume.level > 0f) "Mute" else "Unmute", tint = quiet) }
            if (roomy) BarLine(volume.level, "Volume", "${(volume.level * 100).toInt()}%", Modifier.width(104.dp)) { volume.set(it) }
        }
    }
}

/** Straight, unlike on the big page: it's always in view, and a wave would keep the PC drawing. */
@Composable
private fun BarPosition(now: NowPlaying, song: Song, modifier: Modifier) {
    val at = rememberSeek(now, song)
    val style = MaterialTheme.typography.labelMedium; val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(time(at.ms), style = style, color = quiet)
        BarLine(at.part, "Position", time(at.ms), Modifier.weight(1f), at.length > 0, at.glide, at.done, at.drag)
        Text(if (at.length > 0) time(at.length) else "", style = style, color = quiet)
    }
}

@Composable
private fun BarLine(value: Float, label: String, state: String, modifier: Modifier, enabled: Boolean = true, glide: (() -> Float)? = null, onDone: () -> Unit = {}, onChange: (Float) -> Unit) =
    Line(value, label, state, modifier, enabled, glide = glide, onDone = onDone, onChange = onChange)

@Composable
private fun ToastLine(modifier: Modifier) {
    val toasts = LocalToasts.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(toasts.count) { if (toasts.count > 0) { shown = true; delay(3_000); shown = false } }
    AnimatedVisibility(shown, modifier, enter = fadeIn(), exit = fadeOut()) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface) { Text(toasts.text.orEmpty(), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium) }
    }
}
