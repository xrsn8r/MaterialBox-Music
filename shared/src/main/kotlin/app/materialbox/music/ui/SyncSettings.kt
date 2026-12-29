package app.materialbox.music.ui

import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.common.attempt
import app.materialbox.common.Profile
import app.materialbox.common.SignInCode
import app.materialbox.common.SyncState
import app.materialbox.common.Waiting
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One thing at a time, with what went wrong in words. */
private class Doing(private val run: (suspend () -> Unit) -> Job) {
    var busy by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null)
    operator fun invoke(block: suspend () -> Unit) {
        if (busy) return
        busy = true; problem = null
        run { try { attempt { block() }.onFailure { problem = it.message ?: "Something went wrong." } } finally { busy = false } }
    }
}

@Composable
private fun rememberDoing(): Doing { val scope = rememberCoroutineScope(); return remember { Doing { scope.launch { it() } } } }

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Problem(text: String?) { if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }

/** The same field as for addons. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, keyboard: KeyboardOptions, hint: String? = null, wrong: Boolean = false, hidden: Boolean = false) = TextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = hint?.let { { Text(it) } }, singleLine = true, isError = wrong,
    visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None, keyboardOptions = keyboard,
    shape = MaterialTheme.shapes.large, colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent),
)

private val capitals = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)

@Composable
internal fun SyncSettings() {
    val state by LocalAppContainer.current.sync.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            !state.signedIn -> SignIn(state)
            state.profile == null -> ChooseProfile()
            state.locked -> Locked()
            else -> Synced(state)
        }
    }
}

@Composable
private fun SignIn(state: SyncState) {
    val sync = LocalAppContainer.current.sync
    val scope = rememberCoroutineScope(); val doing = rememberDoing(); val ask = rememberAskPasskey(); val links = LocalUriHandler.current
    var address by rememberSaveable(state.server) { mutableStateOf(state.server?.removePrefix("https://").orEmpty()) }
    var code by remember { mutableStateOf<SignInCode?>(null) }
    var waiting by remember { mutableStateOf<Job?>(null) }
    Quiet("Keeps your liked songs, playlists, addons and settings the same on all your devices, through your MaterialBox server. Everything is locked on this $thisDevice first, so the server can't read it.")
    val c = code
    ContinueWithAccount()
    if (!isPhone) {
        var typed by rememberSaveable { mutableStateOf("") }
        Quiet("On your phone, open Settings \u2192 Sync \u2192 Add a device in MB Music, and enter the code it shows. Keep it open until this $thisDevice is signed in.")
        Field(address, { address = it }, "Your server's address", KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), hint = "sync.example.com")
        Field(typed, { v -> typed = v.uppercase().filter { it.isLetterOrDigit() || it == '-' }.take(9); doing.problem = null }, "Code", capitals, hint = "ABCD-EFGH", wrong = doing.problem != null)
        Button({ doing { sync.awaitCode(sync.claimCode(address, typed)) } }, enabled = address.isNotBlank() && typed.count(Char::isLetterOrDigit) == 8 && !doing.busy) { Text(if (doing.busy) "Signing in\u2026" else "Sign in") }
    } else if (c == null) {
        Field(address, { address = it }, "Your server's address", KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), hint = "sync.example.com")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (ask != null) Button({ doing { sync.signInWithPasskey(address, ask) } }, enabled = address.isNotBlank() && !doing.busy) { Text(if (doing.busy) "Signing in…" else "Use a passkey") }
            FilledTonalButton({ doing {
                val new = sync.startCode(address); code = new
                waiting = scope.launch { attempt { sync.awaitCode(new) }.onFailure { doing.problem = it.message }; code = null }
            } }, enabled = address.isNotBlank() && !doing.busy) { Text("Use a code") }
        }
    } else {
        SelectionContainer { Text(c.code, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace) }
        Quiet("Enter this code on your server's web page, or on a device that's already signed in. If that device runs MB Music, it unlocks your music here too.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ runCatching { links.openUri("${c.server}/#pair") } }) { Text("Open the page") }
            TextButton({ waiting?.cancel(); code = null }) { Text("Cancel") }
        }
    }
    Problem(doing.problem ?: state.error)
}

@Composable
private fun ChooseProfile() {
    val container = LocalAppContainer.current; val sync = container.sync; val doing = rememberDoing()
    var tries by remember { mutableIntStateOf(0) }
    val profiles by produceState<Result<List<Profile>>?>(null, tries) { value = null; value = attempt { sync.profiles() } }
    var locked by remember { mutableStateOf<Profile?>(null) }
    val p = locked
    if (p != null) {
        var pin by remember { mutableStateOf("") }
        Text("${p.name}'s PIN", style = MaterialTheme.typography.titleMedium)
        Field(pin, { new -> pin = new.filter(Char::isDigit).take(4) }, "PIN", KeyboardOptions(keyboardType = KeyboardType.NumberPassword), wrong = doing.problem != null, hidden = true)
        Problem(doing.problem)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ doing { sync.choose(p, pin) } }, enabled = pin.length == 4 && !doing.busy) { Text("Unlock") }
            TextButton({ locked = null; doing.problem = null }) { Text("Back") }
        }
        return
    }
    Text("Whose music is this?", style = MaterialTheme.typography.titleMedium)
    val list = profiles
    when {
        list == null -> Quiet("Loading your profiles…")
        list.isFailure -> { Problem(list.exceptionOrNull()?.message); FilledTonalButton({ tries++ }) { Text("Try again") } }
        else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (each in list.getOrThrow()) FilledTonalButton({ if (each.locked) locked = each else doing { sync.choose(each) } }, enabled = !doing.busy) { Text(each.name) }
        }
    }
    Problem(doing.problem)
    TextButton({ container.scope.launch { sync.signOut() } }) { Text("Sign out") }
}

@Composable
private fun Locked() {
    val container = LocalAppContainer.current; val sync = container.sync; val doing = rememberDoing()
    var key by remember { mutableStateOf("") }; var sure by remember { mutableStateOf(false) }
    Text("Your synced music is locked", style = MaterialTheme.typography.titleMedium)
    Quiet("Enter the sync key from a device that already has your music. It's under Settings → Sync there.")
    Field(key, { key = it }, "Sync key", capitals, wrong = doing.problem != null)
    Problem(doing.problem)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Button({ doing { sync.unlock(key) } }, enabled = key.isNotBlank() && !doing.busy) { Text(if (doing.busy) "Unlocking…" else "Unlock") }
        TextButton({ sure = true }, enabled = !doing.busy) { Text("I lost the key") }
        TextButton({ container.scope.launch { sync.signOut() } }) { Text("Sign out") }
    }
    if (sure) AlertDialog(
        { sure = false }, title = { Text("Start over?") },
        text = { Text("The server forgets the music synced so far, and gets what's on this $thisDevice instead, with a new key. Your other devices keep their music and need the new key to sync again.") },
        confirmButton = { TextButton({ sure = false; doing { sync.startOver() } }) { Text("Start over") } },
        dismissButton = { TextButton({ sure = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Synced(state: SyncState) {
    val container = LocalAppContainer.current; val sync = container.sync; val doing = rememberDoing()
    var adding by remember { mutableStateOf(false) }; var showKey by remember { mutableStateOf(false) }; var leaving by remember { mutableStateOf(false) }
    Text("${state.profile?.name} on ${state.server?.substringAfter("://")}", style = MaterialTheme.typography.bodyLarge)
    if (adding) { AddDevice { adding = false }; return }
    if (state.error != null && !state.syncing) Problem(state.error)
    else Quiet(when {
        state.syncing -> "Syncing…"
        state.last == 0L -> "Not synced yet"
        System.currentTimeMillis() - state.last < 60_000 -> "Synced just now"
        else -> "Synced " + ago(System.currentTimeMillis() - state.last)
    })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton({ doing { sync.syncNow() } }, enabled = !state.syncing) { Text("Sync now") }
        FilledTonalButton({ adding = true }) { Text("Add a device") }
        if (state.key != null) TextButton({ showKey = true }) { Text("Sync key") }
        TextButton({ leaving = true }) { Text("Sign out") }
    }
    if (showKey) AlertDialog(
        { showKey = false }, title = { Text("Sync key") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SelectionContainer { Text(state.key.orEmpty(), style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace) }
            Text("Keep it somewhere safe, such as your password manager. It opens your synced music on a new device when no other one is at hand. The server doesn't know it, so it can't be recovered.")
        } },
        confirmButton = { TextButton({ showKey = false }) { Text("Done") } },
    )
    if (leaving) AlertDialog(
        { leaving = false }, title = { Text("Stop syncing on this $thisDevice?") },
        text = { Text("Your liked songs, playlists and addons stay on this $thisDevice and on the server. To sign in again you need the sync key, or another device that has it.") },
        confirmButton = { TextButton({ leaving = false; container.scope.launch { sync.signOut() } }) { Text("Sign out") } },
        dismissButton = { TextButton({ leaving = false }) { Text("Cancel") } },
    )
}

/** Shows a code to type on a new device, which then gets the key to the music as well. */
@Composable
private fun AddDevice(onDone: () -> Unit) {
    val sync = LocalAppContainer.current.sync
    var typing by remember { mutableStateOf(false) }
    if (typing) { ApproveDevice(onDone); return }
    val server = remember { sync.state.value.server?.substringAfter("://").orEmpty() }
    var code by remember { mutableStateOf<String?>(null) }; var problem by remember { mutableStateOf<String?>(null) }
    var added by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(Unit) {
        // A new code replaces one that expired.
        while (added == null && problem == null) attempt {
            val c = sync.offerCode(); code = c.code
            sync.awaitTyped(c)?.let { added = it.deviceName to sync.approve(c.code, it) }
        }.onFailure { problem = it.message ?: "Something went wrong." }
    }
    val done = added
    if (done != null) {
        Text("${done.first} is signed in", style = MaterialTheme.typography.titleMedium)
        Quiet(if (done.second) "Your music shows up there in a moment." else "If it asks for your sync key, you find it here with Sync key.")
        FilledTonalButton(onDone) { Text("Done") }
        return
    }
    if (problem == null) {
        Quiet("On the new device, enter $server and this code. Keep it open here until that's done.")
        SelectionContainer { Text(code ?: "\u2026", style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace) }
        Quiet("It works once, for five minutes. Only type it on a device you own.")
    } else Problem(problem)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ typing = true }) { Text("The other one shows a code") }
        TextButton(onDone) { Text("Cancel") }
    }
}

