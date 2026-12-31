package app.materialbox.music.ui

import androidx.navigation.NavGraphBuilder
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.Dp
import app.materialbox.music.data.Film
import app.materialbox.common.sheetBackdrop
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.MutableState
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.NavBackStackEntry
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Smart
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import androidx.compose.runtime.Stable
import androidx.navigation.NavHostController
import app.materialbox.music.AppContainer

// Not private: the serializer looks routes up by reflection, and fails on private ones.
@Serializable internal data object HomeRoute
@Serializable internal data object LibraryRoute
@Serializable internal data object SettingsRoute
@Serializable internal data object SearchRoute
@Serializable internal data object LikedRoute
@Serializable internal data object HistoryRoute
@Serializable internal data object ReleasesRoute
@Serializable internal data object CleanUpRoute
@Serializable internal data object StartFreshRoute
@Serializable internal data class PlaylistRoute(val id: String)
// By name: an enum in a route is looked up by its class name, which the release build changes.
@Serializable internal data class SmartRoute(val kind: String)
@Serializable internal data class RecapRoute(val year: Int)
@Serializable internal data class AlbumRoute(val id: String)
@Serializable internal data class ArtistRoute(val name: String)
@Serializable internal data class SoundtrackRoute(val title: String, val show: Boolean)
@Serializable internal data class DecadeRoute(val from: Int)
@Serializable internal data class AddonAlbumRoute(val addon: String, val kind: String, val id: String, val title: String, val artist: String? = null, val year: Int = 0, val cover: String? = null)

/** Says which song was passed over because it isn't there any more. */
@Composable
internal fun SkippedNotice() {
    val container = LocalAppContainer.current; val toast = rememberToast()
    LaunchedEffect(container) { container.skipped.collect { toast("Skipped ${container.song(it)?.title ?: "a song"}: it isn't available any more") } }
}

/** The app's pages and the ways between them. What's around them, such as the tabs, differs per platform. */
@Stable
class AppNav internal constructor(internal val nav: NavHostController, private val container: AppContainer, internal val scrolls: Scrolls, typed: MutableState<String>) {
    /** What the search field holds. */
    internal var query by typed
    /** Only a search that led somewhere is worth keeping. */
    internal fun searched() { val q = query; container.scope.launch { container.settings.search(q) } }
    internal val spots = CoverSpots()
    internal val front = Front()
    internal var adding by mutableStateOf(false)
    internal var asking by mutableStateOf(false)

    fun go(route: Any) {
        // Home is always at the bottom, with one other place on top of it at most. Choosing the one you're in closes the pages opened there.
        val others = listOf(LibraryRoute, SettingsRoute, SearchRoute).filter { runCatching { nav.getBackStackEntry(it) }.isSuccess }
        if (if (route == HomeRoute) others.isEmpty() else route in others) { nav.popBackStack(route, false); return }
        nav.navigate(route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true; restoreState = true
        }
    }

    private fun openAlbum(route: Any) = spots.opening { nav.navigate(route) { launchSingleTop = true }; nav.currentBackStackEntry?.id }
    fun open(a: AddonAlbum) = openAlbum(AddonAlbumRoute(a.addon, a.kind, a.id, a.title, a.artist, a.year ?: 0, a.coverUrl))

    val actions = Actions(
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
        releases = { nav.navigate(ReleasesRoute) { launchSingleTop = true } },
        history = { nav.navigate(HistoryRoute) { launchSingleTop = true } },
        smart = { nav.navigate(SmartRoute(it.name)) { launchSingleTop = true } },
        recap = { nav.navigate(RecapRoute(it)) { launchSingleTop = true } },
        decade = { nav.navigate(DecadeRoute(it)) { launchSingleTop = true } },
        played = { id -> container.scope.launch { container.settings.playedAlbum(id) } },
    )
}

@Composable
fun rememberAppNav(): AppNav {
    val nav = rememberNavController(); val container = LocalAppContainer.current
    val scrolls = Scrolls(rememberLazyListState(), rememberLazyListState(), rememberLazyGridState(), rememberScrollState())
    val typed = rememberSaveable { mutableStateOf("") }
    return remember(nav) { AppNav(nav, container, scrolls, typed) }
}

