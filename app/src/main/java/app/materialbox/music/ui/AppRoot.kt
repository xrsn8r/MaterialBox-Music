package app.materialbox.music.ui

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
import androidx.compose.animation.core.animateDpAsState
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
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch

private val tabs = listOf(
    HomeRoute to NavBarItem("Home", Icons.Outlined.Home, Icons.Rounded.Home),
    LibraryRoute to NavBarItem("Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    SettingsRoute to NavBarItem("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
)

@Composable
fun AppRoot(signedIn: Boolean) {
    // Surface sets the default text colour; without it text outside cards would be black.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (signedIn) WithPlaylistTools { Player() } else SignInScreen()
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
    val actions = app.actions
    val entry by app.nav.currentBackStackEntryAsState()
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
    val haze = rememberHazeState()
    val sheet = rememberPlayerSheet()
    val now by container.player.now.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val song = now.songId?.let(rememberSongs())
    LaunchedEffect(now.songId, library.loaded) { if (now.songId == null) sheet.close() }

    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val padding = PaddingValues(bottom = inset + 32.dp + (if (showBar) NavBarControlHeight else 0.dp) + (if (song != null) NavBarControlHeight + 12.dp else 0.dp))
    AskToNotify()
    SkippedNotice()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = constraints.maxHeight.toFloat()
        val hidden by remember { derivedStateOf { sheet.open.value > 0.99f } }
        // The page of an album can have another colour than the app.
        val bar = remember { mutableStateOf<PageBar?>(null) }
        StatusIcons(sheet, bar.value)
        CompositionLocalProvider(LocalHidden provides hidden, LocalPageBar provides bar) { AppPages(app, padding, Modifier.hazeSource(haze).nestedScroll(shrink)) }
        // Nothing is behind the status bar while a page is at its top, so the background goes all the way up.
        val main = destination.tab()
        val clear by remember(main) { derivedStateOf { main != null && app.scrolls.of(main) == 0f } }
        val scrim by animateFloatAsState(if (clear || bar.value?.clear == true) 0f else 1f, label = "scrim")
        val behind by animateColorAsState(bar.value?.page ?: MaterialTheme.colorScheme.background, label = "behind")
        StatusBarScrim(Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = scrim }, behind)

        // Scrolled down, the tabs shrink to one button and the mini-player moves in beside it.
        val beside = compact && showBar
        val side by animateDpAsState(if (beside) NavBarCompactInset else NavBarSideMargin, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "side")
        val bottom by animateDpAsState(inset + if (showBar && !beside) NavBarControlHeight + 24.dp else 12.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "bottom")
        if (showBar) FloatingNavBar(
            tabs.map { it.second }, tab, { app.go(tabs[it].first) }, onSearch, { app.go(SearchRoute) }, haze, Modifier.align(Alignment.BottomCenter),
            compact = beside, onExpand = { compact = false }, lastIndex = lastTab,
        )
        if (song != null) {
            val place = Modifier.align(Alignment.BottomCenter).padding(start = side, end = side, bottom = bottom.coerceAtLeast(0.dp)).fillMaxWidth()
            OverPageTheme(bar.value?.page) { MiniPlayer(now, song, sheet, height, haze, place) }
            if (sheet.shown) NowPlayingPage(now, song, sheet, height, actions)
        }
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

