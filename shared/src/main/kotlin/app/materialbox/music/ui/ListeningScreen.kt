package app.materialbox.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Album
import app.materialbox.music.data.Liked
import app.materialbox.music.data.Listening
import app.materialbox.music.data.Recap
import app.materialbox.music.data.Smart
import app.materialbox.music.data.Release
import app.materialbox.music.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private enum class Span(val label: String) {
    WEEK("7 days"), MONTH("30 days"), YEAR("This year"), ALL("All time");

    fun start(): Long = when (this) {
        WEEK -> System.currentTimeMillis() - 7 * DAY
        MONTH -> System.currentTimeMillis() - 30 * DAY
        YEAR -> LocalDate.now().withDayOfYear(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        ALL -> 0
    }
}
private const val DAY = 24 * 60 * 60_000L
private const val SHORT = 5

/** What you listened to, and what most of all. */
@Composable
internal fun ListeningScreen(padding: PaddingValues, actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val pages by container.history.pages.collectAsStateWithLifecycle()
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val addons by container.addons.installed.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    var allSongs by rememberSaveable { mutableStateOf(false) }
    var allLatest by rememberSaveable { mutableStateOf(false) }
    val listening by produceState<Listening?>(null, pages, state.albums, span) { value = withContext(Dispatchers.Default) { Listening.since(span.start(), pages, state) } }
    val made by container.made.collectAsStateWithLifecycle()
    val years by produceState(emptyList<Int>(), pages) { value = withContext(Dispatchers.Default) { Recap.years(pages) } }
    val where = remember(state.songs, addons, saved) { Liked.whereabouts(state.songs, addons, saved.filterValues { it.done }.keys) }
    val scope = rememberCoroutineScope(); val toast = rememberToast()
    fun open(a: Album) {
        if (state.album(a.id) != null) return actions.album(a)
        scope.launch { container.findAlbum(Release(a.title, a.artist.orEmpty(), true, a.year, a.coverUrl))?.let(onAddonAlbum) ?: toast("Couldn't find “${a.title}”") }
    }

    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), contentPadding = padding) {
        item("title") { ScreenTitle("Listening history", Modifier.padding(horizontal = 16.dp), onBack) }
        if (pages.isEmpty()) {
            item("none") {
                if (prefs?.history == false) Message("It's turned off", "Turn it on under Settings → Playback, and your most played music shows up here.")
                else Message("Nothing here yet", "A song counts once you've heard half of it. What you play from now on shows up here.")
            }
            return@LazyColumn
        }
        if (years.isNotEmpty()) item("years") {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                val covers = rememberCoversOf(made?.lists?.get(Smart.MOST).orEmpty().map { it.song }, state, 3)
                YearCard(years.first(), covers, Modifier.fillMaxWidth().height(136.dp), columns = 3) { actions.recap(years.first()) }
                if (years.size > 1) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { years.drop(1).forEach { y -> FilledTonalButton({ actions.recap(y) }) { Text("$y") } } }
            }
        }
        item("spans") {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Span.entries.forEach { FilterChip(span == it, { span = it }, { Text(it.label) }, shape = CircleShape) }
            }
        }
        val l = listening ?: return@LazyColumn
        if (l.plays == 0) { item("quiet") { Message("Nothing played", "Not in this time, at least. Try a longer one.") }; return@LazyColumn }
        item("sum") { Text("${plays(l.plays)}  ·  ${length(l.ms)}", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }

        val songs = l.songs.map { where(it.what) to it.plays }
        songRows("Songs", songs.map { it.first }, allSongs, { allSongs = true }, actions, state::album) { i, s -> listOfNotNull(s.artist, plays(songs[i].second)).joinToString("  ·  ") }
        if (l.artists.isNotEmpty()) item("artists") {
            RowTitle("Artists")
            SideRow(Modifier.padding(bottom = 8.dp)) {
                items(l.artists.take(20), key = { it.what }) { a ->
                    Column(Modifier.width(112.dp).clip(MaterialTheme.shapes.large).clickable { actions.artist(a.what) }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Cover(state.album(a.last.albumId), Modifier.size(104.dp), CircleShape, a.last)
                        Text(a.what, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(plays(a.plays), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (l.albums.isNotEmpty()) item("albums") {
            RowTitle("Albums")
            SideRow(Modifier.padding(bottom = 8.dp)) { items(l.albums.take(20), key = { "${it.what.id} ${it.what.title}" }) { AlbumCard(it.what, { open(it.what) }, Modifier.width(152.dp)) } }
        }
        songRows("Recently played", l.latest.map { where(it.song) }, allLatest, { allLatest = true }, actions, state::album) { i, s -> listOfNotNull(s.artist, moment(l.latest[i].at)).joinToString("  ·  ") }
    }
}

private fun LazyListScope.songRows(title: String, songs: List<Pair<Song, Boolean>>, all: Boolean, onAll: () -> Unit, actions: Actions, album: (String?) -> Album?, line: (Int, Song) -> String) {
    val playable = songs.filter { it.second }.map { it.first }.distinctBy { it.id }
    item(title) { RowTitle(title) }
    itemsIndexed(if (all) songs else songs.take(SHORT), key = { i, _ -> "$title $i" }) { i, (song, there) ->
        val of = album(song.albumId)
        SongRow(
            song, { if (there) actions.play(playable, playable.indexOfFirst { it.id == song.id }, false) }, Modifier.alpha(if (there) 1f else 0.5f),
            subtitle = line(i, song), onAlbum = of?.let { { actions.album(it) } }, playable = there,
        ) { Cover(of, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }
    }
    if (!all && songs.size > SHORT) item("$title all") { TextButton(onAll, Modifier.padding(horizontal = 4.dp)) { Text("Show all") } }
    item("$title end") { Spacer(Modifier.height(12.dp)) }
}

internal fun plays(n: Int) = if (n == 1) "1 play" else "$n plays"

internal fun length(ms: Long): String {
    val minutes = (ms + 30_000) / 60_000; val hours = minutes / 60
    return when { hours >= 100 -> "$hours hours"; hours > 0 -> "$hours h ${minutes % 60} min"; else -> "$minutes min" }
}

private fun moment(at: Long): String {
    val then = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()); val today = LocalDate.now()
    val day = when (then.toLocalDate()) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> then.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
    return "$day, ${then.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))}"
}

/** For the settings. */
@Composable
internal fun ClearHistory() {
    val container = LocalAppContainer.current
    val pages by container.history.pages.collectAsStateWithLifecycle()
    val sync by container.sync.state.collectAsStateWithLifecycle()
    var ask by remember { mutableStateOf(false) }
    if (pages.isNotEmpty()) FilledTonalButton({ ask = true }) { Text("Clear history") }
    if (ask) AlertDialog(
        { ask = false }, title = { Text("Clear your listening history?") },
        text = { Text("All ${plays(pages.sumOf { it.plays.size })} are forgotten" + if (sync.profile != null) ", on your other devices too." else ".") },
        confirmButton = { TextButton({ ask = false; container.history.clear() }) { Text("Clear") } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancel") } },
    )
}
