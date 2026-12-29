package app.materialbox.music.update

import app.materialbox.common.Releases
import app.materialbox.common.Update
import app.materialbox.common.UpdateState
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import app.materialbox.music.BuildConfig
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/**
 * Updates from this app's GitHub releases. Downloads have to match the release's SHA256SUMS.txt, and
 * Android itself refuses one that isn't signed with the same key as the installed app.
 */
class Updates(private val context: Context, http: OkHttpClient, scope: CoroutineScope) : Updater(Releases(REPO, http, ".apk", BuildConfig.VERSION_NAME), scope, looks = !BuildConfig.DEBUG) {
    /** Coming back from Android's question, the update goes on. */
    override fun appOpened() {
        val s = now.value
        if (s !is UpdateState.NeedsPermission) super.appOpened() else if (context.packageManager.canRequestPackageInstalls()) install(s.update)
    }

    override fun install(update: Update) {
        if (context.packageManager.canRequestPackageInstalls()) return super.install(update)
        now.value = UpdateState.NeedsPermission(update)
        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    internal fun installFailed(message: String) { now.value = UpdateState.Failed(message) }

    /** Streams the APK straight into Android's installer, which only gets the go-ahead if the checksum matches. */
    override fun fetch(update: Update, progress: (Float) -> Unit) {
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
                    releases.download(update, expected, out, progress)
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
