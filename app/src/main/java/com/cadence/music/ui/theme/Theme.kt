@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.cadence.music.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.cadence.music.AppContainer
import com.cadence.music.R
import com.cadence.music.data.db.CustomThemeEntity
import com.cadence.music.data.prefs.Prefs

/**
 * Type personality of a skin. DEFAULT is the platform sans; GEOMETRIC is a
 * full geometric grotesque (Outfit); SERIF_DISPLAY pairs an expressive serif
 * (Fraunces) for display/title text with the platform sans for dense UI.
 */
enum class SkinFont { DEFAULT, GEOMETRIC, SERIF_DISPLAY, SANS, MONO }

/**
 * Corner personality of a skin, delivered through MaterialTheme.shapes so
 * every component and clipped surface picks it up.
 */
enum class SkinCorners { SOFT, PILL, SHARP }

/**
 * Layout skin. STANDARD keeps the single shared composition; TURNTABLE swaps
 * the bottom navigation for a floating pill and renders Now Playing as a
 * spinning record; SPOTIFY adapts the nav, mini player, and now playing sheet;
 * APPLE adapts the floating mini player, ambient blur, and Cupertino controls.
 */
enum class SkinLayout { STANDARD, TURNTABLE, SPOTIFY, APPLE }

/**
 * A theme: accent + background colors for light and dark, plus optional skin
 * personality (type, corners, layout). Custom user themes also specify these.
 */
data class ThemeSpec(
    val id: String,
    val name: String,
    val accentLight: Int,
    val accentDark: Int,
    val bgLight: Int,
    val bgDark: Int,
    val font: SkinFont = SkinFont.DEFAULT,
    val corners: SkinCorners = SkinCorners.SOFT,
    val layout: SkinLayout = SkinLayout.STANDARD,
)

fun customToSpec(e: CustomThemeEntity) = ThemeSpec(
    id = "custom:${e.name}",
    name = e.name,
    accentLight = e.accentLight,
    accentDark = e.accentDark,
    bgLight = e.bgLight,
    bgDark = e.bgDark,
    font = runCatching { SkinFont.valueOf(e.font) }.getOrDefault(SkinFont.DEFAULT),
    corners = runCatching { SkinCorners.valueOf(e.corners) }.getOrDefault(SkinCorners.SOFT),
    layout = runCatching { SkinLayout.valueOf(e.layout) }.getOrDefault(SkinLayout.STANDARD),
)

// 6 curated built-in presets with distinct identities:
// 1. Iris: signature Cadence modern brand violet
// 2. Spotify: streaming dark, geometric type, pill controls, Spotify layout
// 3. Apple Music: Cupertino crisp red, clean sans, soft corners, Apple layout
// 4. Analog: warm sienna/cream, Fraunces serif display, sharp corners, turntable vinyl
// 5. Studio: electric cyan, JetBrains Mono typography, sharp corners, hardware aesthetic
// 6. Nocturne: brass-on-black late-night jazz club, Fraunces serif display, pill controls
val BUILTIN_THEMES = listOf(
    ThemeSpec(
        id = "iris",
        name = "Iris",
        accentLight = 0xFF6B4EE8.toInt(),
        accentDark = 0xFF9D8BFF.toInt(),
        bgLight = 0xFFFAFAFC.toInt(),
        bgDark = 0xFF0E0E13.toInt(),
        font = SkinFont.DEFAULT,
        corners = SkinCorners.SOFT,
        layout = SkinLayout.STANDARD,
    ),
    ThemeSpec(
        id = "spotify",
        name = "Spotify",
        accentLight = 0xFF14823A.toInt(),
        accentDark = 0xFF1ED760.toInt(),
        bgLight = 0xFFFFFFFF.toInt(),
        bgDark = 0xFF121212.toInt(),
        font = SkinFont.GEOMETRIC,
        corners = SkinCorners.PILL,
        layout = SkinLayout.SPOTIFY,
    ),
    ThemeSpec(
        id = "applemusic",
        name = "Apple Music",
        accentLight = 0xFFFA2D48.toInt(),
        accentDark = 0xFFFC5163.toInt(),
        bgLight = 0xFFFFFFFF.toInt(),
        bgDark = 0xFF000000.toInt(),
        font = SkinFont.SANS,
        corners = SkinCorners.SOFT,
        layout = SkinLayout.APPLE,
    ),
    ThemeSpec(
        id = "analog",
        name = "Analog",
        accentLight = 0xFFA8431C.toInt(),
        accentDark = 0xFFE5734A.toInt(),
        bgLight = 0xFFF5EFE5.toInt(),
        bgDark = 0xFF171310.toInt(),
        font = SkinFont.SERIF_DISPLAY,
        corners = SkinCorners.SHARP,
        layout = SkinLayout.TURNTABLE,
    ),
    ThemeSpec(
        id = "studio",
        name = "Studio",
        accentLight = 0xFF007890.toInt(),
        accentDark = 0xFF00E5FF.toInt(),
        bgLight = 0xFFF4F6F8.toInt(),
        bgDark = 0xFF0A0D10.toInt(),
        font = SkinFont.MONO,
        corners = SkinCorners.SHARP,
        layout = SkinLayout.STANDARD,
    ),
    ThemeSpec(
        id = "nocturne",
        name = "Nocturne",
        accentLight = 0xFF7A5E1C.toInt(),
        accentDark = 0xFFDDB558.toInt(),
        bgLight = 0xFFF7F4EC.toInt(),
        bgDark = 0xFF0F0D0A.toInt(),
        font = SkinFont.SERIF_DISPLAY,
        corners = SkinCorners.PILL,
        layout = SkinLayout.STANDARD,
    ),
)

