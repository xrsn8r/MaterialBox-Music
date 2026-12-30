package app.materialbox.music.ui

import androidx.compose.ui.text.font.FontFamily
import app.materialbox.music.data.AppStyle
import app.materialbox.common.AppShapes
import app.materialbox.common.LocalPowerSave
import app.materialbox.common.pureBlack
import app.materialbox.common.standardDark
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import app.materialbox.music.data.ThemeMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.staticCompositionLocalOf
import app.materialbox.music.AppContainer

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

/**
 * Material 3 Expressive in the colours of the system (the wallpaper on a phone, the accent colour in Windows),
 * with the expressive spring-based motion scheme.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MusicTheme(mode: ThemeMode = ThemeMode.SYSTEM, pureBlack: Boolean = false, style: AppStyle = AppStyle.MATERIAL, content: @Composable () -> Unit) {
    val glass = style == AppStyle.GLASS
    val dark = glass || when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val black = glass || dark && pureBlack
    val colors = systemColors(dark).let { if (glass) GlassColors else if (black) it.pureBlack() else if (dark) it.standardDark() else it }
    CompositionLocalProvider(LocalDarkTheme provides dark, LocalPureBlack provides black, LocalLiquidGlass provides glass, LocalPowerSave provides rememberPowerSave()) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = if (glass) MotionScheme.standard() else MotionScheme.expressive(),
            typography = if (glass) GlassTypography else AppTypography,
            shapes = if (glass) GlassShapes else AppShapes,
            content = content,
        )
    }
}

/** Whether the app is currently dark, from the user's Light/Dark/System choice. Use this, not isSystemInDarkTheme(). */
val LocalDarkTheme = staticCompositionLocalOf { false }

/** True when dark mode is on and the Pure black (AMOLED) setting is enabled. */
val LocalPureBlack = staticCompositionLocalOf { false }

/**
 * MB Round everywhere, bold for titles. Small text has digits of one width, so clocks and counts don't jump.
 * The font is made in the MaterialBox repository (scripts/make-font.py).
 */
private val AppTypography: Typography = typography(AppFont)

private fun typography(font: FontFamily): Typography = Typography().let { base ->
    fun TextStyle.round(weight: FontWeight? = null, even: Boolean = false) =
        copy(fontFamily = font, fontWeight = weight ?: fontWeight, letterSpacing = 0.sp, fontFeatureSettings = if (even) "tnum" else null)
    base.copy(
        displayLarge = base.displayLarge.round(FontWeight.Bold),
        displayMedium = base.displayMedium.round(FontWeight.Bold),
        displaySmall = base.displaySmall.round(FontWeight.Bold),
        headlineLarge = base.headlineLarge.round(FontWeight.Bold),
        headlineMedium = base.headlineMedium.round(FontWeight.Bold),
        headlineSmall = base.headlineSmall.round(FontWeight.Bold),
        titleLarge = base.titleLarge.round(FontWeight.Bold),
        titleMedium = base.titleMedium.round(FontWeight.SemiBold),
        titleSmall = base.titleSmall.round(FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.round(),
        bodyMedium = base.bodyMedium.round(even = true),
        bodySmall = base.bodySmall.round(even = true),
        labelLarge = base.labelLarge.round(FontWeight.SemiBold, even = true),
        labelMedium = base.labelMedium.round(even = true),
        labelSmall = base.labelSmall.round(even = true),
    )
}

/** The same in Inter, whose large sizes stand a little closer together. */
private val GlassTypography: Typography = typography(GlassFont).let { t ->
    fun TextStyle.tight(size: Int) = copy(fontSize = size.sp, lineHeight = (size * 1.2f).sp, letterSpacing = (-0.6).sp)
    t.copy(headlineLarge = t.headlineLarge.tight(30), titleLarge = t.titleLarge.tight(22), titleSmall = t.titleSmall.copy(fontSize = 15.sp, lineHeight = 19.sp), bodyLarge = t.bodyLarge.copy(fontWeight = FontWeight.Medium), bodySmall = t.bodySmall.copy(fontSize = 13.sp))
}
