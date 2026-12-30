package app.materialbox.music

import app.materialbox.music.ui.pictureLoader
import coil3.SingletonImageLoader
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.common.attempt
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.LocalHidden
import app.materialbox.music.ui.BackActions
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalBackActions
import app.materialbox.common.LocalSheetBackdrop
import app.materialbox.music.ui.LocalToasts
import app.materialbox.common.LocalWindowChrome
import app.materialbox.music.ui.MINI_HEIGHT
import app.materialbox.music.ui.MINI_WIDTH
import app.materialbox.music.ui.MiniPlayer
import app.materialbox.music.ui.MusicTheme
import app.materialbox.common.SheetBackdrop
import app.materialbox.music.ui.Shortcuts
import app.materialbox.music.ui.Toasts
import app.materialbox.common.WindowChrome
import app.materialbox.music.ui.miniPlace
import app.materialbox.music.ui.screens
import java.awt.Point
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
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
    SingletonImageLoader.setSafe(::pictureLoader)
    val container = make(home)
    application {
        val desk = remember { container.desk.value }
        val state = rememberWindowState(if (desk.maximized) WindowPlacement.Maximized else WindowPlacement.Floating, position = WindowPosition.Aligned(Alignment.Center), size = remember { fitting(desk.width, desk.height) })
        var closing by remember { mutableStateOf(false) }
        var shown by remember { mutableStateOf(Shown.APP) }
        val tray = rememberTrayState()
        /** Where the mini player was dragged to. */
        var place by remember { mutableStateOf<Point?>(null) }
        val quit: () -> Unit = {
            if (!closing) {
                closing = true
                val max = state.placement == WindowPlacement.Maximized
                val size = if (max) desk.width to desk.height else state.size.width.value.toInt() to state.size.height.value.toInt()
                container.saveDesk(container.desk.value.let { it.copy(width = size.first, height = size.second, maximized = max, miniX = place?.x ?: it.miniX, miniY = place?.y ?: it.miniY) })
                container.close()
                // The window is gone already. What was just starred or added still reaches the server.
                container.scope.launch { withTimeoutOrNull(4_000) { attempt { container.sync.sync() } }; exitApplication(); exitProcess(0) }
            }
        }
        container.updates.quit = quit
        val close: () -> Unit = {
            val now = container.own.now.value
            // Only music from this PC would stop, so there's nothing to stay for otherwise.
            if (isTraySupported && container.desk.value.keepPlaying && (now.playing || now.loading)) {
                shown = Shown.ICON
                if (!container.desk.value.toldAboutIcon) {
                    container.saveDesk(container.desk.value.copy(toldAboutIcon = true))
                    tray.sendNotification(Notification("Still playing", "MB Music is next to the clock. Right-click it to quit."))
                }
            } else quit()
        }
        val openApp: () -> Unit = { shown = Shown.APP; toFront() }
        val openMini: () -> Unit = { shown = Shown.MINI }
        if (isTraySupported && !closing && shown != Shown.APP) {
            val now by container.player.now.collectAsState()
            Tray(painterResource("icon.png"), tray, now.songId?.let(container::song)?.let { s -> listOfNotNull(s.title, s.artist).joinToString(" – ").take(60) } ?: "MB Music", onAction = openApp) {
                Item("Open MB Music", onClick = openApp)
                if (shown != Shown.MINI) Item("Mini player", onClick = openMini)
                Separator()
                Item(if (now.playing || now.loading) "Pause" else "Play", enabled = now.queue.isNotEmpty()) { container.player.toggle() }
                Item("Next", enabled = now.queue.isNotEmpty()) { container.player.next() }
                Item("Previous", enabled = now.queue.isNotEmpty()) { container.player.previous() }
                Separator()
                Item("Quit", onClick = quit)
            }
        }
        val back = remember { BackActions() }
        val shortcuts = remember { Shortcuts() }
        // Text fields need the space bar and the arrows for themselves.
        var typing by remember { mutableIntStateOf(0) }
        Window(close, state, visible = !closing && shown == Shown.APP, title = "MB Music", icon = painterResource("icon.png"), undecorated = true, onPreviewKeyEvent = { keys(it, container, typing > 0, back, shortcuts, openMini) }) {
            window.minimumSize = Dimension(820, 560)
            val chrome = remember(window, state) { WindowChrome(window, state, close, openMini) }
            toFront = { shown = Shown.APP; state.isMinimized = false; java.awt.EventQueue.invokeLater { window.toFront(); window.requestFocus() } }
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
                LocalSheetBackdrop provides remember { SheetBackdrop() }, LocalToasts provides remember { Toasts() }, LocalHidden provides state.isMinimized,
            ) {
                InterceptPlatformTextInput({ request, next -> typing++; try { next.startInputMethod(request) } finally { typing-- } }) {
                    // A moment until the settings are read, so the app never flashes the wrong colours.
                    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
                    prefs?.let { p -> MusicTheme(p.theme, p.pureBlack) { AppRoot(signedIn = p.token != null, shortcuts) } }
                }
            }
        }
        if (shown == Shown.MINI && !closing) {
            val at = remember { miniPlace(container.desk.value.miniX, container.desk.value.miniY, screens(), GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds) }
            val mini = rememberWindowState(position = WindowPosition(at.x.dp, at.y.dp), size = DpSize(MINI_WIDTH.dp, MINI_HEIGHT.dp))
            // Going back or searching is about the whole app.
            val own = remember { BackActions() }; val find = remember { Shortcuts().apply { search = { openApp(); shortcuts.search() } } }
            Window(close, mini, title = "MB Music", icon = painterResource("icon.png"), undecorated = true, transparent = true, resizable = false, alwaysOnTop = true, onPreviewKeyEvent = { keys(it, container, false, own, find, openApp) }) {
                DisposableEffect(window) {
                    val moved = object : ComponentAdapter() { override fun componentMoved(e: ComponentEvent) { place = window.location } }
                    window.addComponentListener(moved)
                    onDispose { window.removeComponentListener(moved); place?.let { container.saveDesk(container.desk.value.copy(miniX = it.x, miniY = it.y)) } }
                }
                CompositionLocalProvider(LocalAppContainer provides container) {
                    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
                    prefs?.let { p -> MusicTheme(p.theme, p.pureBlack) { MiniPlayer(window, openApp, close) } }
                }
            }
        }
    }
}

/** What there is to see of the app while it runs. */
private enum class Shown { APP, MINI, /** Only the icon by the clock. */ ICON }

/** Space plays and pauses, Ctrl with the arrows skips, Ctrl+F searches, Ctrl+M is the mini player and Escape goes back. */
internal fun keys(e: KeyEvent, container: AppContainer, typing: Boolean, back: BackActions, shortcuts: Shortcuts, mini: () -> Unit = {}): Boolean {
    if (e.type != KeyEventType.KeyDown) return e.key == Key.Spacebar && !typing
    when {
        e.key == Key.Escape -> return back.back()
        e.isCtrlPressed && e.key == Key.F -> shortcuts.search()
        e.isCtrlPressed && e.key == Key.M -> mini()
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
