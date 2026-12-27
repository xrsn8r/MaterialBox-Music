package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.attempt
import kotlinx.coroutines.launch

/** What text fields on sheets are filled with. */
@Composable
internal fun quietFill() = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)

/** A text field without a line under it. */
@Composable
internal fun quietField(fill: Color = quietFill()) = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent, unfocusedContainerColor = fill, focusedContainerColor = fill, disabledContainerColor = fill)

@Composable
internal fun SearchBox(query: String, onQuery: (String) -> Unit, hint: String, modifier: Modifier = Modifier, fill: Color = quietFill(), onDone: () -> Unit) = TextField(
    query, onQuery, modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
    placeholder = { Text(hint) }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
    trailingIcon = { if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") } },
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onDone() }),
    colors = quietField(fill),
)

/** Asks for the key to another service. [save] checks and keeps it, and fails with what to tell you. */
@Composable
internal fun KeyForm(label: String, button: String, hint: String, link: String, url: String, save: suspend (String) -> Unit) {
    val scope = rememberCoroutineScope(); val links = LocalUriHandler.current
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val field = rememberTextFieldState()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedSecureTextField(field, Modifier.weight(1f), label = { Text(label) }, isError = problem != null)
        Button({
            checking = true; problem = null
            scope.launch { attempt { save(field.text.toString().trim()) }.onSuccess { field.clearText() }.onFailure { problem = it.message ?: "Couldn't check it." }; checking = false }
        }, enabled = field.text.isNotBlank() && !checking) { Text(if (checking) "Checking…" else button) }
    }
    problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(hint, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ links.openUri(url) }) { Text(link) }
    }
}
