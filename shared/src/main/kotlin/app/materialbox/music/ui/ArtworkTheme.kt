package app.materialbox.music.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import coil3.compose.LocalPlatformContext
import coil3.PlatformContext
import app.materialbox.music.data.attempt
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.score.Score
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Colours taken from artwork, the same way Android derives its palette from the wallpaper:
 * quantize the image, score the candidates, and build a tonal-spot scheme from the winner.
 */
object ArtworkColors {
    private val seeds = ConcurrentHashMap<String, Int>()
    private const val NONE = 0

    /** Seed colour for an image, or null if it can't be loaded or has no usable colour. */
    suspend fun seed(context: PlatformContext, url: String): Int? {
        seeds[url]?.let { return it.takeIf { s -> s != NONE } }
        val picture = loadPixels(context, url, 96) ?: return null
        val seed = withContext(Dispatchers.Default) { seedFromPixels(picture.argb) }
        seeds[url] = seed ?: NONE
        return seed
    }

    /** What [seed] found earlier; 0 for a picture without a colour. */
    fun known(url: String?): Int? = url?.let(seeds::get)

    /** Pure: the most suitable theme colour in these ARGB pixels (null if all grey). */
    fun seedFromPixels(pixels: IntArray): Int? {
        val opaque = pixels.filter { (it ushr 24) == 0xFF }.toIntArray()
        if (opaque.isEmpty()) return null
        val quantized = QuantizerCelebi.quantize(opaque, 128)
        // fallback = 0 marks "nothing colourful"; filter drops greys and tiny areas.
        return Score.score(quantized, 1, 0, true).firstOrNull()?.takeIf { it != 0 }
    }

    fun scheme(seed: Int, dark: Boolean, colourless: Boolean = false): ColorScheme {
        val s = if (colourless) SchemeNeutral(Hct.fromInt(seed), dark, 0.0) else SchemeTonalSpot(Hct.fromInt(seed), dark, 0.0)
        val c = MaterialDynamicColors()
        fun DynamicScheme.of(color: com.materialkolor.dynamiccolor.DynamicColor) = Color(color.getArgb(this))
        return ColorScheme(
            primary = s.of(c.primary),
            onPrimary = s.of(c.onPrimary),
            primaryContainer = s.of(c.primaryContainer),
            onPrimaryContainer = s.of(c.onPrimaryContainer),
            inversePrimary = s.of(c.inversePrimary),
            secondary = s.of(c.secondary),
            onSecondary = s.of(c.onSecondary),
            secondaryContainer = s.of(c.secondaryContainer),
            onSecondaryContainer = s.of(c.onSecondaryContainer),
            tertiary = s.of(c.tertiary),
            onTertiary = s.of(c.onTertiary),
            tertiaryContainer = s.of(c.tertiaryContainer),
            onTertiaryContainer = s.of(c.onTertiaryContainer),
            background = s.of(c.background),
            onBackground = s.of(c.onBackground),
            surface = s.of(c.surface),
            onSurface = s.of(c.onSurface),
            surfaceVariant = s.of(c.surfaceVariant),
            onSurfaceVariant = s.of(c.onSurfaceVariant),
            surfaceTint = s.of(c.surfaceTint),
            inverseSurface = s.of(c.inverseSurface),
            inverseOnSurface = s.of(c.inverseOnSurface),
            error = s.of(c.error),
            onError = s.of(c.onError),
            errorContainer = s.of(c.errorContainer),
            onErrorContainer = s.of(c.onErrorContainer),
            outline = s.of(c.outline),
            outlineVariant = s.of(c.outlineVariant),
            scrim = s.of(c.scrim),
            surfaceBright = s.of(c.surfaceBright),
            surfaceContainer = s.of(c.surfaceContainer),
            surfaceContainerHigh = s.of(c.surfaceContainerHigh),
            surfaceContainerHighest = s.of(c.surfaceContainerHighest),
            surfaceContainerLow = s.of(c.surfaceContainerLow),
            surfaceContainerLowest = s.of(c.surfaceContainerLowest),
            surfaceDim = s.of(c.surfaceDim),
            primaryFixed = s.of(c.primaryFixed),
            primaryFixedDim = s.of(c.primaryFixedDim),
            onPrimaryFixed = s.of(c.onPrimaryFixed),
            onPrimaryFixedVariant = s.of(c.onPrimaryFixedVariant),
            secondaryFixed = s.of(c.secondaryFixed),
            secondaryFixedDim = s.of(c.secondaryFixedDim),
            onSecondaryFixed = s.of(c.onSecondaryFixed),
            onSecondaryFixedVariant = s.of(c.onSecondaryFixedVariant),
            tertiaryFixed = s.of(c.tertiaryFixed),
            tertiaryFixedDim = s.of(c.tertiaryFixedDim),
            onTertiaryFixed = s.of(c.onTertiaryFixed),
            onTertiaryFixedVariant = s.of(c.onTertiaryFixedVariant),
        )
    }
}

