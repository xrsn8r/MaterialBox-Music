package app.materialbox.music.ui

import androidx.compose.material3.Switch
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.layout.BoxScope
import app.materialbox.music.data.Film
import app.materialbox.common.Profile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.skia.Image
import org.jetbrains.skia.EncodedImageFormat
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.materialbox.music.BuildInfo
import app.materialbox.music.data.Addition
import app.materialbox.common.attempt
import app.materialbox.music.player.isWindows
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager

// What the shared screens need from the system. The phone app has a file with the same functions.

internal const val thisDevice = "PC"
internal const val isPhone = false
internal val appVersion: String get() = BuildInfo.VERSION
internal val canBlur: Boolean get() = true

/** Windows' accent colour, read once. */
private val accentSeed: Int by lazy {
    val found = if (!isWindows) null else runCatching {
        val p = ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\DWM", "/v", "AccentColor").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText(); p.waitFor(3, TimeUnit.SECONDS)
        // Stored as ABGR.
        Regex("0x([0-9a-fA-F]{1,8})").find(text)?.groupValues?.get(1)?.toLong(16)?.toInt()?.let { v -> 0xFF000000.toInt() or (v and 0xFF shl 16) or (v and 0xFF00) or (v shr 16 and 0xFF) }
    }.getOrNull()
    found ?: 0xFF5B6B9E.toInt()
}

/** The accent colour is for what matters most on a page. Chosen things and quiet buttons are white or black glass. */
@Composable
internal fun systemColors(dark: Boolean): ColorScheme = remember(dark) {
    ArtworkColors.scheme(accentSeed, dark).let { it.copy(secondaryContainer = it.onSurface.copy(alpha = if (dark) 0.16f else 0.1f), onSecondaryContainer = it.onSurface) }
}

/** Our own font: Outfit with rounded corners. */
val AppFont = FontFamily(
    Font("font/mb_round_regular.ttf", FontWeight.Normal),
    Font("font/mb_round_medium.ttf", FontWeight.Medium),
    Font("font/mb_round_semibold.ttf", FontWeight.SemiBold),
    Font("font/mb_round_bold.ttf", FontWeight.Bold),
)

/** Only the phone has the Liquid glass style. */
val GlassFont = AppFont

/** PCs have no battery saver that apps should mind. */
@Composable
internal fun rememberPowerSave(): Boolean = false

/** Windows' own passkey prompt isn't used yet, so signing in to sync goes with a code. */
@Composable
internal fun rememberAskPasskey(): AskPasskey? = LocalAskPasskey.current

/** Below the strip at the top that moves the window. */
internal fun Modifier.belowStatusBar() = padding(top = TitleStrip)
internal val TitleStrip = 40.dp

internal suspend fun loadPixels(context: PlatformContext, url: String, size: Int, agent: String? = null): Pixels? {
    val request = ImageRequest.Builder(context).data(url).size(size).apply { if (agent != null) httpHeaders(NetworkHeaders.Builder().set("User-Agent", agent).build()) }.build()
    val b = (SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null).image.toBitmap()
    val bytes = b.readPixels(ImageInfo(b.width, b.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), b.width * 4) ?: return null
    // Four bytes, blue first: as one little-endian number that's ARGB.
    return Pixels(IntArray(b.width * b.height).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }, b.width, b.height)
}

internal fun Pixels.toImage(): ImageBitmap {
    val bytes = ByteBuffer.allocate(argb.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asIntBuffer().put(argb) }.array()
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    return Bitmap().also { it.installPixels(info, bytes, width * 4) }.asComposeImageBitmap()
}

internal fun mirrored(art: ImageBitmap, scale: Float, left: Float): Brush {
    val edge = minOf(art.width, art.height)
    val square = ImageBitmap(edge, edge)
    Canvas(square).drawImageRect(art, IntOffset((art.width - edge) / 2, (art.height - edge) / 2), IntSize(edge, edge), IntOffset.Zero, IntSize(edge, edge), Paint())
    return ShaderBrush(ImageShader(square, TileMode.Mirror, TileMode.Mirror)).apply { transform = Matrix().apply { translate(left); scale(scale, scale) } }
}