/** The ThemeSpec active in CadenceTheme — lets screens branch on skin layout. */
val LocalSkin = compositionLocalOf {
    ThemeSpec("iris", "Iris", 0xFF6B4EE8.toInt(), 0xFF9D8BFF.toInt(), 0xFFFAFAFC.toInt(), 0xFF0E0E13.toInt())
}

// Outfit — variable weight axis mapped per FontWeight so all text styles get
// real bold/semibold cuts.
private val GeometricFamily = FontFamily(
    Font(R.font.outfit, FontWeight.Normal),
    Font(R.font.outfit, FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.outfit, FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.outfit, FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

private fun frauncesFamily(opsz: Float) = FontFamily(
    Font(R.font.fraunces, FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400), FontVariation.Setting("opsz", opsz))),
    Font(R.font.fraunces, FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500), FontVariation.Setting("opsz", opsz))),
    Font(R.font.fraunces, FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600), FontVariation.Setting("opsz", opsz))),
    Font(R.font.fraunces, FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700), FontVariation.Setting("opsz", opsz))),
)

// Fraunces — scale optical size by role so small titles stay readable
// instead of forcing display hairlines (opsz = 44) down to 16sp.
private val SerifDisplayFamily = frauncesFamily(44f)
private val SerifHeadlineFamily = frauncesFamily(28f)
private val SerifTitleLargeFamily = frauncesFamily(22f)
private val SerifTitleMediumFamily = frauncesFamily(16f)

// Inter — clean, optical grotesque sans for Apple Music and modern UI
private val SansFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.inter, FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.inter, FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

