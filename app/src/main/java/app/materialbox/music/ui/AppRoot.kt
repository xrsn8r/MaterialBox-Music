package app.materialbox.music.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.NavBackStackEntry
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.MusicParser
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// Not private: the serializer looks routes up by reflection, and fails on private ones.
@Serializable internal data object HomeRoute
@Serializable internal data object LibraryRoute
@Serializable internal data object SettingsRoute
@Serializable internal data object SearchRoute
@Serializable internal data object LikedRoute
@Serializable internal data class PlaylistRoute(val id: String)
@Serializable internal data class AlbumRoute(val id: String)
@Serializable internal data class ArtistRoute(val name: String)
@Serializable internal data class AddonAlbumRoute(val addon: String, val kind: String, val id: String, val title: String, val artist: String? = null, val year: Int = 0, val cover: String? = null)

private val tabs = listOf(
    HomeRoute to NavBarItem("Home", Icons.Outlined.Home, Icons.Rounded.Home),
    LibraryRoute to NavBarItem("Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    SettingsRoute to NavBarItem("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
)

@Composable
fun AppRoot(signedIn: Boolean) {
    // Surface sets the default text colour; without it text outside cards would be black.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (signedIn) Player() else SignInScreen()
    }
}

@Composable
private fun Player() {
    val container = LocalAppContainer.current
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val onSearch = destination?.hasRoute(SearchRoute::class) == true
    val tab = tabs.indexOfFirst { destination?.hasRoute(it.first::class) == true }
    val showBar = onSearch || tab >= 0
    var compact by remember { mutableStateOf(false) }
    var lastTab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(tab, onSearch) { compact = false; if (tab >= 0) lastTab = tab }
    val shrink = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6f) compact = true else if (available.y > 6f) compact = false
                return Offset.Zero
            }
        }
    }
    fun go(route: Any) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true; restoreState = true
    }

    val spots = remember { CoverSpots() }
    fun openAlbum(route: Any) = spots.opening { nav.navigate(route) { launchSingleTop = true }; nav.currentBackStackEntry?.id }
    fun open(a: AddonAlbum) = openAlbum(AddonAlbumRoute(a.addon, a.kind, a.id, a.title, a.artist, a.year ?: 0, a.coverUrl))

    val haze = rememberHazeState()
    val sheet = rememberPlayerSheet()
    val now by container.player.now.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val added by container.addons.songs.collectAsStateWithLifecycle()
    val song = now.songId?.let { library.songs[it] ?: added[it] }
    LaunchedEffect(now.songId, library.loaded) { if (now.songId == null) sheet.close() }

    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val padding = PaddingValues(bottom = inset + 32.dp + (if (showBar) NavBarControlHeight else 0.dp) + (if (song != null) NavBarControlHeight + 12.dp else 0.dp))
    var adding by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val incoming by container.incoming.collectAsStateWithLifecycle()
    val actions = remember(nav) {
        Actions(
            album = { openAlbum(AlbumRoute(it.id)) },
            artist = { name ->
                // "Only one on top" would replace the artist you came from.
                val here = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute(ArtistRoute::class) }?.toRoute<ArtistRoute>()?.name
                if (here != name) nav.navigate(ArtistRoute(name))
            },
            play = { songs, start, shuffled ->
                val chosen = songs.getOrNull(start)
                val list = container.playable(songs)
                container.addons.remember(list)
                container.player.play(list.map { it.id }, list.indexOf(chosen).coerceAtLeast(0), shuffled)
                songs.map { it.albumId }.distinct().singleOrNull()?.takeIf { it != MusicParser.LOOSE && !songs.first().fromAddon }?.let { id -> container.scope.launch { container.settings.playedAlbum(id) } }
            },
            add = { adding = true },
            liked = { nav.navigate(LikedRoute) { launchSingleTop = true } },
            playlist = { nav.navigate(PlaylistRoute(it)) { launchSingleTop = true } },
            ask = { asking = true },
        )
    }

    WatchArrivals()
    AskToNotify()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = constraints.maxHeight.toFloat()
        fun fromCover(e: NavBackStackEntry) = spots[e.id] != null
        // The page being left. A page that came from a cover folds into it, and what's underneath stays put.
        val leave: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
            if (fromCover(initialState)) ExitTransition.KeepUntilTransitionsFinished
            else if (initialState.destination.isPage()) slideOutHorizontally { it / 6 } + fadeOut() else fadeOut()
        }
        val comeBack: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = { if (fromCover(initialState)) EnterTransition.None else fadeIn() }
        CompositionLocalProvider(LocalCoverSpots provides spots, LocalOpenArtist provides actions.artist) { NavHost(
            nav, HomeRoute, Modifier.fillMaxSize().sheetBackdrop().hazeSource(haze).nestedScroll(shrink),
            enterTransition = { if (fromCover(targetState)) EnterTransition.None else if (targetState.destination.isPage()) slideInHorizontally { it / 6 } + fadeIn() else fadeIn() },
            exitTransition = { if (fromCover(targetState)) ExitTransition.KeepUntilTransitionsFinished else fadeOut() },
            popEnterTransition = comeBack, popExitTransition = leave,
            // The same for a back swipe, which moves them along with the finger.
            predictivePopEnterTransition = { comeBack() }, predictivePopExitTransition = { leave() },
        ) {
            composable<HomeRoute> { HomeScreen(padding, actions, ::open) }
            composable<LibraryRoute> { LibraryScreen(padding, actions) }
            composable<SettingsRoute> { SettingsScreen(padding) }
            composable<SearchRoute> { SearchScreen(padding, actions, ::open) }
            composable<AlbumRoute> { e -> FromCover(spots[e.id]) { AlbumScreen(e.toRoute<AlbumRoute>().id, padding, actions) { nav.popBackStack() } } }
            composable<LikedRoute> { LikedScreen(padding, actions) { nav.popBackStack() } }
            composable<PlaylistRoute> { PlaylistScreen(it.toRoute<PlaylistRoute>().id, padding, actions) { nav.popBackStack() } }
            composable<AddonAlbumRoute> { e -> val r = e.toRoute<AddonAlbumRoute>(); FromCover(spots[e.id]) { AddonAlbumScreen(AddonAlbum(r.addon, r.kind, r.id, r.title, r.artist, r.year.takeIf { y -> y > 0 }, r.cover), padding, actions) { nav.popBackStack() } } }
            composable<ArtistRoute> { ArtistScreen(it.toRoute<ArtistRoute>().name, padding, actions, ::open) { nav.popBackStack() } }
        } }
        StatusBarScrim(Modifier.align(Alignment.TopCenter))

        // Scrolled down, the tabs shrink to one button and the mini-player moves in beside it.
        val beside = compact && showBar
        val side by animateDpAsState(if (beside) NavBarCompactInset else NavBarSideMargin, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "side")
        val bottom by animateDpAsState(inset + if (showBar && !beside) NavBarControlHeight + 24.dp else 12.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "bottom")
        if (showBar) FloatingNavBar(
            tabs.map { it.second }, tab, { go(tabs[it].first) }, onSearch, { go(SearchRoute) }, haze, Modifier.align(Alignment.BottomCenter),
            compact = beside, onExpand = { compact = false }, lastIndex = lastTab,
        )
        if (song != null) {
            MiniPlayer(now, song, sheet, height, haze, Modifier.align(Alignment.BottomCenter).padding(start = side, end = side, bottom = bottom.coerceAtLeast(0.dp)).fillMaxWidth())
            if (sheet.shown) NowPlayingPage(now, song, sheet, height, actions)
        }
    }
    if (asking) AskSheet(actions.playlist) { asking = false }
    if (adding || incoming != null) key(incoming) { AddMusicSheet(incoming, actions.playlist) { adding = false; container.incoming.value = null } }
}

/** Downloads show their progress in a notification, so the first one asks whether that's all right. They work either way. */
@Composable
private fun AskToNotify() {
    val context = LocalContext.current
    val songs by LocalAppContainer.current.offline.songs.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val running = songs.values.any { !it.done && !it.failed }
    LaunchedEffect(running) {
        if (running && Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) runCatching { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
}

private fun androidx.navigation.NavDestination.isPage() = hasRoute(LikedRoute::class) || hasRoute(PlaylistRoute::class) || hasRoute(AlbumRoute::class) || hasRoute(ArtistRoute::class) || hasRoute(AddonAlbumRoute::class)