/** What Escape and the mouse's back button do: the last one that's enabled goes first. */
class BackActions {
    internal class One(var enabled: Boolean, var act: () -> Unit)
    internal val all = mutableStateListOf<One>()
    /** False when there was nothing to go back from here. */
    fun back(): Boolean = all.lastOrNull { it.enabled }?.also { it.act() } != null
}
val LocalBackActions = staticCompositionLocalOf { BackActions() }

@Composable
internal fun OnBack(enabled: Boolean, onBack: () -> Unit) {
    val actions = LocalBackActions.current
    val act by rememberUpdatedState(onBack)
    val one = remember { BackActions.One(enabled) { act() } }
    one.enabled = enabled
    DisposableEffect(actions) { actions.all += one; onDispose { actions.all -= one } }
}

/** A mouse has no back swipe. */
@Composable
internal fun OnBackSwipe(enabled: Boolean, onProgress: suspend (Float) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) = OnBack(enabled, onBack)

/** Short messages at the bottom of the window. */
class Toasts { internal var text by mutableStateOf<String?>(null); internal var count by mutableStateOf(0); fun show(what: String) { text = what; count++ } }
val LocalToasts = staticCompositionLocalOf { Toasts() }

@Composable
internal fun rememberToast(): (String) -> Unit { val toasts = LocalToasts.current; return remember(toasts) { toasts::show } }

@Composable
internal fun rememberPaste(): suspend () -> String? = { withContext(Dispatchers.IO) { runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull() } }

@Composable
internal fun rememberPrivateCopy(): (String) -> Unit {
    val say = rememberToast()
    return { link -> if (runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(link), null) }.isSuccess) say("Link copied") }
}

/** Windows has no share menu for apps like this one, so the link is copied. */
@Composable
internal fun rememberSendLink(): (link: String, name: String) -> Unit { val copy = rememberPrivateCopy(); return { link, _ -> copy(link) } }

@Composable
internal fun rememberTorrentPicker(onPicked: (Addition.Torrent?) -> Unit): () -> Unit {
    val container = LocalAppContainer.current; val scope = rememberCoroutineScope()
    return {
        val dialog = FileDialog(null as Frame?, "Choose a torrent file", FileDialog.LOAD).apply { file = "*.torrent"; isVisible = true }
        dialog.files.firstOrNull()?.let { f -> scope.launch { onPicked(attempt { container.readTorrent(f) }.getOrNull()) } }
    }
}

@Composable
internal fun rememberPicturePicker(onPicked: (ByteArray?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        val dialog = FileDialog(null as Frame?, "Choose a picture", FileDialog.LOAD).apply { file = "*.jpg;*.jpeg;*.png;*.webp"; isVisible = true }
        dialog.files.firstOrNull()?.let { f -> scope.launch { onPicked(attempt { withContext(Dispatchers.IO) { f.readBytes() } }.getOrNull()) } }
    }
}

/** Buttons to scroll with, as a mouse wheel only goes up and down. They show while the mouse is over the row. */
@Composable
internal fun Sideways(state: ScrollableState, modifier: Modifier, content: @Composable () -> Unit) {
    val hover = remember { MutableInteractionSource() }; val over by hover.collectIsHoveredAsState()
    val scope = rememberCoroutineScope()
    Box(modifier.hoverable(hover)) {
        content()
        @Composable fun Arrow(shown: Boolean, icon: ImageVector, label: String, by: Float, at: Alignment) = AnimatedVisibility(over && shown, Modifier.align(at).padding(horizontal = 8.dp), enter = fadeIn(), exit = fadeOut()) {
            FilledTonalIconButton({ scope.launch { state.animateScrollBy(by) } }, Modifier.size(44.dp)) { Icon(icon, label) }
        }
        Arrow(state.canScrollBackward, Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Back", -700f, Alignment.CenterStart)
        Arrow(state.canScrollForward, Icons.AutoMirrored.Rounded.KeyboardArrowRight, "More", 700f, Alignment.CenterEnd)
    }
}

/** The right mouse button. */
internal fun Modifier.onMenuClick(open: () -> Unit): Modifier = pointerInput(open) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Main)
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed && e.changes.none { it.isConsumed }) { e.changes.forEach { it.consume() }; open() }
        }
    }
}