// JetBrains Mono — precision monospace for Studio / synth interfaces
private val MonoFamily = FontFamily(
    Font(R.font.jetbrainsmono, FontWeight.Normal),
    Font(R.font.jetbrainsmono, FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.jetbrainsmono, FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.jetbrainsmono, FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

private fun TextStyle.withFamily(family: FontFamily) = copy(fontFamily = family)

private fun Typography.withAllFamily(family: FontFamily) = Typography(
    displayLarge = displayLarge.withFamily(family),
    displayMedium = displayMedium.withFamily(family),
    displaySmall = displaySmall.withFamily(family),
    headlineLarge = headlineLarge.withFamily(family),
    headlineMedium = headlineMedium.withFamily(family),
    headlineSmall = headlineSmall.withFamily(family),
    titleLarge = titleLarge.withFamily(family),
    titleMedium = titleMedium.withFamily(family),
    titleSmall = titleSmall.withFamily(family),
    bodyLarge = bodyLarge.withFamily(family),
    bodyMedium = bodyMedium.withFamily(family),
    bodySmall = bodySmall.withFamily(family),
    labelLarge = labelLarge.withFamily(family),
    labelMedium = labelMedium.withFamily(family),
    labelSmall = labelSmall.withFamily(family),
)

internal fun typographyFor(font: SkinFont): Typography {
    val base = Typography()
    return when (font) {
        SkinFont.DEFAULT -> base
        SkinFont.GEOMETRIC -> base.withAllFamily(GeometricFamily)
        SkinFont.SERIF_DISPLAY -> Typography(
            displayLarge = base.displayLarge.withFamily(SerifDisplayFamily),
            displayMedium = base.displayMedium.withFamily(SerifDisplayFamily),
            displaySmall = base.displaySmall.withFamily(SerifDisplayFamily),
            headlineLarge = base.headlineLarge.withFamily(SerifHeadlineFamily),
            headlineMedium = base.headlineMedium.withFamily(SerifHeadlineFamily),
            headlineSmall = base.headlineSmall.withFamily(SerifHeadlineFamily),
            titleLarge = base.titleLarge.withFamily(SerifTitleLargeFamily),
            titleMedium = base.titleMedium.withFamily(SerifTitleMediumFamily),
        )
        SkinFont.SANS -> base.withAllFamily(SansFamily)
        SkinFont.MONO -> base.withAllFamily(MonoFamily)
    }
}

/**
 * Corner packs. SOFT closely reproduces the app's original ad-hoc radii
 * (8–24dp; a couple of large surfaces land 2dp off), PILL gives fully
 * rounded buttons and chips via shapes.small, SHARP flattens everything.
 */
internal fun shapesFor(corners: SkinCorners): Shapes = when (corners) {
    SkinCorners.SOFT -> Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(14.dp),
        large = RoundedCornerShape(18.dp),
        extraLarge = RoundedCornerShape(24.dp),
    )
    SkinCorners.PILL -> Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(50),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
    SkinCorners.SHARP -> Shapes(
        extraSmall = RoundedCornerShape(2.dp),
        small = RoundedCornerShape(4.dp),
        medium = RoundedCornerShape(6.dp),
        large = RoundedCornerShape(8.dp),
        extraLarge = RoundedCornerShape(10.dp),
    )
}

private fun lighten(c: Color, f: Float) = lerp(c, Color.White, f)
private fun darken(c: Color, f: Float) = lerp(c, Color.Black, f)

internal fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

internal fun bestOnColor(background: Color): Color =
    if (contrastRatio(Color.Black, background) > contrastRatio(Color.White, background)) {
        Color.Black
    } else {
        Color.White
    }

internal fun clampMaxLuminance(
    color: Color,
    maxLuminance: Float,
    base: Color = Color(0xFF121216),
): Color {
    val anchor = if (base.luminance() <= maxLuminance) base else Color.Black
    if (color.luminance() <= maxLuminance) return color
    var lo = 0f
    var hi = 1f
    repeat(14) {
        val mid = (lo + hi) / 2f
        if (lerp(anchor, color, mid).luminance() <= maxLuminance) lo = mid else hi = mid
    }
    return lerp(anchor, color, lo)
}

internal fun ensureMinContrastOnDark(
    foreground: Color,
    background: Color,
    minRatio: Float = 4.5f,
): Color {
    if (contrastRatio(foreground, background) >= minRatio) return foreground
    var lo = 0f
    var hi = 1f
    repeat(14) {
        val mid = (lo + hi) / 2f
        if (contrastRatio(lerp(foreground, Color.White, mid), background) >= minRatio) hi = mid else lo = mid
    }
    return lerp(foreground, Color.White, hi)
}

internal data class NowPlayingPalette(
    val gradientColors: List<Color>,
    val colorScheme: ColorScheme,
)

/**
 * Builds the scrimmed artwork-tinted backdrop and high-contrast light control
 * scheme for NowPlayingScreen so white/bright covers stay WCAG-readable in
 * both Light and Dark themes.
 */
internal fun nowPlayingBackdrop(
    spec: ThemeSpec,
    artworkAccent: Color?,
): NowPlayingPalette {
    val darkBase = clampMaxLuminance(Color(spec.bgDark), maxLuminance = 0.02f)
    val rawAccent = artworkAccent ?: Color(spec.accentDark)
    val topStop = clampMaxLuminance(rawAccent, maxLuminance = 0.05f, base = darkBase)
    val midStop = lerp(topStop, darkBase, 0.55f)
    val gradientColors = when (spec.layout) {
        SkinLayout.APPLE -> listOf(topStop, midStop, darkBase, darkBase)
        SkinLayout.SPOTIFY -> listOf(topStop, midStop, darkBase)
        SkinLayout.STANDARD, SkinLayout.TURNTABLE -> listOf(lerp(darkBase, topStop, 0.65f), darkBase, darkBase)
    }
    val fg = Color(0xFFF5F5F7)
    val fgVariant = Color(0xFFD2D2DC)
    val playerPrimary = ensureMinContrastOnDark(Color(spec.accentDark), topStop, minRatio = 4.5f)
    val scheme = darkColorScheme(
        primary = playerPrimary,
        onPrimary = bestOnColor(playerPrimary),
        primaryContainer = darken(playerPrimary, 0.55f),
        onPrimaryContainer = lighten(playerPrimary, 0.8f),
        secondary = lighten(darkBase, 0.7f),
        secondaryContainer = playerPrimary.copy(alpha = 0.20f),
        onSecondaryContainer = lighten(playerPrimary, 0.85f),
        background = darkBase,
        onBackground = fg,
        surface = darkBase,
        onSurface = fg,
        surfaceVariant = Color(0xFF2B2B33),
        onSurfaceVariant = fgVariant,
        surfaceContainer = lighten(darkBase, 0.04f),
        surfaceContainerLow = darkBase,
        surfaceContainerHigh = lighten(darkBase, 0.07f),
        surfaceContainerHighest = lighten(darkBase, 0.10f),
        outline = lighten(darkBase, 0.50f),
        outlineVariant = lighten(darkBase, 0.28f),
    )
    return NowPlayingPalette(gradientColors, scheme)
}

internal fun schemeFor(spec: ThemeSpec, dark: Boolean): ColorScheme {
    val accent = Color(if (dark) spec.accentDark else spec.accentLight)
    val bg = Color(if (dark) spec.bgDark else spec.bgLight)
    val onAccent = bestOnColor(accent)
    val onBg = if (dark) lighten(bg, 0.9f) else darken(bg, 0.9f)
    return if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = darken(accent, 0.55f),
            onPrimaryContainer = lighten(accent, 0.8f),
            secondary = lighten(bg, 0.7f),
            secondaryContainer = accent.copy(alpha = 0.20f),
            onSecondaryContainer = lighten(accent, 0.85f),
            background = bg,
            onBackground = onBg,
            surface = lighten(bg, 0.04f),
            onSurface = onBg,
            surfaceVariant = lighten(bg, 0.07f),
            onSurfaceVariant = lighten(bg, 0.72f),
            surfaceContainer = lighten(bg, 0.04f),
            surfaceContainerLow = bg,
            surfaceContainerHigh = lighten(bg, 0.07f),
            surfaceContainerHighest = lighten(bg, 0.10f),
            outline = lighten(bg, 0.50f),
            outlineVariant = lighten(bg, 0.28f),
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = lighten(accent, 0.82f),
            onPrimaryContainer = darken(accent, 0.65f),
            secondary = darken(bg, 0.55f),
            secondaryContainer = accent.copy(alpha = 0.15f),
            onSecondaryContainer = darken(accent, 0.65f),
            background = bg,
            onBackground = onBg,
            surface = bg,
            onSurface = onBg,
            surfaceVariant = lerp(lighten(bg, 0.04f), accent, 0.06f),
            onSurfaceVariant = darken(bg, 0.62f),
            surfaceContainer = darken(bg, 0.03f),
            surfaceContainerLow = bg,
            surfaceContainerHigh = darken(bg, 0.06f),
            surfaceContainerHighest = darken(bg, 0.10f),
            outline = darken(bg, 0.52f),
            outlineVariant = darken(bg, 0.22f),
        )
    }
}

