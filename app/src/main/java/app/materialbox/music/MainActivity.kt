package app.materialbox.music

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
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalDarkTheme
import app.materialbox.music.ui.LocalSheetBackdrop
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.SheetBackdrop

class MainActivity : ComponentActivity() {
    private val container get() = (application as MusicApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(0, 0))
        super.onCreate(savedInstanceState)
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

    override fun onStart() { super.onStart(); container.player.connect(); container.updates.appOpened() }
    override fun onStop() { super.onStop(); container.player.saveNow() }
}
