package app.materialbox.music.ui

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.SecurityError
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import app.materialbox.music.sync.SyncException

/** Shows the phone's own passkey prompt: takes the server's options and returns the answer, both as WebAuthn's JSON. */
internal typealias AskPasskey = suspend (String) -> String

/** Stands in for Android's prompt in tests. */
internal val LocalAskPasskey = staticCompositionLocalOf<AskPasskey?> { null }

@Composable
internal fun rememberAskPasskey(): AskPasskey? {
    val activity = LocalActivity.current
    return LocalAskPasskey.current ?: remember(activity) { activity?.let { a -> { options -> ask(a, options) } } }
}

private suspend fun ask(activity: Activity, options: String): String = try {
    (CredentialManager.create(activity).getCredential(activity, GetCredentialRequest(listOf(GetPublicKeyCredentialOption(options)))).credential as PublicKeyCredential).authenticationResponseJson
} catch (e: GetCredentialException) {
    throw SyncException(when {
        e is GetCredentialCancellationException -> "Cancelled. You can try again any time."
        e is NoCredentialException -> "There's no passkey for this server on this phone. Use a code instead."
        e is GetPublicKeyCredentialDomException && e.domError is SecurityError -> "Android couldn't check that this app belongs to your server. Update the server, then try again in a few minutes."
        else -> "Android couldn't use a passkey (${e.type.substringAfterLast('.')}). Use a code instead."
    })
}
