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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest

data class Update(val version: String, val notes: String, val apkUrl: String, val apkName: String, val size: Long, val checksumsUrl: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: Update, val dismissed: Boolean = false) : UpdateState
    /** Android asks once whether this app may install updates. */
    data class NeedsPermission(val update: Update) : UpdateState
    data class Downloading(val update: Update, val progress: Float) : UpdateState
    data class Installing(val update: Update) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Updates from this app's GitHub releases. Downloads have to match the release's SHA256SUMS.txt, and
 * Android itself refuses one that isn't signed with the same key as the installed app.
 */
class Updates(private val context: Context, private val http: OkHttpClient, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var lastCheck = 0L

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
            _state.value = attempt { newest() }.fold(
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

    private suspend fun newest(): Update? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("https://api.github.com/repos/$REPO/releases?per_page=10").header("Accept", "application/vnd.github+json").build()
        val text = http.newCall(request).execute().use { if (!it.isSuccessful) throw IOException("GitHub answered ${it.code}"); it.body.string() }
        pick(json.decodeFromString(ListSerializer(Release.serializer()), text), BuildConfig.VERSION_CODE)
    }

    /** Streams the APK straight into Android's installer, which only gets the go-ahead if the checksum matches. */
    private fun download(update: Update) {
        val sums = http.newCall(Request.Builder().url(update.checksumsUrl).build()).execute().use { if (!it.isSuccessful) throw IOException("The update's checksum is missing"); it.body.string() }
        val expected = checksum(sums, update.apkName) ?: throw IOException("The update's checksum is missing")
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        var done = false
        try {
            installer.openSession(id).use { session ->
                val digest = MessageDigest.getInstance("SHA-256")
                http.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { answer ->
                    if (!answer.isSuccessful) throw IOException("Couldn't download the update (error ${answer.code})")
                    session.openWrite("update.apk", 0, update.size).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var read = 0L
                        val input = answer.body.byteStream()
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n); digest.update(buffer, 0, n); read += n
                            _state.value = UpdateState.Downloading(update, (read.toFloat() / update.size).coerceIn(0f, 1f))
                        }
                        session.fsync(out)
                    }
                }
                if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)) throw IOException("The update didn't download correctly. Try again.")
                val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(result.intentSender)
                done = true
            }
        } finally {
            if (!done) runCatching { installer.abandonSession(id) }
        }
    }

    @Serializable
    data class Release(@SerialName("tag_name") val tag: String, val body: String? = null, val draft: Boolean = false, val prerelease: Boolean = false, val assets: List<Asset> = emptyList())

    @Serializable
    data class Asset(val name: String, val size: Long = 0, @SerialName("browser_download_url") val url: String)

    companion object {
        const val REPO = "xrsn8r/MaterialBox-Music"
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        /** The newest finished release above [installed]. One without a checksum is never offered. */
        fun pick(releases: List<Release>, installed: Int): Update? {
            val r = releases.filter { !it.draft && !it.prerelease }.mapNotNull { r -> versionCode(r.tag)?.let { r to it } }.filter { it.second > installed }.maxByOrNull { it.second }?.first ?: return null
            val apk = r.assets.firstOrNull { it.name.endsWith(".apk") } ?: return null
            val sums = r.assets.firstOrNull { it.name == "SHA256SUMS.txt" } ?: return null
            return Update(r.tag.removePrefix("v"), r.body.orEmpty().lines().filterNot { it.startsWith("**Full Changelog**") }.joinToString("\n").trim(), apk.url, apk.name, apk.size, sums.url)
        }

        /** Same formula as app/build.gradle.kts: v1.2.3 is 10203. */
        fun versionCode(tag: String): Int? {
            val p = tag.removePrefix("v").split(".").map { it.toIntOrNull() ?: return null }
            return if (p.size == 3) p[0] * 10000 + p[1] * 100 + p[2] else null
        }

        fun checksum(sums: String, file: String): String? = sums.lineSequence().map { it.trim().split(Regex("\\s+"), limit = 2) }.firstOrNull { it.size == 2 && it[1].removePrefix("*") == file }?.get(0)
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
