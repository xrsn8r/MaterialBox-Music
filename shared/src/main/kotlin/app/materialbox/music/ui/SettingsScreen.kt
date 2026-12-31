package app.materialbox.music.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import app.materialbox.music.data.AppStyle
import app.materialbox.common.pureBlack
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Quality
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.Crossfade
import app.materialbox.common.UpdateState
import app.materialbox.music.update.Updates
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(padding: PaddingValues, scroll: ScrollState = rememberScrollState(), onStartFresh: () -> Unit = {}, onCleanUp: () -> Unit = {}) {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val airlock by container.airlock.state.collectAsStateWithLifecycle()
    val addons by container.addons.installed.collectAsStateWithLifecycle()
    val sync by container.sync.state.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    val brainz by container.brainz.state.collectAsStateWithLifecycle()
    val update by container.updates.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(scroll).wrapContentWidth().widthIn(max = 720.dp).belowStatusBar().padding(horizontal = 16.dp).padding(padding)) {
        ScreenTitle("Settings") { FamilyApps(sync.profile) }
        listOf(
            Group("Appearance", Icons.Rounded.Palette, if (prefs?.style == AppStyle.GLASS) AppStyle.GLASS.label else listOfNotNull(prefs?.theme?.label, "Pure black".takeIf { prefs?.pureBlack == true }).joinToString()) { LookSettings() },
            Group("TorBox", Icons.Rounded.CloudQueue, if (library.refreshing) "Looking for new music…" else library.error ?: airlock.problem ?: libraryLine(library)) { TorBoxSettings(onStartFresh, onCleanUp) },
            Group("Addons", Icons.Rounded.Extension, when {
                addons.isEmpty() -> "None yet"
                addons.none { it.on } -> "Off"
                else -> addons.filter { it.on }.joinToString { it.name }
            }) { AddonSettings() },
            Group("Playback", Icons.Rounded.GraphicEq, "Quality, Automix, even volume, equalizer") { PlaybackSettings() },
            Group("Covers and lyrics", Icons.Rounded.Lyrics, "Where they come from, artist signatures") { DetailSettings() },
            Group("AI", Icons.Rounded.AutoAwesome, if (prefs?.aiKey == null) "Not set up" else prefs?.aiModel?.name ?: "No model yet") { AiSetup() },
            Group("Downloads and storage", Icons.Rounded.Download, saved.values.count { it.done }.let { if (it == 0) "Nothing downloaded yet" else "${songCount(it)} on this $thisDevice" }) { StorageSettings() },
            Group("Sync", Icons.Rounded.Sync, when {
                !sync.signedIn -> "Off"
                sync.profile == null -> "Choose a profile"
                sync.locked -> "Needs your sync key"
                else -> sync.error ?: "On"
            }) { SyncSettings() },
            Group("ListenBrainz", Icons.Rounded.CellTower, if (prefs?.brainzToken == null) "Keep a record of what you play" else brainz.problem ?: "Connected as ${prefs?.brainzUser ?: "you"}", alert = brainz.problem != null) { ListenBrainzSettings() },
            Group("Updates", Icons.Rounded.SystemUpdateAlt, updateLine(update), alert = update is UpdateState.Available || update is UpdateState.NeedsPermission) { UpdateDetails(update, container.updates) },
        ).forEach { key(it.title) { Folder(it) } }
    }
}

private class Group(val title: String, val icon: ImageVector, /** How things stand, without opening it. */ val line: String, val alert: Boolean = false, val content: @Composable ColumnScope.() -> Unit)

private fun libraryLine(state: LibraryState) = "${songCount(state.songs.size)} in ${state.albums.size} albums"

/** A row that opens in place. */
@Composable
private fun Folder(group: Group) {
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "arrow")
    val view = remember { BringIntoViewRequester() }; val scope = rememberCoroutineScope(); var size by remember { mutableStateOf(IntSize.Zero) }
    val under = with(LocalDensity.current) { 160.dp.toPx() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(view).onSizeChanged { size = it }) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") {
                open = !open
                // Once it's open. The small player and the bar cover the bottom of the page.
                if (open) scope.launch { delay(350); view.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + under)) }
            }.heightIn(min = 68.dp).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (LocalLiquidGlass.current) Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium), Alignment.Center) { Icon(group.icon, null, Modifier.size(20.dp)) }
            else Icon(group.icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(group.title, style = MaterialTheme.typography.titleMedium)
                Text(group.line, style = MaterialTheme.typography.bodyMedium, color = if (group.alert) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = turn }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(top = 4.dp, bottom = 16.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(seeThrough()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = group.content)
        }
    }
}

