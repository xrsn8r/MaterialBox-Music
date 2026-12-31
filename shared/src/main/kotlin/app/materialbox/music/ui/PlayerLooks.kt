package app.materialbox.music.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.materialbox.music.data.PlayerStyle

/** Secondary text and quiet icons on the player. */
internal val Soft = Color.White.copy(alpha = 0.7f)

/** The cover fills the top of the page and melts into it. */
internal val PlayerStyle.fills get() = this == PlayerStyle.MB

/** Whether the player's buttons are glass. The Apple Music style only has bare icons. */
internal val glassPlayer: Boolean @Composable get() = LocalLiquidGlass.current && LocalPlayerStyle.current != PlayerStyle.APPLE

/** The player is always dark, with the colours of the cover. */
@Composable
internal fun PlayerTheme(style: PlayerStyle, seed: Int, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDarkTheme provides true, LocalPureBlack provides false) {
        ArtworkTheme(seed) { CompositionLocalProvider(LocalContentColor provides Color.White, LocalPlayerStyle provides style, content = content) }
    }
