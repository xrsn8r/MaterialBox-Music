package app.materialbox.music.update

import app.materialbox.common.Releases
import app.materialbox.common.Update
import app.materialbox.music.BuildInfo
import app.materialbox.music.player.isWindows
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** Updates from this app's GitHub releases. The installer has to match the release's SHA256SUMS.txt before it's started. */
class Updates(http: OkHttpClient, scope: CoroutineScope) : Updater(Releases(REPO, http, ".msi", BuildInfo.VERSION), scope, looks = isWindows) {
    /** Closes the app the normal way, so the installer can replace it. */
    var quit: () -> Unit = {}

    override fun started() = quit()

    override fun fetch(update: Update, progress: (Float) -> Unit) {
        val expected = releases.checksum(update)
        val file = File(System.getProperty("java.io.tmpdir"), update.file)
        try { file.outputStream().use { releases.download(update, expected, it, progress) } } catch (e: IOException) { file.delete(); throw e }
        start(file)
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