/** Seed colour of an image URL; null while loading or when the image has none. */
@Composable
fun rememberArtworkSeed(url: String?): Int? {
    val context = LocalPlatformContext.current
    val seed by produceState<Int?>(null, url) {
        value = url?.let { attempt { ArtworkColors.seed(context, it) }.getOrNull() }
    }
    return seed
}

/**
 * Re-themes [content] from an artwork seed colour, animating between schemes.
 * With no seed it keeps the surrounding (wallpaper) theme.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArtworkTheme(seed: Int?, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    val black = LocalPureBlack.current
    val target = remember(seed, dark, black, base) {
        seed?.let { ArtworkColors.scheme(it, dark).let { s -> if (black) s.pureBlack() else s } }
            // Next to the side bar, a page of another black would stand out.
            ?.let { if (isPhone) it else it.copy(background = base.background, surface = base.surface) } ?: base
    }
    SchemeTheme(target, content)
}

/** Only the colours of the app are others in [content]. They fade into it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SchemeTheme(scheme: ColorScheme, content: @Composable () -> Unit) {
    val shown = animateScheme(scheme)
    MaterialExpressiveTheme(shown, MotionScheme.expressive(), MaterialTheme.shapes, MaterialTheme.typography) { CompositionLocalProvider(LocalContentColor provides shown.onSurface, content = content) }
}

/**
 * Eases to a new scheme in a few steps. Every step redraws everything that uses the theme, so doing it
 * for each frame (over 80 times on a 120 Hz screen) cost far more than the eye could see.
 */
@Composable
internal fun animateScheme(target: ColorScheme): ColorScheme {
    var shown by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        val from = shown
        if (from === target) return@LaunchedEffect
        for (step in 1 until SCHEME_STEPS) {
            shown = mix(from, target, step / SCHEME_STEPS.toFloat())
            delay(SCHEME_MS / SCHEME_STEPS)
        }
        shown = target
    }
    return shown
}

private const val SCHEME_MS = 640L
private const val SCHEME_STEPS = 8

internal fun mix(from: ColorScheme, to: ColorScheme, p: Float) = to.copy(
    primary = lerp(from.primary, to.primary, p),
    onPrimary = lerp(from.onPrimary, to.onPrimary, p),
    primaryContainer = lerp(from.primaryContainer, to.primaryContainer, p),
    onPrimaryContainer = lerp(from.onPrimaryContainer, to.onPrimaryContainer, p),
    secondary = lerp(from.secondary, to.secondary, p),
    onSecondary = lerp(from.onSecondary, to.onSecondary, p),
    secondaryContainer = lerp(from.secondaryContainer, to.secondaryContainer, p),
    onSecondaryContainer = lerp(from.onSecondaryContainer, to.onSecondaryContainer, p),
    tertiary = lerp(from.tertiary, to.tertiary, p),
    tertiaryContainer = lerp(from.tertiaryContainer, to.tertiaryContainer, p),
    onTertiaryContainer = lerp(from.onTertiaryContainer, to.onTertiaryContainer, p),
    background = lerp(from.background, to.background, p),
    onBackground = lerp(from.onBackground, to.onBackground, p),
    surface = lerp(from.surface, to.surface, p),
    onSurface = lerp(from.onSurface, to.onSurface, p),
    surfaceVariant = lerp(from.surfaceVariant, to.surfaceVariant, p),
    onSurfaceVariant = lerp(from.onSurfaceVariant, to.onSurfaceVariant, p),
    outline = lerp(from.outline, to.outline, p),
    outlineVariant = lerp(from.outlineVariant, to.outlineVariant, p),
    surfaceContainerLowest = lerp(from.surfaceContainerLowest, to.surfaceContainerLowest, p),
    surfaceContainerLow = lerp(from.surfaceContainerLow, to.surfaceContainerLow, p),
    surfaceContainer = lerp(from.surfaceContainer, to.surfaceContainer, p),
    surfaceContainerHigh = lerp(from.surfaceContainerHigh, to.surfaceContainerHigh, p),
    surfaceContainerHighest = lerp(from.surfaceContainerHighest, to.surfaceContainerHighest, p),
)
