package app.materialbox.music.ui

import app.materialbox.music.data.Smart
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.materialbox.music.data.Listening
import kotlinx.coroutines.delay
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Album
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Owned
import app.materialbox.common.UpdateState
import kotlinx.coroutines.launch

@Composable
internal fun HomeScreen(padding: PaddingValues, actions: Actions, list: LazyListState, onAddonAlbum: (AddonAlbum) -> Unit = {}, /** The picks at the top. Without them there are tiles. */ front: Front? = null, /** Only the title for now. */ opening: Boolean = false, onSettings: () -> Unit = {}) {
    val container = LocalAppContainer.current; val glass = LocalLiquidGlass.current
    var part by rememberSaveable { mutableStateOf(HomePart.HOME) }
    val made by container.made.collectAsStateWithLifecycle()
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val recent = remember(state.albums, prefs?.recent) { prefs?.recent.orEmpty().mapNotNull(state::album) }
    val added = remember(state.albums) { state.albums.filter { it.id != MusicParser.LOOSE }.take(20) }
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val pinned = playlists.filter { it.pinned == true }
    val quick = front?.picks?.mapNotNull { it.album } ?: remember(recent, added, pinned.size, liked.isEmpty()) { (recent + added).distinctBy { it.id }.take(8 - pinned.size - if (liked.isEmpty()) 0 else 1) }
    // Rows further down only show what isn't at the top already.
    val shown = if (isPhone || front == null) quick.toSet() else setOfNotNull(front.pick?.album)
    val earlier = remember(recent, shown) { recent - shown }
    val new = remember(added, shown) { added - shown }
    val pages by container.history.pages.collectAsStateWithLifecycle()
    val week by produceState(emptyList<Album>(), pages, state.albums) {
        // Those that can be opened: an album of an addon that was removed can't.
        value = withContext(Dispatchers.Default) { Listening.since(System.currentTimeMillis() - 7 * 24 * 60 * 60_000L, pages, state).albums.map { it.what }.filter { state.album(it.id) != null }.take(NUMBERED) }
    }
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val addons = remember(installed) { installed.filter { it.on } }
    val owned = remember(state.albums) { Owned(state.albums) }
    val found by container.discovery.found.collectAsStateWithLifecycle()
    val looking by container.discovery.busy.collectAsStateWithLifecycle()
    val discover = remember(found, owned, addons) { found.toShow(owned, addons) }
    LaunchedEffect(addons, state.loaded) { if (addons.isNotEmpty() && state.loaded) container.scope.launch { container.discover() } }
    LaunchedEffect(state.loaded, prefs?.findCovers) { if (state.loaded) container.scope.launch { container.lookForReleases() } }
    // Dozens of artists take a while, so that goes on by itself.
    Refreshable(state, also = { container.scope.launch { container.lookForReleases(60 * 60_000L) }; if (addons.isNotEmpty()) container.discover(force = true) }) {
        LazyColumn(Modifier.fillMaxSize(), list, padding) {
            if (glass) {
                item("head") { GlassHead(actions, onSettings) }
                val parts = listOfNotNull(HomePart.HOME, HomePart.EXPLORE.takeIf { !discover.isEmpty || looking }, HomePart.PLAYLISTS)
                val shownPart = part.takeIf { it in parts } ?: HomePart.HOME
                item("parts") { Pills(parts.map { it to it.label }, shownPart) { part = it } }
                item("news") { Column(Modifier.padding(top = 12.dp)) { UpdateNotice(); Arrivals(state.arriving, Modifier.padding(horizontal = 16.dp)) } }
                when (shownPart) {
                    HomePart.HOME -> {
                        if (state.albums.isEmpty()) item("none") { NoLibrary(state, actions) }
                        else state.error?.let { item("error") { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
                        ownMusic(state, recent, week, added, listOf(Smart.REPEAT, Smart.NEW).firstNotNullOfOrNull { s -> made?.lists?.get(s)?.takeIf { it.isNotEmpty() }?.let { s.title to it.map { p -> p.song } } }, state.album(MusicParser.LOOSE)?.songs.orEmpty(), actions)
                    }
                    HomePart.EXPLORE -> {
                        item("releases") { NewReleasesRow(actions, owned, onAddonAlbum) }
                        each(discover.rows, key = { "discover:${it.title}" }) { AddonAlbums(it.title, it.albums, onAddonAlbum) }
                        if (discover.isEmpty) item("looking") { Busy() }
                        item("songs") { SongColumns("Songs to discover", discover.songs, state, actions) }
                    }
                    HomePart.PLAYLISTS -> {
                        if (playlists.isNotEmpty() || liked.isNotEmpty()) item("mine") { PlaylistCards(playlists, liked.size, actions) }
                        item("for you") { ForYou(actions) }
                        item("ask") { AskRow(state.albums, actions) }
                    }
                }
                return@LazyColumn
            }
            if (opening) {
                item { ScreenTitle("Home", Modifier.belowStatusBar().padding(horizontal = 16.dp)) { RefreshButton(); HistoryButton(actions); AddButton(actions) }; LateLoading(Modifier.height(320.dp)) }
                return@LazyColumn
            }
            item {
                val title = @Composable { ScreenTitle("Home", Modifier.padding(horizontal = 16.dp)) { RefreshButton(); HistoryButton(actions); AddButton(actions) } }
                Column(if (front == null) Modifier.belowStatusBar() else Modifier) {
                    if (front != null) { if (isPhone) FrontPager(front, actions, title) else WideFront(front, actions, title); FrontCards(front, actions, if (isPhone) 146.dp else 172.dp * roomFactor()); Spacer(Modifier.height(16.dp)) } else title()
                    if (front == null && (liked.isNotEmpty() || pinned.isNotEmpty() || quick.isNotEmpty())) Shortcuts(liked.isNotEmpty(), pinned, quick, actions, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                    if (front == null && (state.albums.isNotEmpty() || addons.isNotEmpty())) AskRow(state.albums, actions)
                    UpdateNotice()
                    Arrivals(state.arriving, Modifier.padding(horizontal = 16.dp))
                    if (state.albums.isEmpty()) NoLibrary(state, actions)
                    else {
                        if (state.error != null) Text(state.error!!, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (week.size >= NUMBERED_LEAST) NumberedRow("Your week", week, actions.album)
                        if (earlier.isNotEmpty()) AlbumRow("Recently played", earlier, actions)
                        else if (new.isNotEmpty()) AlbumRow("New in your TorBox", new, actions)
                    }
                }
            }
            item("for you") { ForYou(actions) }
            item("releases") { NewReleasesRow(actions, owned, onAddonAlbum) }
            if (earlier.isNotEmpty() && new.isNotEmpty()) item { AlbumRow("New in your TorBox", new, actions) }
            each(discover.rows, key = { "discover:${it.title}" }) { AddonAlbums(it.title, it.albums, onAddonAlbum) }
            if (discover.isEmpty && looking) item("looking") { RowTitle("Discover"); Busy() }
            addonSongs("Songs to discover", discover.songs, actions)
            state.album(MusicParser.LOOSE)?.let { singles ->
                item { RowTitle("Singles") }
                each(singles.songs.take(8), key = { it.id }) { song -> CoverSongRow(song, null, { actions.play(singles.songs, singles.songs.indexOf(song), false) }, null) }
            }
        }
    }
}

/** Only when it takes a while: a blink of it would be one more thing that changes. */
@Composable
private fun LateLoading(modifier: Modifier) = Box(modifier) {
    val late by produceState(false) { delay(700); value = true }
    if (late) LoadingBox()
}

/** Asking for a playlist, and playing anything at all. */
@Composable
private fun AskRow(albums: List<Album>, actions: Actions) = Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Surface(actions.ask, Modifier.weight(1f).height(56.dp), shape = CircleShape, color = seeThrough()) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
            Text("Describe a playlist", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
    if (albums.isEmpty()) return@Row
    FilledIconButton({ actions.play(albums.flatMap { it.songs }, 0, true) }, Modifier.size(56.dp)) { Icon(Icons.Rounded.Shuffle, "Shuffle everything") }
}

/** A slim card at the top of Home when there's a newer version. */
@Composable
private fun UpdateNotice() {
    val updates = LocalAppContainer.current.updates
    val found = (updates.state.collectAsStateWithLifecycle().value as? UpdateState.Available)?.takeIf { !it.dismissed } ?: return
    Surface(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Version ${found.update.version} is ready", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            FilledTonalButton({ updates.install(found.update) }) { Text("Update") }
            IconButton({ updates.dismiss() }) { Icon(Icons.Rounded.Close, "Later") }
        }
    }
}