/** Where downloads go. It can be another drive. */
@Composable
internal fun DownloadFolder() {
    val container = LocalAppContainer.current
    val desk by container.desk.collectAsState()
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("New downloads go to ${container.downloadFolder.path}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ scope.launch { chooseFolder(container.downloadFolder)?.let { container.saveDesk(desk.copy(folder = it.path)) } } }) { Text("Change folder") }
            if (desk.folder != null) TextButton({ container.saveDesk(desk.copy(folder = null)) }) { Text("Use the Music folder") }
        }
    }
}

private suspend fun chooseFolder(now: File): File? = withContext(Dispatchers.IO) {
    var picked: File? = null
    SwingUtilities.invokeAndWait {
        if (isWindows) runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val chooser = JFileChooser(generateSequence(now) { it.parentFile }.firstOrNull { it.isDirectory }).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Folder for downloads" }
        if (chooser.showDialog(null, "Use this folder") == JFileChooser.APPROVE_OPTION) picked = chooser.selectedFile
    }
    picked
}

internal const val shareLabel = "Save picture"

/** Tests take the picture themselves. */
val LocalShare = staticCompositionLocalOf<(suspend (ImageBitmap, String) -> Unit)?> { null }

@Composable
internal fun rememberShare(): suspend (ImageBitmap, String) -> Unit {
    val toast = rememberToast()
    return LocalShare.current ?: { picture, name ->
        val dialog = FileDialog(null as Frame?, "Save picture", FileDialog.SAVE).apply { file = "$name.png"; isVisible = true }
        val to = dialog.file?.let { File(dialog.directory, if (it.endsWith(".png", true)) it else "$it.png") }
        if (to != null) toast(if (withContext(Dispatchers.IO) { runCatching { to.writeBytes(picture.png()) } }.isSuccess) "Saved as ${to.name}" else "The picture couldn't be saved there")
    }
}

internal fun ImageBitmap.png(): ByteArray = Image.makeFromBitmap(asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes

@Composable internal fun WidgetSetting() = Unit

/** Whether closing the window stops the music. */
@Composable
internal fun WindowSetting() {
    val container = LocalAppContainer.current
    val desk by container.desk.collectAsStateWithLifecycle()
    Setting("Keep playing when closed", "If you close the window while music plays, it goes on with an icon by the clock", desk.keepPlaying) { container.saveDesk(container.desk.value.copy(keepPlaying = it)) }
}

/** Only Android has this. */
@Composable internal fun UsbSetting(on: Boolean) = Unit

// Windows has no other app of the family next to it yet.
@Composable internal fun FamilyApps(me: Profile?) = Unit
@Composable internal fun ContinueWithAccount() = Unit
@Composable internal fun SharedKey() = Unit
@Composable internal fun rememberFilm(film: Film): (() -> Unit)? = null

/** Only on Android. */
@Composable internal fun rememberSaveCsv(): ((name: String, rows: List<app.materialbox.music.data.Csv.Row>) -> Unit)? = null

// Glass is only on the phone, for now.
@Composable internal fun LiquidUnder(modifier: Modifier = Modifier, behind: @Composable () -> Unit, clear: Boolean = false, over: @Composable BoxScope.() -> Unit) = Box(modifier) { behind(); over() }
@Composable internal fun Modifier.seenThroughGlass(): Modifier = this
@Composable internal fun Modifier.clearGlass(shape: Shape = CircleShape): Modifier = pane(shape)
@Composable internal fun Modifier.windowGlass(shape: Shape, inside: Boolean = false): Modifier = pane(shape)
@Composable internal fun <T> GlassSegments(all: List<Pair<T, String>>, chosen: T, modifier: Modifier = Modifier, onChoose: (T) -> Unit) = Pills(all, chosen, modifier, 0.dp, onChoose)
@Composable internal fun LiquidEdge(amount: () -> Float) = Unit
@Composable internal fun GlassSwitch(on: Boolean, modifier: Modifier = Modifier) = Switch(on, null, modifier)
