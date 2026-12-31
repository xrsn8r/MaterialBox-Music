package app.materialbox.music.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.derivedStateOf
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch

private val tabs = listOf(
    HomeRoute to DockItem("Home", Icons.Outlined.Home, Icons.Rounded.Home),
    SearchRoute to DockItem("Search", Icons.Rounded.Search, Icons.Rounded.Search),
    LibraryRoute to DockItem("Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    SettingsRoute to DockItem("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
)
private val glassTabs = listOf(tabs[0], tabs[2])

@Composable
fun AppRoot(signedIn: Boolean) {
    // Surface sets the default text colour; without it text outside cards would be black.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val whole = if (LocalLiquidGlass.current) rememberLiquidSource() else null
        CompositionLocalProvider(LocalLiquidApp provides whole) { if (signedIn) WithPlaylistTools { Player() } else SignInScreen() }
    }
}

@Composable
private fun Player() {
    val app = rememberAppNav()
    FrontTheme(app.front) { Player(app) }
}

@Composable
private fun Player(app: AppNav) {
    val container = LocalAppContainer.current
    val entry by app.nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val tab = tabs.indexOfFirst { destination?.hasRoute(it.first::class) == true }
    val searching = destination?.hasRoute(SearchRoute::class) == true
    var folded by remember { mutableStateOf(false) }
    LaunchedEffect(entry?.id) { folded = false }
    val fold = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6f) folded = true else if (available.y > 6f) folded = false
                return Offset.Zero
            }
        }
    }
    val haze = rememberHazeState(); val glass = LocalLiquidGlass.current; val pages = rememberLiquidSource(); val whole = LocalLiquidApp.current
    val sheet = rememberPlayerSheet()
    val now by container.player.now.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val song = now.songId?.let(rememberSongs())
    val film by container.film.collectAsStateWithLifecycle()
    LaunchedEffect(film) { if (film != null) sheet.close() }
    LaunchedEffect(now.songId, library.loaded) { if (now.songId == null) sheet.close() }

    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val keys = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val padding = PaddingValues(bottom = inset + (if (glass) liquidDockHeight(song != null) else dockHeight(searching || song != null)) + 20.dp)
    AskToNotify()
    SkippedNotice()
    OfferAccount()
    BoxWithConstraints(Modifier.fillMaxSize().then(if (glass && whole != null) Modifier.liquidSource(whole, always = false) else Modifier)) {
        val height = constraints.maxHeight.toFloat()
        val hidden by remember { derivedStateOf { sheet.open.value > 0.99f } }
        // The page of an album has the shade of its cover.
        val bar = remember { mutableStateOf<PageBar?>(null) }
        StatusIcons(sheet)
        CompositionLocalProvider(LocalHidden provides hidden, LocalPageBar provides bar) { AppPages(app, padding, (if (glass) Modifier.liquidSource(pages) else Modifier.hazeSource(haze)).nestedScroll(fold)) }
        // Nothing is behind the status bar while a page is at its top, so the background goes all the way up.
        val main = destination.tab()
        val clear by remember(main) { derivedStateOf { main != null && app.scrolls.of(main) == 0f } }
        val scrim by animateFloatAsState(if (clear || bar.value?.clear == true) 0f else 1f, label = "scrim")
        val behind by animateColorAsState(bar.value?.page ?: MaterialTheme.colorScheme.background, label = "behind")
        // Glass pages have buttons up there, and their own way to show what slides below them.
        if (!glass) StatusBarScrim(Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = scrim }, behind)

        val focus = LocalFocusManager.current
        val typing = searching && keys > inset
        val place = Modifier.align(Alignment.BottomCenter).padding(start = DockMargin, end = DockMargin, bottom = (if (typing) keys else inset) + DockMargin)
        val search: @Composable () -> Unit = { DockSearch(app.query, { app.query = it }, { focus.clearFocus(); app.searched() }, song?.takeIf { typing || !glass }?.let { { DockCover(it, sheet) } }, line = !glass) }
        // Settings opens from Home there, and other pages belong to the tab they were opened from.
        val here = glassTabs.indexOfFirst { destination?.hasRoute(it.first::class) == true }; var at by rememberSaveable { mutableIntStateOf(0) }
        if (here >= 0 && here != at) SideEffect { at = here }
        if (glass) LiquidDock(
            glassTabs.map { it.second }, at, { focus.clearFocus(); app.go(glassTabs[it].first) }, pages, folded, searching, { folded = false }, { app.go(SearchRoute) }, place,
            field = search, player = song?.takeIf { !typing }?.let { { small -> DockPlayer(now, it, sheet, height, liquid = true, small = small) } },
        ) else Dock(
            tabs.map { it.second }, tab, { focus.clearFocus(); app.go(tabs[it].first) }, haze, folded || typing, place,
            top = when {
                searching -> search
                song != null -> ({ DockPlayer(now, song, sheet, height) })
                else -> null
            },
        )
        if (song != null && sheet.shown) NowPlayingPage(now, song, sheet, height, app.actions)
    }
    AppSheets(app)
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

