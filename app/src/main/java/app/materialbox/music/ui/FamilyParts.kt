package app.materialbox.music.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.common.ContinueAs
import app.materialbox.common.Family
import app.materialbox.common.FamilyApp
import app.materialbox.common.FamilyKeyButton
import app.materialbox.common.FamilyPicture
import app.materialbox.common.FamilySheet
import app.materialbox.common.Joining
import app.materialbox.common.OfferFamilyAccount
import app.materialbox.common.Profile
import app.materialbox.common.attempt
import app.materialbox.common.rememberFamilyAccount
import app.materialbox.music.data.Film

// What this app shares with MaterialBox on the same phone. The Windows app has the same functions, which do nothing.

@OptIn(ExperimentalMaterial3Api::class)
private val sheet: FamilySheet = { close, content -> GlassSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { content() } }

/** One's picture at the top of Settings, which leads to the other apps. */
@Composable
internal fun FamilyApps(me: Profile?) {
    val container = LocalAppContainer.current
    LaunchedEffect(me?.id) { if (me != null) attempt { container.sync.refreshProfile() } }
    FamilyPicture(container.family, me?.name, me?.color ?: 0, me?.avatar, onTap = null, tapLabel = null, sheet)
}

@Composable
private fun rememberJoining(): Joining {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val hasKey = prefs?.aiKey != null
    return remember(container, hasKey) {
        Joining(
            signIn = { account, server, code, pin -> container.sync.joinWithCode(server, code, account.profile, pin) },
            keyFor = "For AI playlists".takeIf { !hasKey },
            useKey = { if (container.settings.prefs.value?.aiKey == null) { container.ai.checkKey(it); container.settings.setAiKey(it) } },
        )
    }
}

/** Offers to continue with MaterialBox's account, once. */
@Composable
internal fun OfferAccount() {
    val container = LocalAppContainer.current
    val sync by container.sync.state.collectAsStateWithLifecycle()
    OfferFamilyAccount(container.family, !sync.signedIn, rememberJoining(), sheet)
}

/** The same in Settings, for as long as nobody is signed in. */
@Composable
internal fun ContinueWithAccount() {
    val family = LocalAppContainer.current.family
    val account = rememberFamilyAccount(family, signedOut = true) ?: return
    ContinueAs(family, account, rememberJoining(), modifier = Modifier.padding(vertical = 12.dp))
}

@Composable
internal fun SharedKey() {
    val container = LocalAppContainer.current
    FamilyKeyButton(container.family) { container.ai.checkKey(it); container.settings.setAiKey(it) }
}

/** Opens [film] in MaterialBox. Null when that isn't on this phone. */
@Composable
internal fun rememberFilm(film: Film): (() -> Unit)? {
    val family = LocalAppContainer.current.family
    val there = remember(family) { family.has(FamilyApp.BOX) }
    return if (!there) null else { { family.open(FamilyApp.BOX) { putExtra(Family.TITLE, film.title); film.item?.let { putExtra(Family.ITEM, it) } } } }
}
