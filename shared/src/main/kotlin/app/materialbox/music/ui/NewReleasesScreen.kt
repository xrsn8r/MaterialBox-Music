package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Release
import app.materialbox.music.data.nameKey
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch

/** Opens a release where it can be played: your own album, or an addon's. Without either there's still the artist's page. */
internal class Opening(val looking: Release?, val open: (Release) -> Unit)

@Composable
internal fun rememberOpening(actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit): Opening {
    val container = LocalAppContainer.current; val scope = rememberCoroutineScope(); val say = rememberToast()
    var looking by remember { mutableStateOf<Release?>(null) }
    return Opening(looking) { r ->
        val mine = container.library.state.value.albums.firstOrNull { nameKey(it.title, it.artist) == nameKey(r.title, r.artist) }
        when {
            mine != null -> actions.album(mine)
            container.addons.installed.value.none { it.on } -> actions.artist(r.artist)
            looking == null -> { looking = r; scope.launch { try { container.findAlbum(r)?.let(onAddonAlbum) ?: say("None of your addons have “${r.title}” yet") } finally { looking = null } } }
        }
    }
}

/** What you don't have yet, on Home. */
@Composable
internal fun NewReleasesRow(actions: Actions, owned: Owned, onAddonAlbum: (AddonAlbum) -> Unit) {
    val container = LocalAppContainer.current
    val found by container.newReleases.found.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val new = remember(found, owned) { found.filter { it !in owned }.take(ON_HOME) }
    if (new.isEmpty() || prefs?.findCovers != true) return
    val opening = rememberOpening(actions, onAddonAlbum)
    Column(Modifier.padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { RowTitle("New releases") }
            TextButton(actions.releases) { Text("See all") }
        }
        SideRow { items(new, key = { "${it.artist} ${it.title} ${it.full}" }) { r -> ReleaseCard(r, r.artist, opening.looking == r) { opening.open(r) } } }
    }
}
private const val ON_HOME = 12

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ReleaseCard(r: Release, line: String, looking: Boolean, onOpen: () -> Unit) = Box {
    AlbumCard(r.shown(line), onOpen, Modifier.width(cardSide()))
    if (looking) Box(Modifier.size(cardSide()).clip(MaterialTheme.shapes.large).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) { LoadingIndicator(color = Color.White) }
}

internal fun Release.shown(line: String) = Album("${Addons.PREFIX}release:$title:$line", title, line, year, emptyList(), coverUrl = coverUrl)

/** Everything from the last three months, also what you already have. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NewReleasesScreen(padding: PaddingValues, actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val found by container.newReleases.found.collectAsStateWithLifecycle()
    val busy by container.newReleases.busy.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val owned = remember(library.albums) { Owned(library.albums) }
    val opening = rememberOpening(actions, onAddonAlbum)
    val today = remember { LocalDate.now() }
    val parts = remember(found, today) { found.groupBy { r -> When.entries.first { ChronoUnit.DAYS.between(r.day, today) < it.days } } }
    LaunchedEffect(Unit) { container.scope.launch { container.lookForReleases() } }
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), contentPadding = padding) {
        item("title") { ScreenTitle("New releases", Modifier.padding(horizontal = 16.dp), onBack) }
        if (found.isEmpty()) item("none") { if (busy) Busy() else Message("Nothing new yet", "Albums and singles from the last three months show up here, by the artists you play most, starred or have albums of.") }
        When.entries.forEach { part ->
            val all = parts[part] ?: return@forEach
            item(part.name) { RowTitle(part.label) }
            items(all, key = { "${it.artist} ${it.title} ${it.full}" }) { r ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { opening.open(r) }.heightIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Cover(r.shown(""), Modifier.size(64.dp), MaterialTheme.shapes.medium)
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.artist, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(if (r.full) "Album" else "Single or EP", r.day?.let { day(it, today) }, "In your library".takeIf { r in owned }).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (opening.looking == r) LoadingIndicator(Modifier.size(32.dp))
                }
            }
        }
        if (found.isNotEmpty() && busy) item("busy") { Text("Still looking…", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private enum class When(val label: String, val days: Long) { WEEK("This week", 7), MONTH("This month", 30), EARLIER("Earlier", Long.MAX_VALUE) }

internal fun day(d: LocalDate, today: LocalDate) = when (ChronoUnit.DAYS.between(d, today)) { 0L -> "Today"; 1L -> "Yesterday"; else -> d.format(DateTimeFormatter.ofPattern("d MMMM")) }
