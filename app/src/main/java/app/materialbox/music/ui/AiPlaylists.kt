package app.materialbox.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AiModel
import app.materialbox.music.data.OpenRouter
import app.materialbox.music.data.attempt
import kotlinx.coroutines.launch

private val Ideas = listOf("Something calm for a late evening", "Energy for a workout", "More like my liked songs", "A long night drive", "Albums I haven't played lately")

/** Describe a playlist, and a model of your choice makes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskSheet(onPlaylist: (String) -> Unit, onDismiss: () -> Unit) =
    GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { Ask { onDismiss(); onPlaylist(it) } }

@Composable
internal fun Ask(onDone: (String) -> Unit) {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val state by container.library.state.collectAsStateWithLifecycle()
    val addons = installed.any { it.on }
    val ready = prefs?.aiKey != null && prefs?.aiModel != null
    // Closing the sheet stops the request too.
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var mine by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Describe a playlist", style = MaterialTheme.typography.headlineSmall)
        if (!ready) { AiSetup(); return@Column }
        TextField(
            text, { text = it.take(500); problem = null }, Modifier.fillMaxWidth(), enabled = !busy, minLines = 3, maxLines = 6, shape = MaterialTheme.shapes.large,
            placeholder = { Text("A mood, a moment, an artist you love…") }, colors = quietField(),
        )
        if (text.isBlank()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Ideas.forEach { SuggestionChip({ text = it }, { Text(it) }, shape = CircleShape) }
        }
        // Without an addon there's only your own music to choose from.
        val onlyMine = mine || !addons
        if (addons && state.albums.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!mine, { mine = false }, { Text("Anything") }, enabled = !busy, shape = CircleShape)
            FilterChip(mine, { mine = true }, { Text("Only my TorBox") }, enabled = !busy, shape = CircleShape)
        }
        problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        Button({
            busy = true; problem = null
            scope.launch { attempt { container.makePlaylist(text, onlyMine) }.onSuccess(onDone).onFailure { problem = it.message ?: "Something went wrong. Try again." }; busy = false }
        }, Modifier.fillMaxWidth().height(56.dp), enabled = text.isNotBlank() && !busy) { Text(if (busy) "Choosing songs…" else "Make playlist") }
        Text("${prefs?.aiModel?.name}  ·  ${prefs?.aiModel?.priceLabel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The key and the model, for Settings and for the first time someone asks for a playlist. */
@Composable
internal fun AiSetup() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    var choosing by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val field = rememberTextFieldState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Describe what you want to hear, and an AI model you choose makes a playlist from it, through your own OpenRouter account.", style = MaterialTheme.typography.bodyMedium, color = quiet)
        if (prefs?.aiKey == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedSecureTextField(field, Modifier.weight(1f), label = { Text("OpenRouter key") }, isError = problem != null)
                Button({
                    checking = true; problem = null
                    val key = field.text.toString().trim()
                    scope.launch { attempt { container.ai.checkKey(key); container.settings.setAiKey(key) }.onSuccess { field.clearText() }.onFailure { problem = it.message ?: "Couldn't check this key." }; checking = false }
                }, enabled = field.text.isNotBlank() && !checking) { Text(if (checking) "Checking…" else "Save") }
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("You can give the key a spending limit there.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = quiet)
                TextButton({ links.openUri(OpenRouter.KEYS_URL) }) { Text("Get a key") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("OpenRouter key saved", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                TextButton({ container.scope.launch { container.settings.setAiKey(null) } }) { Text("Remove") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(prefs?.aiModel?.name ?: "No model yet", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(prefs?.aiModel?.priceLabel ?: "It chooses the songs", style = MaterialTheme.typography.bodySmall, color = quiet)
                }
                FilledTonalButton({ choosing = true }) { Text(if (prefs?.aiModel == null) "Choose a model" else "Change") }
            }
        }
        Text("Your request goes to OpenRouter and the model's maker, along with the artists, albums and songs in your library, what you played lately and your liked songs. Your TorBox account and addon links never do.", style = MaterialTheme.typography.bodySmall, color = quiet)
    }
    if (choosing) ModelSheet(prefs?.aiModel?.id, { choosing = false; container.scope.launch { container.settings.setAiModel(it) } }) { choosing = false }
}

@Composable
private fun quietField() = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f).let {
    TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent, unfocusedContainerColor = it, focusedContainerColor = it, disabledContainerColor = it)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(current: String?, onPick: (AiModel) -> Unit, onDismiss: () -> Unit) {
    val ai = LocalAppContainer.current.ai
    var tries by remember { mutableIntStateOf(0) }
    val found by produceState<Result<List<AiModel>>?>(null, tries) { value = null; value = attempt { ai.models() } }
    GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Choose a model", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.headlineSmall)
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            found?.onSuccess { ModelList(it, current, onPick) }?.onFailure { Message("Couldn't load the models", it.message.orEmpty()) { Button({ tries++ }) { Text("Try again") } } } ?: Busy()
        }
    }
}

@Composable
internal fun ModelList(models: List<AiModel>, current: String?, onPick: (AiModel) -> Unit) = Column {
    var query by remember { mutableStateOf("") }
    val sections = remember(models, query) { OpenRouter.sections(models, query) }
    TextField(
        query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), singleLine = true, shape = CircleShape,
        placeholder = { Text("Search ${models.size} models") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, colors = quietField(),
    )
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        if (sections.isEmpty()) item { Text("No model matches that.", Modifier.padding(24.dp)) }
        sections.forEach { (title, list) ->
            item(title) { Text(title, Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list, key = { "$title|${it.id}" }) { m ->
                Row(Modifier.fillMaxWidth().clickable { onPick(m) }.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(m.priceLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (m.id == current) Icon(Icons.Rounded.Check, "Chosen", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
