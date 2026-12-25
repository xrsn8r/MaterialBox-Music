package app.materialbox.music.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import app.materialbox.music.BuildConfig
import app.materialbox.music.data.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Updates from this app's GitHub releases. Downloads have to match the release's SHA256SUMS.txt, and
 * Android itself refuses one that isn't signed with the same key as the installed app.
 */
class Updates(private val context: Context, http: OkHttpClient, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var lastCheck = 0L
    private val releases = Releases(http, ".apk", BuildConfig.VERSION_NAME)

    /** When the app comes to the front, at most every half hour. Debug builds never update. */
    fun appOpened() {
        val s = _state.value
        if (s is UpdateState.NeedsPermission) { if (context.packageManager.canRequestPackageInstalls()) install(s.update); return }
        if (BuildConfig.DEBUG || s !is UpdateState.Idle && s !is UpdateState.UpToDate) return
        if (System.currentTimeMillis() - lastCheck > 30 * 60_000) check(manual = false)
    }

    fun check(manual: Boolean = true) {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        lastCheck = System.currentTimeMillis()
        scope.launch {
            _state.value = attempt { withContext(Dispatchers.IO) { releases.newest() } }.fold(
                { if (it == null) UpdateState.UpToDate else UpdateState.Available(it) },
                { if (manual) UpdateState.Failed("Couldn't check for updates. Try again later.") else UpdateState.Idle },
            )
        }
    }

    fun dismiss() { (_state.value as? UpdateState.Available)?.let { _state.value = it.copy(dismissed = true) } ?: run { _state.value = UpdateState.Idle } }

    fun install(update: Update) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(update)
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        _state.value = UpdateState.Downloading(update, 0f)
        scope.launch {
            attempt { withContext(Dispatchers.IO) { download(update) }; _state.value = UpdateState.Installing(update) }
                .onFailure { _state.value = UpdateState.Failed(it.message ?: "The update failed") }
        }
    }

    internal fun installFailed(message: String) { _state.value = UpdateState.Failed(message) }

    /** Streams the APK straight into Android's installer, which only gets the go-ahead if the checksum matches. */
    private fun download(update: Update) {
        val expected = releases.checksum(update)
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        var done = false
        try {
            installer.openSession(id).use { session ->
                session.openWrite("update.apk", 0, update.size).use { out ->
                    releases.download(update, expected, out) { _state.value = UpdateState.Downloading(update, it) }
                    session.fsync(out)
                }
                val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(result.intentSender)
                done = true
            }
        } finally {
            if (!done) runCatching { installer.abandonSession(id) }
        }
    }
}

/** Android's answer after an install; when it wants the user's OK, this shows its question. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> fail(context, "The update was cancelled.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> fail(context, "There isn't enough free storage for the update.")
            else -> fail(context, "Android couldn't install the update.")
        }
    }

    private fun fail(context: Context, message: String) = (context.applicationContext as app.materialbox.music.MusicApp).container.updates.installFailed(message)
}
