package app.materialbox.music

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.materialbox.music.data.Addition
import app.materialbox.music.data.attempt
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalDarkTheme
import app.materialbox.music.ui.LocalSheetBackdrop
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.SheetBackdrop
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container get() = (application as MusicApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(0, 0))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        setContent {
            CompositionLocalProvider(LocalAppContainer provides container, LocalSheetBackdrop provides remember { SheetBackdrop() }) {
                // A few milliseconds until the settings are read, so the app never flashes the wrong mode.
                val prefs by container.settings.prefs.collectAsStateWithLifecycle()
                val p = prefs ?: return@CompositionLocalProvider
                MusicTheme(p.theme, p.pureBlack) {
                    val dark = LocalDarkTheme.current
                    LaunchedEffect(dark) {
                        val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    }
                    AppRoot(signedIn = p.token != null)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }

    /** A magnet link or torrent file opened with the app, or a link shared to it. Nothing is added before you say so. */
    private fun receive(intent: Intent) {
        val uri = intent.data
        when {
            intent.action == Intent.ACTION_SEND -> container.incoming.value = intent.getStringExtra(Intent.EXTRA_TEXT)?.let(Addition::parse)
            intent.action == Intent.ACTION_VIEW && uri?.scheme == "magnet" -> container.incoming.value = Addition.parse(uri.toString())
            intent.action == Intent.ACTION_VIEW && uri?.scheme == "content" -> lifecycleScope.launch { container.incoming.value = attempt { container.readTorrent(this@MainActivity, uri) }.getOrNull() }
        }
    }

    override fun onStart() { super.onStart(); container.player.connect(); container.updates.appOpened(); container.sync.request(500) }
    override fun onStop() { super.onStop(); container.player.saveNow(); container.sync.flush() }
}