/** Where each of the main pages is scrolled to. */
@Stable
internal class Scrolls(val home: LazyListState, val search: LazyListState, library: LazyGridState, val settings: ScrollState) {
    /** That of the part of the library that's open. */
    var library by mutableStateOf(library)
    /** In pixels, or without end once the top of the page is gone. */
    fun of(tab: Tab): Float = when (tab) {
        Tab.HOME -> of(home); Tab.SEARCH -> of(search); Tab.SETTINGS -> settings.value.toFloat()
        Tab.LIBRARY -> if (library.firstVisibleItemIndex > 0) Float.POSITIVE_INFINITY else library.firstVisibleItemScrollOffset.toFloat()
    }
    private fun of(list: LazyListState) = if (list.firstVisibleItemIndex > 0) Float.POSITIVE_INFINITY else list.firstVisibleItemScrollOffset.toFloat()
}

/** Null for pages opened from one of them. */
internal fun NavDestination?.tab(): Tab? = when {
    this == null -> null
    hasRoute(HomeRoute::class) -> Tab.HOME; hasRoute(SearchRoute::class) -> Tab.SEARCH
    hasRoute(LibraryRoute::class) -> Tab.LIBRARY; hasRoute(SettingsRoute::class) -> Tab.SETTINGS
    else -> null
}

/** A main page with its background. On a PC that's behind the side bar too, so it's drawn there. */
@Composable
private fun Main(app: AppNav, tab: Tab, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    if (isPhone && !LocalLiquidGlass.current) Backdrop(tab, { app.scrolls.of(tab) }, only = app.front.pick?.let { rememberPickCover(it) })
    content()
}

/** Home has the pick's cover behind it. Only a phone on its side has no room for that. */
@Composable
private fun Home(app: AppNav, far: Dp, content: @Composable (front: Front?, opening: Boolean) -> Unit) = if (isPhone) PhoneHome(app, content) else FrontTheme(app.front) { Box(Modifier.fillMaxSize()) {
    val front = app.front.takeIf { it.picks.isNotEmpty() }
    if (front != null) WideFrontBackdrop(front, far) { app.scrolls.of(Tab.HOME) }
    content(front, false)
} }

