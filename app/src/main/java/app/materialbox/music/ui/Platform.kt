package app.materialbox.music.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import app.materialbox.music.data.Csv
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.player.UsbSound
import java.text.DecimalFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.ScrollableState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import app.materialbox.music.BuildConfig
import app.materialbox.music.R
import app.materialbox.music.data.Addition
import app.materialbox.common.attempt
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// What the shared screens need from the system. The Windows app has a file with the same functions.

internal const val thisDevice = "phone"
internal const val isPhone = true
internal val appVersion: String get() = BuildConfig.VERSION_NAME

/** Live blur is only quick enough on Android 16 and later. */
internal val canBlur: Boolean get() = Build.VERSION.SDK_INT >= 36

/** The wallpaper's colours. */
@Composable
internal fun systemColors(dark: Boolean): ColorScheme = LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }

/** Our own font: Outfit with rounded corners. */
val AppFont = FontFamily(
    Font(R.font.mb_round_regular, FontWeight.Normal),
    Font(R.font.mb_round_medium, FontWeight.Medium),
    Font(R.font.mb_round_semibold, FontWeight.SemiBold),
    Font(R.font.mb_round_bold, FontWeight.Bold),
)

/** For the Liquid glass style. One file holds every weight. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val GlassFont = FontFamily(listOf(400, 500, 600, 700).map { Font(R.font.inter, FontWeight(it), variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(it))) })

internal fun Modifier.belowStatusBar() = statusBarsPadding()

/** Loads a picture for its colours, at about [size]. [agent] is what the request calls itself. */
internal suspend fun loadPixels(context: PlatformContext, url: String, size: Int, agent: String? = null): Pixels? {
    val request = ImageRequest.Builder(context).data(url).size(size).allowHardware(false).apply { if (agent != null) httpHeaders(NetworkHeaders.Builder().set("User-Agent", agent).build()) }.build()
    val b = (SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null).image.toBitmap()
    return Pixels(IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, b.width, b.height)
}

internal fun Pixels.toImage(): ImageBitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

/** The middle square of [art], [scale] times as large and [left] from the edge, repeating as its own mirror image. */
internal fun mirrored(art: ImageBitmap, scale: Float, left: Float): Brush {
    val whole = art.asAndroidBitmap()
    val edge = minOf(whole.width, whole.height)
    val square = if (whole.width == whole.height) whole else Bitmap.createBitmap(whole, (whole.width - edge) / 2, (whole.height - edge) / 2, edge, edge)
    return ShaderBrush(BitmapShader(square, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply { setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate(left, 0f) }) })
}

/** A finger scrolls [content] sideways by itself. */
@Composable
internal fun Sideways(state: ScrollableState, modifier: Modifier, content: @Composable () -> Unit) = Box(modifier) { content() }

/** Phones have no right mouse button. */
internal fun Modifier.onMenuClick(open: () -> Unit): Modifier = this

/** Android keeps downloads inside the app. */
@Composable
internal fun DownloadFolder() = Unit

@Composable
internal fun OnBack(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

/** A back swipe that moves something along with the finger, from 0 to 1. */
@Composable
internal fun OnBackSwipe(enabled: Boolean, onProgress: suspend (Float) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) = PredictiveBackHandler(enabled) { progress ->
    try {
        progress.collect { onProgress(it.progress) }
        onBack()
    } catch (e: CancellationException) { onCancel(); throw e }
}

@Composable
internal fun rememberToast(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) { { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }
}

@Composable
internal fun rememberPaste(): suspend () -> String? {
    val clipboard = LocalClipboard.current; val context = LocalContext.current
    return { clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString() }
}

/** For links that can hold a private key: Android is told not to show them in its "copied" preview. */
@Composable
internal fun rememberPrivateCopy(): (String) -> Unit {
    val context = LocalContext.current
    return { link ->
        val clip = ClipData.newPlainText("Addon link", link)
        // The name of ClipDescription.EXTRA_IS_SENSITIVE, which Android 12 doesn't have yet.
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        // Newer versions of Android say so themselves.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
    }
}

/** Lets you choose a torrent file. [onPicked] gets null when it was something else. */
@Composable
internal fun rememberTorrentPicker(onPicked: (Addition.Torrent?) -> Unit): () -> Unit {
    val container = LocalAppContainer.current; val context = LocalContext.current; val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch { onPicked(attempt { container.readTorrent(context, uri) }.getOrNull()) }
    }
    return { pick.launch("*/*") }
}

