package app.materialbox.music.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.materialbox.music.data.SignInCode
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.data.attempt
import kotlinx.coroutines.delay

/** Asks for a code, then waits until it's been entered on TorBox's page. */
@Composable
fun SignInScreen() {
    val container = LocalAppContainer.current
    var round by remember { mutableIntStateOf(0) }
    var code by remember { mutableStateOf<SignInCode?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(round) {
        if (round == 0) return@LaunchedEffect
        problem = null; code = null
        attempt {
            val c = container.torbox.startSignIn().also { code = it }
            var left = c.expiresInSeconds
            while (left > 0) {
                delay(c.everySeconds * 1000L); left -= c.everySeconds
                val token = try {
                    container.torbox.finishSignIn(c)
                } catch (e: TorBoxException) {
                    // The connection often drops for a moment while the browser is in front.
                    if (e.status == 0 || e.status == 429 || e.status >= 500) null else throw e
                }
                if (token != null) { container.signIn(token); return@LaunchedEffect }
            }
            problem = "That code has expired."
        }.onFailure { problem = it.message ?: "Couldn't sign in" }
        code = null
    }
    SignInPage(code, problem, waiting = round > 0 && problem == null) { round++ }
}

@Composable
fun SignInPage(code: SignInCode?, problem: String?, waiting: Boolean, onStart: () -> Unit) {
    val links = LocalUriHandler.current
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("MaterialBox Music", style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
        Text(
            if (code == null) "Play the music in your TorBox account. Nothing to download first." else "Enter this code on TorBox's page. This screen carries on by itself.",
            Modifier.widthIn(max = 320.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Box(Modifier.heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
            when {
                code != null -> Text(
                    code.code.chunked(3).joinToString(" "), Modifier.semantics { contentDescription = code.code.toList().joinToString(" ") },
                    style = MaterialTheme.typography.displayLarge.copy(letterSpacing = 4.sp), color = MaterialTheme.colorScheme.primary,
                )
                problem != null -> Text(problem, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                waiting -> LoadingBox(Modifier.height(96.dp))
            }
        }
        if (code != null) {
            Button({ try { links.openUri(code.page) } catch (_: IllegalArgumentException) {} catch (_: ActivityNotFoundException) {} }, Modifier.widthIn(max = 320.dp).fillMaxWidth().height(56.dp)) { Text("Open TorBox") }
            TextButton(onStart) { Text("Get a new code") }
        } else Button(onStart, Modifier.widthIn(max = 320.dp).fillMaxWidth().height(56.dp), enabled = !waiting) { Text(if (problem != null) "Try again" else "Sign in with TorBox") }
    }
}
