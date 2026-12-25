package app.materialbox.music

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.attempt
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.BackActions
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalBackActions
import app.materialbox.music.ui.LocalSheetBackdrop
import app.materialbox.music.ui.LocalToasts
import app.materialbox.music.ui.LocalWindowChrome
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.SheetBackdrop
import app.materialbox.music.ui.Shortcuts
import app.materialbox.music.ui.Toasts
import app.materialbox.music.ui.WindowChrome
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.AWTEvent
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.system.exitProcess

fun main() = open(AppContainer.home().apply { mkdirs() }, ::AppContainer)

/** That size, or what the main screen has room for beside the taskbar. */
private fun fitting(width: Int, height: Int): DpSize {
    val room = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return DpSize(width.coerceAtMost(room.width).dp, height.coerceAtMost(room.height).dp)
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun open(home: File, make: (File) -> AppContainer) {
    var toFront: () -> Unit = {}
    if (!onlyOne(home) { java.awt.EventQueue.invokeLater { toFront() } }) return
    val container = make(home)
    application {
        val desk = remember { container.desk.value }
        val state = rememberWindowState(if (desk.maximized) WindowPlacement.Maximized else WindowPlacement.Floating, position = WindowPosition.Aligned(Alignment.Center), size = remember { fitting(desk.width, desk.height) })
        var closing by remember { mutableStateOf(false) }
        val close: () -> Unit = {
            if (!closing) {
                closing = true
                val max = state.placement == WindowPlacement.Maximized
                val size = if (max) desk.width to desk.height else state.size.width.value.toInt() to state.size.height.value.toInt()
                container.saveDesk(container.desk.value.copy(width = size.first, height = size.second, maximized = max))
                container.close()
                // The window is gone already. What was just starred or added still reaches the server.
                container.scope.launch { withTimeoutOrNull(4_000) { attempt { container.sync.sync() } }; exitApplication(); exitProcess(0) }
            }
        }
        container.updates.quit = close
        val back = remember { BackActions() }
        val shortcuts = remember { Shortcuts() }
        // Text fields need the space bar and the arrows for themselves.
        var typing by remember { mutableIntStateOf(0) }
        Window(close, state, visible = !closing, title = "MB Music", icon = painterResource("icon.png"), undecorated = true, onPreviewKeyEvent = { keys(it, container, typing > 0, back, shortcuts) }) {
            window.minimumSize = Dimension(820, 560)
            val chrome = remember(window, state) { WindowChrome(window, state, close) }
            toFront = { state.isMinimized = false; window.toFront(); window.requestFocus() }
            LaunchedEffect(Unit) {
                val listener = AWTEventListener { e -> if (e is MouseEvent && e.id == MouseEvent.MOUSE_PRESSED && e.button == 4) back.back() }
                Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK)
                try { awaitCancellation() } finally { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
            }
            val focused = LocalWindowInfo.current.isWindowFocused
            var looked by remember { mutableStateOf(0L) }
            LaunchedEffect(focused) {
                if (focused && System.currentTimeMillis() - looked > 60_000) { looked = System.currentTimeMillis(); container.updates.appOpened(); container.sync.request(500) }
            }
            CompositionLocalProvider(
                LocalAppContainer provides container, LocalWindowChrome provides chrome, LocalBackActions provides back,
                LocalSheetBackdrop provides remember { SheetBackdrop() }, LocalToasts provides remember { Toasts() },
            ) {
                InterceptPlatformTextInput({ request, next -> typing++; try { next.startInputMethod(request) } finally { typing-- } }) {
                    // A moment until the settings are read, so the app never flashes the wrong colours.
                    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
                    prefs?.let { p -> MusicTheme(p.theme, p.pureBlack) { AppRoot(signedIn = p.token != null, shortcuts) } }
                }
            }
        }
    }
}

/** Space plays and pauses, Ctrl with the arrows skips, Ctrl+F searches and Escape goes back. */
internal fun keys(e: KeyEvent, container: AppContainer, typing: Boolean, back: BackActions, shortcuts: Shortcuts): Boolean {
    if (e.type != KeyEventType.KeyDown) return e.key == Key.Spacebar && !typing
    when {
        e.key == Key.Escape -> return back.back()
        e.isCtrlPressed && e.key == Key.F -> shortcuts.search()
        typing -> return false
        e.key == Key.Spacebar -> container.player.toggle()
        e.isCtrlPressed && e.key == Key.DirectionRight -> container.player.next()
        e.isCtrlPressed && e.key == Key.DirectionLeft -> container.player.previous()
        else -> return false
    }
    return true
}

/** Opening the app a second time brings the first window to the front instead. */
private fun onlyOne(home: File, onAgain: () -> Unit): Boolean {
    val note = File(home, "running")
    val local = InetAddress.getLoopbackAddress()
    runCatching { note.readText().split(' ').let { (port, word) -> Socket(local, port.toInt()).use { s -> s.soTimeout = 1_000; s.outputStream.write((word + "\n").toByteArray()); if (s.inputStream.bufferedReader().readLine() == word.reversed()) return false } } }
    val server = ServerSocket(0, 4, local)
    val word = java.util.UUID.randomUUID().toString()
    runCatching { note.writeText("${server.localPort} $word") }
    thread(isDaemon = true, name = "only one") {
        while (true) runCatching {
            server.accept().use { s ->
                s.soTimeout = 1_000
                if (s.inputStream.bufferedReader().readLine() == word) { s.outputStream.write((word.reversed() + "\n").toByteArray()); onAgain() }
            }
        }
    }
    return true
}
