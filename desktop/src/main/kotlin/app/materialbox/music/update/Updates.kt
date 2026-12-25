package app.materialbox.music.update

import app.materialbox.music.BuildInfo
import app.materialbox.music.data.attempt
import app.materialbox.music.player.isWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** Updates from this app's GitHub releases. The installer has to match the release's SHA256SUMS.txt before it's started. */
class Updates(http: OkHttpClient, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var lastCheck = 0L
    private val releases = Releases(http, ".msi", BuildInfo.VERSION)
    /** Closes the app the normal way, so the installer can replace it. */
    var quit: () -> Unit = {}

    /** When the window comes to the front, at most every half hour. */
    fun appOpened() {
        val s = _state.value
        if (!isWindows || s !is UpdateState.Idle && s !is UpdateState.UpToDate) return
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
        _state.value = UpdateState.Downloading(update, 0f)
        scope.launch {
            attempt {
                withContext(Dispatchers.IO) {
                    val expected = releases.checksum(update)
                    val file = File(System.getProperty("java.io.tmpdir"), update.file)
                    try { file.outputStream().use { out -> releases.download(update, expected, out) { _state.value = UpdateState.Downloading(update, it) } } } catch (e: IOException) { file.delete(); throw e }
                    start(file)
                }
                _state.value = UpdateState.Installing(update)
                quit()
            }.onFailure { _state.value = UpdateState.Failed(it.message ?: "The update failed") }
        }
    }

    /** Windows Installer replaces the app, and then it's opened again. */
    private fun start(installer: File) {
        val app = ProcessHandle.current().info().command().orElse("")
        val script = File(installer.parentFile, "mb-music-update.cmd").apply { writeText(SCRIPT) }
        ProcessBuilder("cmd", "/c", script.absolutePath, installer.absolutePath, app).start()
    }

    private companion object {
        /** The wait gives the app time to close. Nothing of this is seen but the installer's own progress. */
        val SCRIPT = listOf("@echo off", "ping -n 3 127.0.0.1 >nul", "msiexec /i \"%~1\" /passive /norestart", "if exist \"%~2\" start \"\" \"%~2\"", "del \"%~1\"", "").joinToString("\r\n")
    }
}