/** A name for some settings within a group. */
@Composable
private fun Part(title: String) = Text(title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun TorBoxSettings(onStartFresh: () -> Unit, onCleanUp: () -> Unit) {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.library.state.collectAsStateWithLifecycle()
    val airlock by container.airlock.state.collectAsStateWithLifecycle()
    var signOut by remember { mutableStateOf(false) }
    if (state.refreshing || state.error != null || airlock.problem != null) Note(state.error ?: libraryLine(state))
    Setting("Keep my music in Airlock", "TorBox deletes music nobody played for 30 days, except what's in your Airlock. How much fits depends on your plan", prefs?.airlock == true) { container.keepInAirlock(it) }
    if (prefs?.airlock == true || airlock.problem != null || airlock.left != null) Note(when {
        airlock.left != null -> "Emptying the Airlock: ${airlock.left} to go"
        airlock.problem != null -> "${airlock.problem} ${airlock.kept} of ${airlock.total} music downloads are in it."
        airlock.moving -> "Moving your music: ${airlock.kept} of ${airlock.total}"
        airlock.total == 0 -> "Your music is put there as soon as it's in TorBox."
        else -> "${airlock.kept} of ${airlock.total} music downloads are in it. New ones follow by themselves."
    })
    var emptying by remember { mutableStateOf(false) }
    if (airlock.locked > 0 && airlock.left == null) Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { emptying = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Empty the Airlock", style = MaterialTheme.typography.bodyLarge); Note("${airlock.locked} downloads take up ${fileSize(airlock.bytes)}") }
    }
    if (emptying) AlertDialog(
        { emptying = false }, title = { Text("Empty the Airlock?") },
        text = { Text("This takes out everything, also films and series: ${airlock.locked} downloads, ${fileSize(airlock.bytes)}. It all stays in TorBox, but TorBox deletes what nobody uses for 30 days. New music isn't put in any more until you turn that on again.") },
        confirmButton = { TextButton({ emptying = false; container.airlock.empty() }) { Text("Empty it") } },
        dismissButton = { TextButton({ emptying = false }) { Text("Cancel") } },
    )
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onCleanUp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Clean up", style = MaterialTheme.typography.bodyLarge); Note("Finds albums you have twice, or that miss songs or details") }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onStartFresh).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Start fresh", style = MaterialTheme.typography.bodyLarge); Note("Deletes all your music from TorBox. You see what goes first") }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ container.scope.launch { container.library.refresh(thorough = true) } }, enabled = !state.refreshing) { Text("Refresh library") }
        TextButton({ signOut = true }) { Text("Sign out") }
    }
    if (signOut) AlertDialog(
        { signOut = false }, title = { Text("Sign out of TorBox?") },
        text = { Text("Your music stays in TorBox. This $thisDevice forgets your library and removes your downloads.") },
        confirmButton = { TextButton({ signOut = false; container.scope.launch { container.signOut() } }) { Text("Sign out") } },
        dismissButton = { TextButton({ signOut = false }) { Text("Cancel") } },
    )
}

@Composable
private fun PlaybackSettings() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val equalizer by container.sound.equalizer.collectAsStateWithLifecycle()
    var shaping by remember { mutableStateOf(false) }
    if (shaping) EqualizerSheet { shaping = false }
    Part("Quality")
    Note("For songs from addons, where there's a choice. A song in TorBox is one file and always plays as it is. Only this $thisDevice uses these, and your other devices keep their own.")
    if (isPhone) {
        QualityPicker("On Wi-Fi", prefs?.quality) { container.settings.setQuality(it) }
        QualityPicker("On mobile data", prefs?.mobileQuality) { container.settings.setMobileQuality(it) }
    } else QualityPicker("Playing", prefs?.quality) { container.settings.setQuality(it) }
    QualityPicker("Downloads", prefs?.downloadQuality) { container.settings.setDownloadQuality(it) }
    Note("With Lossless, your other addons are asked too when one only has a smaller file. If none has it, the closest one plays. A change starts with the next song.")
    Part("Sound")
    Setting("Even volume", "Plays quiet and loud songs about equally loud. An album keeps its own quiet and loud songs", prefs?.evenVolume == true) { container.settings.setEvenVolume(it) }
    Setting("Automix", "Mixes songs like a DJ: on the beat, with their tempo and bass matched. Songs that don't go together just blend. It listens ahead on your $thisDevice, without any AI service", prefs?.beatMix == true) { container.settings.setBeatMix(it) }
    CrossfadeSetting(prefs?.crossfade, prefs?.beatMix == true)
    UsbSetting(prefs?.bitPerfect == true)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { shaping = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Equalizer", style = MaterialTheme.typography.bodyLarge); Note("${equalizer.label()} on this $thisDevice") }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    WindowSetting()
    Part("Queue and history")
    Setting("Endless queue", "Adds related songs when the queue is almost over. Deezer is asked which artists go together", prefs?.endless == true) { container.settings.setEndless(it) }
    if (prefs?.endless == true) Setting("Use songs from addons too", "Off, you only hear your own music. If an addon saves what you play to TorBox, the songs it adds end up there as well", prefs?.endlessAddons == true) { container.settings.setEndlessAddons(it) }
    if (prefs?.aiKey == null || prefs?.aiModel == null) Note("An AI model can choose these songs and mix your queue. Set it up under AI.")
    else {
        if (prefs?.endless == true) Setting("Let AI choose what comes next", "Your model picks songs that fit what you put on, and learns from what you skip. It's asked about once for every 10 to 15 songs", prefs?.endlessAi == true) { container.settings.setEndlessAi(it) }
        Setting("Mix every new queue", "Your model puts it in an order that flows. An album you play from the start stays as it is", prefs?.autoMix == true) { container.settings.setAutoMix(it) }
    }
    if (prefs?.endless == true && prefs?.findCovers == false) Note("Looking things up is turned off under Covers and lyrics, so it only knows your own songs by the same artists.")
    Setting("Listening history", "For your most played songs, artists and albums. With sync, all your devices count together, and the server can't read it", prefs?.history == true) { container.settings.setHistory(it) }
    ClearHistory()
}

