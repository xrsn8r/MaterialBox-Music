package app.materialbox.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.toArgb
import app.materialbox.music.AppContainer
import app.materialbox.music.MainActivity
import app.materialbox.music.MusicApp
import app.materialbox.music.R
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.common.attempt
import app.materialbox.music.ui.ArtworkColors
import app.materialbox.music.ui.Night
import app.materialbox.music.ui.SoftArt
import app.materialbox.music.ui.Vivid
import app.materialbox.music.ui.shade
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What's playing, on the home screen. Android calls this when a widget is added, removed or tapped. */
class PlayerWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as MusicApp).container
        val press = intent.action?.takeIf { it in PRESSES } ?: return super.onReceive(context, intent)
        // Starting to play counts as something you asked for, but only for a few seconds after the tap.
        val pending = goAsync()
        container.scope.launch { try { withTimeoutOrNull(9_000) { press(container, press) } } finally { pending?.finish() } }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = (context.applicationContext as MusicApp).container.widget.look(again = true)
    override fun onDeleted(context: Context, ids: IntArray) = (context.applicationContext as MusicApp).container.widget.look()

    companion object {
        const val PLAY = "app.materialbox.music.widget.PLAY"
        const val PAUSE = "app.materialbox.music.widget.PAUSE"
        const val NEXT = "app.materialbox.music.widget.NEXT"
        const val PREVIOUS = "app.materialbox.music.widget.PREVIOUS"
        private val PRESSES = setOf(PLAY, PAUSE, NEXT, PREVIOUS)

        internal suspend fun press(container: AppContainer, what: String) {
            // The app may only just have been started for this.
            container.own.connect()
            container.own.ready.first { it }
            container.connect.reach()
            val player = container.player; val now = player.now.value; val on = now.playing || now.loading
            if (now.queue.isEmpty()) return
            when (what) {
                // The picture may be old: what's asked for counts, not the opposite of what is.
                PLAY -> if (!on) player.toggle()
                PAUSE -> if (on) player.toggle()
                NEXT -> player.next()
                PREVIOUS -> player.previous()
            }
        }
    }
}

/** What a widget shows. */
internal data class WidgetState(val title: String? = null, val about: String? = null, val playing: Boolean = false, val cover: String? = null)

/** Keeps the widgets up to date while there are any. Nothing runs without one, and they only change when the music does. */
class WidgetUpdater(private val context: Context, private val container: AppContainer) {
    private val manager = AppWidgetManager.getInstance(context)
    private val self = ComponentName(context, PlayerWidget::class.java)
    /** How many times there was something to draw, or 0 without a widget. */
    private val wanted = MutableStateFlow(0)
    val canAdd get() = manager.isRequestPinAppWidgetSupported
    fun add() { manager.requestPinAppWidget(self, null, null) }

    /** Counts the widgets. New ones have to be drawn [again], even when nothing else changed. */
    fun look(again: Boolean = false) {
        val any = manager.getAppWidgetIds(self).isNotEmpty()
        wanted.value = if (!any) 0 else if (again || wanted.value == 0) wanted.value + 1 else wanted.value
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        look()
        container.scope.launch {
            wanted.flatMapLatest { if (it == 0) emptyFlow() else states() }.collectLatest { s ->
                val picture = s.cover?.let { attempt { picture(it) }.getOrNull() }
                val soft = s.cover?.let { attempt { SoftArt.load(context, it) }.getOrNull() }?.let(::backdrop)
                val seed = s.cover?.let { attempt { ArtworkColors.seed(context, it) }.getOrNull() } ?: PLAIN
                manager.updateAppWidget(manager.getAppWidgetIds(self), views(context, s, picture, soft, ArtworkColors.scheme(seed, false), ArtworkColors.scheme(seed, true)))
            }
        }
    }

