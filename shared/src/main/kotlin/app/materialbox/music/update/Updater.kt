package app.materialbox.music.update

import app.materialbox.common.Releases
import app.materialbox.common.Update
import app.materialbox.common.UpdateState
import app.materialbox.common.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Looks for a newer version and offers it. How it's installed differs per platform. */
abstract class Updater(protected val releases: Releases, private val scope: CoroutineScope, /** Whether it looks by itself. */ private val looks: Boolean) {
    protected val now = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = now
    private var lastCheck = 0L

    /** When the app comes to the front, at most every half hour. */
    open fun appOpened() {
        if (!looks || now.value !is UpdateState.Idle && now.value !is UpdateState.UpToDate) return
        if (System.currentTimeMillis() - lastCheck > 30 * 60_000) check(manual = false)
    }

    fun check(manual: Boolean = true) {
        if (now.value is UpdateState.Checking || now.value is UpdateState.Downloading) return
        now.value = UpdateState.Checking
        lastCheck = System.currentTimeMillis()
        scope.launch {
            now.value = attempt { withContext(Dispatchers.IO) { releases.newest() } }.fold(
                { if (it == null) UpdateState.UpToDate else UpdateState.Available(it) },
                { if (manual) UpdateState.Failed("Couldn't check for updates. Try again later.") else UpdateState.Idle },
            )
        }
    }

    fun dismiss() { now.value = (now.value as? UpdateState.Available)?.copy(dismissed = true) ?: UpdateState.Idle }

    open fun install(update: Update) {
        now.value = UpdateState.Downloading(update, 0f)
        scope.launch {
            attempt { withContext(Dispatchers.IO) { fetch(update) { now.value = UpdateState.Downloading(update, it) } }; now.value = UpdateState.Installing(update); started() }
                .onFailure { now.value = UpdateState.Failed(it.message ?: "The update failed") }
        }
    }

    /** Downloads the update, checks it and hands it to the installer. */
    protected abstract fun fetch(update: Update, progress: (Float) -> Unit)
    /** The installer has it. */
    protected open fun started() {}
}

/** Where this app's releases are. */
const val REPO = "xrsn8r/MaterialBox-Music"