/** Approves the code a new device shows. The device's name is looked up first, so nothing else gets in by mistake. */
@Composable
private fun ApproveDevice(onDone: () -> Unit) {
    val sync = LocalAppContainer.current.sync; val doing = rememberDoing()
    var code by remember { mutableStateOf("") }; var found by remember { mutableStateOf<Waiting?>(null) }; var byHand by remember { mutableStateOf(false) }
    val device = found
    if (byHand) {
        Quiet("It's signed in. If it asks for your sync key, you find it here with Sync key.")
        FilledTonalButton(onDone) { Text("Done") }
        return
    }
    if (device == null) {
        Quiet("Choose \"Use a code\" on the new device, then enter the code it shows.")
        Field(code, { code = it.uppercase().take(12) }, "Code", capitals, wrong = doing.problem != null)
    } else {
        Text("Add ${device.deviceName}?", style = MaterialTheme.typography.titleMedium)
        Quiet("It gets your account, and what's needed to open your synced music and addons. Only add devices you own.")
    }
    Problem(doing.problem)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (device == null) Button({ doing { found = sync.waiting(code) } }, enabled = code.isNotBlank() && !doing.busy) { Text("Next") }
        else Button({ doing { if (sync.approve(code, device)) onDone() else byHand = true } }, enabled = !doing.busy) { Text("Add") }
        TextButton(onDone) { Text("Cancel") }
    }
}