    private suspend fun picture(address: String): Bitmap? =
        SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(address).size(COVER_PX).allowHardware(false).build()).image?.toBitmap()?.let { b ->
            val side = minOf(b.width, b.height)
            Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        }

    internal fun states(): Flow<WidgetState> = combine(container.player.now, container.connect.state, container.library.covers, container.library.state, container.own.ready) { now, connect, _, _, ready ->
        // Before the songs from last time are back, "nothing" isn't true yet.
        if (!ready) return@combine null
        val song = now.songId?.let(container::song) ?: return@combine WidgetState()
        WidgetState(song.title, listOfNotNull(song.artist, connect.elsewhere?.name).joinToString(" · ").ifEmpty { null }, now.playing || now.loading, cover(song))
    }.distinctUntilChanged().let { all -> kotlinx.coroutines.flow.flow { all.collect { if (it != null) emit(it) } } }

    private suspend fun cover(song: Song): String? = attempt {
        if (song.fromAddon) song.coverUrl ?: container.library.cover(song)?.path
        else (if (song.albumId == MusicParser.LOOSE) container.library.cover(song) else container.library.state.value.album(song.albumId)?.let { container.library.cover(it) })?.path
    }.getOrNull()

    internal companion object {
        const val COVER_PX = 384
        /** For covers without a colour. */
        val PLAIN = 0xFF5B6B9C.toInt()

        /** The player page's background: the blurred cover glowing in from the edges of almost black. Widgets stretch it to their size. */
        fun backdrop(art: ImageBitmap): Bitmap {
            val w = art.width; val h = art.height; val shade = shade(art); val night = Night.toArgb() and 0xFFFFFF
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
                Canvas(out).apply {
                    drawColor(Night.toArgb())
                    drawBitmap(art.asAndroidBitmap(), 0f, 0f, Paint().apply { alpha = ((1 - shade) * 255).toInt(); colorFilter = Vivid.asAndroidColorFilter() })
                    drawPaint(Paint().apply { shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * 0.6f, night or (0x73 shl 24), night, Shader.TileMode.CLAMP) })
                }
            }
        }

        fun views(context: Context, s: WidgetState, picture: Bitmap?, soft: Bitmap?, light: ColorScheme, dark: ColorScheme): RemoteViews {
            fun open() = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            fun press(what: String) = PendingIntent.getBroadcast(context, 0, Intent(context, PlayerWidget::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)
            fun layout(id: Int, coverDp: Float? = null) = RemoteViews(context.packageName, id).apply {
                val square = id == R.layout.widget_square
                // Always light text and buttons there, by day as well.
                val onPicture = square || soft != null
                val day = if (soft != null) dark else light
                fun tint(view: Int, how: String, of: (ColorScheme) -> Color) = setColorStateList(view, how, ColorStateList.valueOf(of(day).toArgb()), ColorStateList.valueOf(of(dark).toArgb()))
                fun ink(view: Int, of: (ColorScheme) -> Color) = if (onPicture) setTextColor(view, of(dark).toArgb()) else setColorInt(view, "setTextColor", of(light).toArgb(), of(dark).toArgb())
                tint(android.R.id.background, "setBackgroundTintList") { it.surfaceContainerHigh }
                setOnClickPendingIntent(android.R.id.background, open())
                setContentDescription(android.R.id.background, if (s.title == null) "MB Music" else listOfNotNull(s.title, s.about).joinToString())
                if (coverDp != null) { setViewLayoutWidth(R.id.cover, coverDp, TypedValue.COMPLEX_UNIT_DIP); setViewLayoutHeight(R.id.cover, coverDp, TypedValue.COMPLEX_UNIT_DIP) }
                if (picture != null) setImageViewBitmap(R.id.cover, picture) else setImageViewResource(R.id.cover, R.drawable.ic_widget_note)
                if (!square) { if (soft != null) setImageViewBitmap(R.id.backdrop, soft) else setImageViewResource(R.id.backdrop, 0) }
                if (!square) tint(R.id.cover, "setBackgroundTintList") { it.primaryContainer }
                if (id != R.layout.widget_small) {
                    setTextViewText(R.id.title, s.title ?: "MB Music"); ink(R.id.title) { it.onSurface }
                    setTextViewText(R.id.artist, if (s.title == null) context.getString(R.string.widget_empty) else s.about.orEmpty()); ink(R.id.artist) { it.onSurfaceVariant }
                    setViewVisibility(R.id.artist, if (s.title != null && s.about == null) View.GONE else View.VISIBLE)
                }
                val controls = if (s.title == null) View.GONE else View.VISIBLE
                setViewVisibility(R.id.toggle, controls)
                setImageViewResource(R.id.toggle, if (s.playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
                setContentDescription(R.id.toggle, if (s.playing) "Pause" else "Play")
                tint(R.id.toggle, "setBackgroundTintList") { it.primary }; tint(R.id.toggle, "setImageTintList") { it.onPrimary }
                setOnClickPendingIntent(R.id.toggle, press(if (s.playing) PlayerWidget.PAUSE else PlayerWidget.PLAY))
                if (id == R.layout.widget_row || id == R.layout.widget_large) for ((view, what, name) in listOf(Triple(R.id.previous, PlayerWidget.PREVIOUS, "Previous"), Triple(R.id.next, PlayerWidget.NEXT, "Next"))) {
                    setViewVisibility(view, controls); setContentDescription(view, name)
                    tint(view, "setImageTintList") { it.onSurface }; setOnClickPendingIntent(view, press(what))
                }
            }
            // The launcher takes the largest one that fits.
            return RemoteViews(mapOf(
                SizeF(110f, 40f) to layout(R.layout.widget_small), SizeF(230f, 48f) to layout(R.layout.widget_row), SizeF(110f, 110f) to layout(R.layout.widget_square),
                SizeF(300f, 110f) to layout(R.layout.widget_large, 86f), SizeF(300f, 150f) to layout(R.layout.widget_large, 126f),
            ))
        }
    }
}