@Composable
private fun QualityPicker(title: String, now: Quality?, set: suspend (Quality) -> Unit) {
    val scope = LocalAppContainer.current.scope
    Column(Modifier.padding(vertical = 4.dp).selectableGroup().semantics { contentDescription = title }) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Quality.entries.forEach { q ->
                val on = now == q; val colors = MaterialTheme.colorScheme
                Column(
                    Modifier.weight(1f).clip(MaterialTheme.shapes.large).background(if (on) colors.secondaryContainer else seeThrough())
                        .selectable(on, role = Role.RadioButton) { scope.launch { set(q) } }.padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(q.label, style = MaterialTheme.typography.labelLarge, color = if (on) colors.onSecondaryContainer else colors.onSurface, maxLines = 1)
                    Text(q.kbps?.let { "$it kbps" } ?: "All of it", style = MaterialTheme.typography.bodySmall, color = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun CrossfadeSetting(seconds: Int?, automix: Boolean) {
    val container = LocalAppContainer.current
    var pulled by remember { mutableStateOf<Int?>(null) }
    val now = pulled ?: seconds ?: 0
    // It lets go once the new one was saved, so the handle doesn't jump back for a moment.
    LaunchedEffect(seconds) { pulled = null }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) { Text("Crossfade", style = MaterialTheme.typography.bodyLarge); Note(if (automix) "For songs that Automix can't match. An album played in order stays as it was made" else "Songs blend into each other. An album played in order stays as it was made") }
            Text(if (now == 0) (if (automix) "Automatic" else "Off") else "$now s", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            now.toFloat(), { pulled = it.roundToInt() },
            Modifier.fillMaxWidth().semantics { contentDescription = "Crossfade"; stateDescription = when (now) { 0 -> if (automix) "Automatic" else "Off"; 1 -> "1 second"; else -> "$now seconds" } },
            onValueChangeFinished = { pulled?.let { container.scope.launch { container.settings.setCrossfade(it) }; if (it == seconds) pulled = null } },
            valueRange = 0f..Crossfade.MOST.toFloat(), steps = Crossfade.MOST - 1,
            colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
        )
    }
}

@Composable
private fun DetailSettings() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    Setting("Look up covers and names", "Asks Deezer about music without a cover or artist. Artist pages get their photos, songs and similar artists from there too, and Home its new releases", prefs?.findCovers == true) { container.settings.setFindCovers(it); if (it) container.library.forgetMissingCovers() }
    container.moving?.let { moving ->
        val problem by moving.problem.collectAsStateWithLifecycle()
        // So what it says is still true.
        LaunchedEffect(prefs?.movingCovers) { if (prefs?.movingCovers == true) moving.check() }
        Setting("Moving covers", "Some albums have a short clip as their cover. It plays on the album's page and in the player${if (isPhone) ", but not in Battery Saver" else ""}. Your sync server finds them, so it can see which albums you open. About 7 MB each, kept for next time", prefs?.movingCovers == true) { container.settings.setMovingCovers(it) }
        problem?.takeIf { prefs?.movingCovers == true }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
    Setting("Artist signatures", "Asks artistsignature.velixir.run about artists whose page you open. They're collected by volunteers and not checked", prefs?.signatures == true) { container.settings.setSignatures(it) }
    Part("Lyrics")
    Note("Looked up when you open them in the player, and only shown when they fit the song.")
    listOf("LRCLIB" to "The largest collection. Follows the song line by line", "Unison" to "Smaller, and often follows every word").forEach { (name, about) ->
        Setting(name, about, name !in prefs?.lyricsOff.orEmpty()) { container.settings.setLyricsFrom(name, it) }
    }
}

private val ThemeMode.label get() = name.lowercase().replaceFirstChar(Char::uppercase)

@Composable
private fun LookSettings() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    if (isPhone) {
        Text("App style", style = MaterialTheme.typography.bodyLarge)
        AppStylePicker(prefs?.style) { container.scope.launch { container.settings.setStyle(it) } }
    }
    if (prefs?.style == AppStyle.GLASS) Note("Always dark, with pure black behind everything. Only this device changes.")
    else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { m -> FilterChip(prefs?.theme == m, { container.scope.launch { container.settings.setTheme(m) } }, { Text(m.label) }, shape = CircleShape) }
        }
        Setting("Pure black", "In dark mode", prefs?.pureBlack == true) { container.settings.setPureBlack(it) }
    }
    if (isPhone) {
        Text("Player style", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
        Note("For the full player on this device")
        StylePicker(prefs?.playerStyle) { container.scope.launch { container.settings.setPlayerStyle(it) } }
    }
    WidgetSetting()
}