/** Lets you choose a picture. [onPicked] gets null when it can't be read. */
@Composable
internal fun rememberPicturePicker(onPicked: (ByteArray?) -> Unit): () -> Unit {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch { onPicked(attempt { withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } }.getOrNull()) }
    }
    return { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/** Dark in light mode, but white on the player, which is always dark. */
@Composable
internal fun StatusIcons(sheet: PlayerSheet) {
    val window = LocalActivity.current?.window ?: return
    val light = !LocalDarkTheme.current
    val covering by remember { derivedStateOf { sheet.open.value > 0.9f } }
    DisposableEffect(window, light, covering) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        fun set(on: Boolean) { bars.isAppearanceLightStatusBars = on; bars.isAppearanceLightNavigationBars = on }
        set(!covering && light)
        onDispose { set(light) }
    }
}

internal const val shareLabel = "Share"

/** Hands a picture to another app. Only this one folder can be read by others, and only the file they're given. */
@Composable
internal fun rememberShare(): suspend (ImageBitmap, String) -> Unit {
    val context = LocalContext.current; val toast = rememberToast()
    return { picture, name ->
        val uri = attempt { withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "shared").apply { mkdirs() }.resolve("$name.png")
            // From the graphics chip's memory into the app's.
            val bitmap = picture.asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        } }.getOrNull()
        val send = uri?.let { Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, it).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newUri(context.contentResolver, name, it) } }
        if (send == null || runCatching { context.startActivity(Intent.createChooser(send, null)) }.isFailure) toast("The picture couldn't be shared")
    }
}

/** Hands a link to another app. */
@Composable
internal fun rememberSendLink(): (link: String, name: String) -> Unit {
    val context = LocalContext.current; val toast = rememberToast()
    return { link, name ->
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link).putExtra(Intent.EXTRA_TITLE, name)
        if (runCatching { context.startActivity(Intent.createChooser(send, null)) }.isFailure) toast("The link couldn't be shared")
    }
}

/** Puts the widget on the home screen, on launchers that can be asked to. */
@Composable
internal fun WidgetSetting() {
    val widget = LocalAppContainer.current.widget
    if (!widget.canAdd) return
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) { Text("Home screen widget", style = MaterialTheme.typography.bodyLarge); Note("What's playing, with its controls") }
        FilledTonalButton(widget::add) { Text("Add") }
    }
}

@Composable internal fun WindowSetting() = Unit

/** Not there before Android 14, which was the first that could do it. */
@Composable
internal fun UsbSetting(on: Boolean) {
    if (!UsbSound.possible) return
    val container = LocalAppContainer.current
    val device by container.usb.device.collectAsStateWithLifecycle(); val playing by container.usb.playing.collectAsStateWithLifecycle()
    Setting("Bit-perfect over USB", "Sends songs to USB headphones or a DAC exactly as they are in the file. Even volume, crossfade and the equalizer rest meanwhile, and the volume buttons may do nothing, so turn your device down first", on) { container.settings.setBitPerfect(it) }
    if (on) Note(playing?.let { "Now playing: ${it.bits}-bit, ${DecimalFormat("#.#").format(it.rate / 1000.0)} kHz to ${it.device}" } ?: device?.let { "$it is ready" } ?: "No USB device that can do this is plugged in")
}

@Composable
internal fun rememberPowerSave(): Boolean = app.materialbox.common.rememberPowerSave()

/** Asks where to save the table, and writes it there. */
@Composable
internal fun rememberSaveCsv(): ((name: String, rows: List<Csv.Row>) -> Unit)? {
    val context = LocalContext.current; val toast = rememberToast(); val scope = LocalAppContainer.current.scope
    // The app can be closed for memory while the system's page is open, and then there's nothing to write any more.
    var rows by remember { mutableStateOf<List<Csv.Row>?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val all = rows; rows = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val done = all != null && attempt { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Csv.write(all).toByteArray()) } } }.isSuccess
            toast(if (done) "Saved with ${songCount(all.size)}" else "The file couldn't be saved. Try again")
        }
    }
    return { name, all -> rows = all; if (runCatching { save.launch(Csv.fileName(name)) }.isFailure) toast("This phone has no app to save files with") }
}