internal fun isDarkTheme(prefs: Prefs?, systemDark: Boolean): Boolean =
    if (prefs?.themeFollowSystem != false) systemDark else prefs.themeDarkOverride

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Applies the theme selected in Settings. [container] may be null in
 * previews/tests — falls back to the Iris brand theme.
 */
@Composable
fun CadenceTheme(container: AppContainer? = null, content: @Composable () -> Unit) {
    val prefs = container?.prefs
    // themeTick bumps on every selection/custom-theme/dark-override change.
    val tick = container?.themeTick?.intValue ?: 0
    val systemDark = isSystemInDarkTheme()
    val dark = remember(tick, systemDark, prefs) { isDarkTheme(prefs, systemDark) }
    val id = prefs?.themeId ?: "iris"
    val spec = remember(id, tick, container?.customThemes) {
        BUILTIN_THEMES.firstOrNull { it.id == id }
            ?: container?.customThemes
                ?.firstOrNull { it.name == id.removePrefix("custom:") }
                ?.let { customToSpec(it) }
            ?: BUILTIN_THEMES.first()
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    CompositionLocalProvider(LocalSkin provides spec) {
        MaterialTheme(
            colorScheme = schemeFor(spec, dark),
            typography = typographyFor(spec.font),
            shapes = shapesFor(spec.corners),
            content = content,
        )
    }
}