@Composable
private fun StorageSettings() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    val done = saved.values.count { it.done }
    val downloaded by produceState(0L, done) { value = withContext(Dispatchers.IO) { container.offline.bytes } }
    var cleared by remember { mutableIntStateOf(0) }
    val cached by produceState(0L, cleared) { value = withContext(Dispatchers.IO) { container.cachedBytes } }
    var removeAll by remember { mutableStateOf(false) }
    Part("Downloads")
    Note(if (done == 0) "Songs and albums you download play without internet." else "${songCount(done)}, using ${fileSize(downloaded)}.")
    DownloadFolder()
    if (isPhone) Setting("Only on Wi-Fi", "Downloads and moving covers wait until you're on Wi-Fi", prefs?.wifiOnly == true) { container.settings.setWifiOnly(it) }
    if (saved.isNotEmpty()) FilledTonalButton({ removeAll = true }) { Text("Remove all downloads") }
    ExportSetting()
    Part("Played songs")
    Note("They're kept for a while, so playing them again uses no data. Using ${fileSize(cached)} of up to 2 GB.")
    if (cached > 0) FilledTonalButton({ container.scope.launch { withContext(Dispatchers.IO) { container.clearCache() }; cleared++ } }) { Text("Clear") }
    if (removeAll) AlertDialog(
        { removeAll = false }, title = { Text("Remove all downloads?") },
        text = { Text("They stay in TorBox, except songs that are no longer there.") },
        confirmButton = { TextButton({ removeAll = false; container.offline.removeAll() }) { Text("Remove all") } },
        dismissButton = { TextButton({ removeAll = false }) { Text("Cancel") } },
    )
}

@Composable
internal fun Setting(title: String, note: String, on: Boolean, change: suspend (Boolean) -> Unit) {
    val scope = LocalAppContainer.current.scope
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { scope.launch { change(it) } }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); Note(note) }
        AppSwitch(on, null)
    }
}

private fun updateLine(state: UpdateState) = when (state) {
    UpdateState.Checking -> "Checking…"
    UpdateState.UpToDate -> "You're up to date (${appVersion})"
    is UpdateState.Available -> "Version ${state.update.version} is available"
    is UpdateState.NeedsPermission -> "Allow MB Music to install apps, then come back here."
    is UpdateState.Downloading -> "Downloading ${state.update.version}… ${(state.progress * 100).toInt()}%"
    is UpdateState.Installing -> "Installing ${state.update.version}…"
    is UpdateState.Failed -> state.message
    UpdateState.Idle -> "Version ${appVersion}"
}

@Composable
fun UpdateDetails(state: UpdateState, updates: Updates) {
    // Too long for the line above it.
    if (state is UpdateState.Failed || state is UpdateState.NeedsPermission) Note(updateLine(state))
    val ready = (state as? UpdateState.Available)?.update ?: (state as? UpdateState.NeedsPermission)?.update
    if (state is UpdateState.Available && state.update.notes.isNotEmpty()) Text(state.update.notes, style = MaterialTheme.typography.bodyMedium)
    if (ready != null) Button({ updates.install(ready) }) { Text("Update") }
    else if (state !is UpdateState.Downloading && state !is UpdateState.Installing) FilledTonalButton({ updates.check() }, enabled = state !is UpdateState.Checking) { Text("Check for updates") }
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