@Composable
private fun PhoneHome(app: AppNav, content: @Composable (front: Front?, opening: Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val glass = LocalLiquidGlass.current; val narrow = maxWidth < FrontWidth && !glass
    val front = app.front.takeIf { narrow && it.picks.isNotEmpty() }
    // The library takes a moment longer than the rest, and Home isn't drawn in parts.
    val opening = narrow && front == null && !state.loaded && state.error == null
    if (opening) FrontBackdrop(app.front) { 0f }
    else if (front != null) FrontBackdrop(front) { app.scrolls.of(Tab.HOME) } else if (!glass) Backdrop(Tab.HOME, { app.scrolls.of(Tab.HOME) })
    content(front, opening)
}

@Composable
fun AppPages(app: AppNav, padding: PaddingValues, modifier: Modifier = Modifier) {
    val nav = app.nav; val spots = app.spots; val actions = app.actions; val open = app::open
    // In the glass style pages push in from the side, and the one below moves away more slowly.
    val glass = LocalLiquidGlass.current; val push = tween<IntOffset>(380, easing = CubicBezierEasing(0.2f, 0.85f, 0.25f, 1f))
    fun fromCover(e: NavBackStackEntry) = spots[e.id] != null
    // The page being left. A page that came from a cover folds into it, and what's underneath stays put.
    val leave: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        if (fromCover(initialState)) ExitTransition.KeepUntilTransitionsFinished
        else if (initialState.destination.isPage()) { if (glass) slideOutHorizontally(push) { it } else slideOutHorizontally { it / 6 } + fadeOut() } else fadeOut()
    }
    val comeBack: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = { if (fromCover(initialState)) EnterTransition.None else if (glass && initialState.destination.isPage()) slideInHorizontally(push) { -it / 4 } else fadeIn() }
    CompositionLocalProvider(LocalCoverSpots provides spots, LocalOpenArtist provides actions.artist) { NavHost(
        nav, HomeRoute, modifier.fillMaxSize().sheetBackdrop(),
        enterTransition = { if (fromCover(targetState)) EnterTransition.None else if (targetState.destination.isPage()) { if (glass) slideInHorizontally(push) { it } else slideInHorizontally { it / 6 } + fadeIn() } else fadeIn() },
        exitTransition = { if (fromCover(targetState)) ExitTransition.KeepUntilTransitionsFinished else if (glass && targetState.destination.isPage()) slideOutHorizontally(push) { -it / 4 } else fadeOut() },
        popEnterTransition = comeBack, popExitTransition = leave,
        // The same for a back swipe, which moves them along with the finger.
        predictivePopEnterTransition = { comeBack() }, predictivePopExitTransition = { leave() },
    ) {
        page<HomeRoute> { Home(app, padding.farSide) { front, opening -> Beside(padding) { HomeScreen(it, actions, app.scrolls.home, open, front, opening) { app.go(SettingsRoute) } } } }
        page<LibraryRoute> { Main(app, Tab.LIBRARY) { Beside(padding) { LibraryScreen(it, actions, app.scrolls.library) { g -> app.scrolls.library = g } } } }
        page<SettingsRoute> { Main(app, Tab.SETTINGS) { Beside(padding) { SettingsScreen(it, app.scrolls.settings, { nav.navigate(StartFreshRoute) { launchSingleTop = true } }) { nav.navigate(CleanUpRoute) { launchSingleTop = true } } } } }
        page<SearchRoute> { Main(app, Tab.SEARCH) { Beside(padding) { SearchScreen(it, actions, app, open) } } }
        page<DecadeRoute> { DecadeScreen(it.toRoute<DecadeRoute>().from, padding, actions) { nav.popBackStack() } }
        composable<AlbumRoute> { e -> FromCover(spots[e.id]) { AlbumScreen(e.toRoute<AlbumRoute>().id, padding, actions) { nav.popBackStack() } } }
        page<SoundtrackRoute> { e -> val r = e.toRoute<SoundtrackRoute>(); Beside(padding) { SoundtrackScreen(Film(r.title, r.show), it, actions, open, { q -> app.query = q; app.go(SearchRoute) }) { nav.popBackStack() } } }
        page<LikedRoute> { LikedScreen(padding, actions) { nav.popBackStack() } }
        page<HistoryRoute> { Beside(padding) { ListeningScreen(it, actions, open) { nav.popBackStack() } } }
        page<ReleasesRoute> { Beside(padding) { NewReleasesScreen(it, actions, open) { nav.popBackStack() } } }
        page<StartFreshRoute> { Beside(padding) { StartFreshScreen(it) { nav.popBackStack() } } }
        page<CleanUpRoute> { Beside(padding) { CleanUpScreen(it, actions) { nav.popBackStack() } } }
        page<SmartRoute> { entry -> SmartScreen(Smart.entries.first { it.name == entry.toRoute<SmartRoute>().kind }, padding, actions) { nav.popBackStack() } }
        page<RecapRoute> { RecapScreen(it.toRoute<RecapRoute>().year, padding, actions) { nav.popBackStack() } }
        page<PlaylistRoute> { PlaylistScreen(it.toRoute<PlaylistRoute>().id, padding, actions) { nav.popBackStack() } }
        composable<AddonAlbumRoute> { e -> val r = e.toRoute<AddonAlbumRoute>(); FromCover(spots[e.id]) { AddonAlbumScreen(AddonAlbum(r.addon, r.kind, r.id, r.title, r.artist, r.year.takeIf { y -> y > 0 }, r.cover), padding, actions, open) { nav.popBackStack() } } }
        page<ArtistRoute> { ArtistScreen(it.toRoute<ArtistRoute>().name, padding, actions, open) { nav.popBackStack() } }
    } }
}

private inline fun <reified T : Any> NavGraphBuilder.page(noinline content: @Composable (NavBackStackEntry) -> Unit) = composable<T> { e -> GlassPage { content(e) } }

/** Sheets that can be opened from anywhere. */
@Composable
fun AppSheets(app: AppNav) {
    val container = LocalAppContainer.current
    val incoming by container.incoming.collectAsStateWithLifecycle()
    val film by container.film.collectAsStateWithLifecycle()
    LaunchedEffect(film) { film?.let { container.remember(it); app.nav.navigate(SoundtrackRoute(it.title, it.show)); container.film.value = null } }
    WatchArrivals()
    if (app.asking) AskSheet(app.actions.playlist) { app.asking = false }
    if (app.adding || incoming != null) key(incoming) { AddMusicSheet(incoming, app.actions.playlist) { app.adding = false; container.incoming.value = null } }
}

private fun NavDestination.isPage() = hasRoute(SoundtrackRoute::class) || hasRoute(DecadeRoute::class) || hasRoute(LikedRoute::class) || hasRoute(HistoryRoute::class) || hasRoute(ReleasesRoute::class) || hasRoute(CleanUpRoute::class) || hasRoute(StartFreshRoute::class) || hasRoute(SmartRoute::class) || hasRoute(RecapRoute::class) || hasRoute(PlaylistRoute::class) || hasRoute(AlbumRoute::class) || hasRoute(ArtistRoute::class) || hasRoute(AddonAlbumRoute::class)
