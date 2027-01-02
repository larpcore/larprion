package com.orion.emu.ui

import android.annotation.SuppressLint
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.google.android.material.color.utilities.DynamicColor
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.SchemeContent
import com.google.android.material.color.utilities.SchemeExpressive
import com.google.android.material.color.utilities.SchemeFidelity
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeNeutral
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.SchemeVibrant

/** The palette styles Material 3's color utilities can build from one seed colour. */
val Material3PaletteStyles = listOf("Tonal Spot", "Vibrant", "Expressive", "Content", "Fidelity", "Neutral", "Monochrome")

/** A theme after Material 3 has turned its seed into a complete set of color roles. */
data class ResolvedTheme(
    val config: ThemeConfig,
    /** The complete Material 3 scheme generated from the seed and any background/card overrides. */
    val material3: ColorScheme,
    val dark: Boolean,
)

/** Builds every Material 3 role (primary/secondary/tertiary, surfaces, containers, outlines, error and their on-colors)
 *  from one seed colour, using the selected Material 3 scheme family (tonal spot by default). */
@SuppressLint("RestrictedApi")
fun material3ColorScheme(
    seedArgb: Int, dark: Boolean, style: String = "Tonal Spot",
    backgroundOverride: Int? = null, cardOverride: Int? = null,
): ColorScheme {
    val hct = Hct.fromInt(seedArgb)
    val source = when (style) {
        "Vibrant" -> SchemeVibrant(hct, dark, 0.0)
        "Expressive" -> SchemeExpressive(hct, dark, 0.0)
        "Content" -> SchemeContent(hct, dark, 0.0)
        "Fidelity" -> SchemeFidelity(hct, dark, 0.0)
        "Neutral" -> SchemeNeutral(hct, dark, 0.0)
        "Monochrome" -> SchemeMonochrome(hct, dark, 0.0)
        else -> SchemeTonalSpot(hct, dark, 0.0)
    }
    val roles = MaterialDynamicColors()
    fun role(color: DynamicColor): Color = Color(color.getArgb(source))

    val primary = role(roles.primary())
    val onPrimary = role(roles.onPrimary())
    val primaryContainer = role(roles.primaryContainer())
    val onPrimaryContainer = role(roles.onPrimaryContainer())
    val inversePrimary = role(roles.inversePrimary())
    val secondary = role(roles.secondary())
    val onSecondary = role(roles.onSecondary())
    val secondaryContainer = role(roles.secondaryContainer())
    val onSecondaryContainer = role(roles.onSecondaryContainer())
    val tertiary = role(roles.tertiary())
    val onTertiary = role(roles.onTertiary())
    val tertiaryContainer = role(roles.tertiaryContainer())
    val onTertiaryContainer = role(roles.onTertiaryContainer())
    val generatedBackground = role(roles.background())
    val generatedOnBackground = role(roles.onBackground())
    val generatedSurface = role(roles.surface())
    val generatedOnSurface = role(roles.onSurface())
    val generatedSurfaceVariant = role(roles.surfaceVariant())
    val generatedOnSurfaceVariant = role(roles.onSurfaceVariant())
    val inverseSurface = role(roles.inverseSurface())
    val inverseOnSurface = role(roles.inverseOnSurface())
    val error = role(roles.error())
    val onError = role(roles.onError())
    val errorContainer = role(roles.errorContainer())
    val onErrorContainer = role(roles.onErrorContainer())
    val outline = role(roles.outline())
    val outlineVariant = role(roles.outlineVariant())
    val scrim = role(roles.scrim())
    val surfaceTint = role(roles.surfaceTint())

    var background = generatedBackground
    var onBackground = generatedOnBackground
    var surface = generatedSurface
    var onSurface = generatedOnSurface
    var surfaceVariant = generatedSurfaceVariant
    var onSurfaceVariant = generatedOnSurfaceVariant
    var surfaceBright = role(roles.surfaceBright())
    var surfaceContainer = role(roles.surfaceContainer())
    var surfaceContainerHigh = role(roles.surfaceContainerHigh())
    var surfaceContainerHighest = role(roles.surfaceContainerHighest())
    var surfaceContainerLow = role(roles.surfaceContainerLow())
    var surfaceContainerLowest = role(roles.surfaceContainerLowest())
    var surfaceDim = role(roles.surfaceDim())

    // A custom background recolours the surface family while keeping the generated accent roles. The
    // container layers step from the chosen colour the way Material's tonal surfaces do, and text ink
    // is picked against the chosen colour so a dark custom background in a light scheme stays readable.
    if (backgroundOverride != null) {
        val custom = Color(backgroundOverride)
        val darkBg = (0.299f * custom.red + 0.587f * custom.green + 0.114f * custom.blue) < 0.5f
        val ink = onColor(custom)
        val toward = if (darkBg) Color.White else Color.Black
        fun step(alpha: Float) = lerpColor(custom, toward, alpha)
        background = custom
        surface = custom
        onBackground = ink
        onSurface = ink
        surfaceVariant = step(0.08f)
        onSurfaceVariant = ink.copy(alpha = 0.72f)
        surfaceBright = step(0.06f)
        surfaceDim = custom
        surfaceContainerLowest = custom
        surfaceContainerLow = step(0.03f)
        surfaceContainer = step(0.05f)
        surfaceContainerHigh = step(0.08f)
        surfaceContainerHighest = step(0.11f)
    }

    if (cardOverride != null) {
        val card = Color(cardOverride)
        val darkCard = (0.299f * card.red + 0.587f * card.green + 0.114f * card.blue) < 0.5f
        val ink = onColor(card)
        val toward = if (darkCard) Color.White else Color.Black
        fun step(alpha: Float) = lerpColor(card, toward, alpha)
        onSurface = ink
        surfaceVariant = step(0.05f)
        onSurfaceVariant = ink.copy(alpha = 0.72f)
        surfaceContainerLowest = step(-0.04f)
        surfaceContainerLow = card
        surfaceContainer = step(0.03f)
        surfaceContainerHigh = card
        surfaceContainerHighest = step(0.06f)
    }

    return buildScheme(
        dark, primary, onPrimary, primaryContainer, onPrimaryContainer, inversePrimary, secondary, onSecondary,
        secondaryContainer, onSecondaryContainer, tertiary, onTertiary, tertiaryContainer, onTertiaryContainer,
        background = background, onBackground = onBackground, surface = surface, onSurface = onSurface,
        surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant, surfaceTint = surfaceTint,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, error = error, onError = onError,
        errorContainer = errorContainer, onErrorContainer = onErrorContainer, outline = outline,
        outlineVariant = outlineVariant, scrim = scrim, surfaceBright = surfaceBright,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest, surfaceDim = surfaceDim,
    )
}

private fun lerpColor(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = 1f,
)

@Suppress("LongParameterList")
private fun buildScheme(
    dark: Boolean,
    primary: Color, onPrimary: Color, primaryContainer: Color, onPrimaryContainer: Color, inversePrimary: Color,
    secondary: Color, onSecondary: Color, secondaryContainer: Color, onSecondaryContainer: Color,
    tertiary: Color, onTertiary: Color, tertiaryContainer: Color, onTertiaryContainer: Color,
    background: Color, onBackground: Color, surface: Color, onSurface: Color,
    surfaceVariant: Color, onSurfaceVariant: Color, surfaceTint: Color,
    inverseSurface: Color, inverseOnSurface: Color, error: Color, onError: Color,
    errorContainer: Color, onErrorContainer: Color, outline: Color, outlineVariant: Color, scrim: Color,
    surfaceBright: Color, surfaceContainer: Color, surfaceContainerHigh: Color, surfaceContainerHighest: Color,
    surfaceContainerLow: Color, surfaceContainerLowest: Color, surfaceDim: Color,
): ColorScheme {
    return if (dark) darkColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer, inversePrimary = inversePrimary,
        secondary = secondary, onSecondary = onSecondary, secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer, tertiary = tertiary, onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
        background = background, onBackground = onBackground, surface = surface, onSurface = onSurface,
        surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant, surfaceTint = surfaceTint,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, error = error, onError = onError,
        errorContainer = errorContainer, onErrorContainer = onErrorContainer, outline = outline,
        outlineVariant = outlineVariant, scrim = scrim, surfaceBright = surfaceBright,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest, surfaceDim = surfaceDim,
    ) else lightColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer, inversePrimary = inversePrimary,
        secondary = secondary, onSecondary = onSecondary, secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer, tertiary = tertiary, onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
        background = background, onBackground = onBackground, surface = surface, onSurface = onSurface,
        surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant, surfaceTint = surfaceTint,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, error = error, onError = onError,
        errorContainer = errorContainer, onErrorContainer = onErrorContainer, outline = outline,
        outlineVariant = outlineVariant, scrim = scrim, surfaceBright = surfaceBright,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest, surfaceDim = surfaceDim,
    )
}

fun isAmoledMode(mode: String): Boolean = mode.equals("AMOLED", ignoreCase = true)

fun material3IsDark(config: ThemeConfig, systemDark: Boolean): Boolean = when {
    config.material3Mode == "Light" -> false
    config.material3Mode == "Dark" || isAmoledMode(config.material3Mode) -> true
    else -> systemDark
}

/** Resolves the saved config into what is drawn now. Material 3 turns the seed into the full role scheme and maps
 *  the app's own palette onto those roles; every customization (background, card, motion, tab bar, wallpaper and
 *  glass effects) stays active on top of it. */
fun resolveTheme(config: ThemeConfig, systemDark: Boolean): ResolvedTheme {
    val dark = material3IsDark(config, systemDark)
    var scheme = material3ColorScheme(
        config.material3Seed.toInt(), dark, config.material3Style,
        if (!config.material3AutoBackground) config.material3Background.toInt() else null,
        if (!config.material3AutoCards) config.material3Card.toInt() else null,
    )
    if (isAmoledMode(config.material3Mode)) {
        // AMOLED keeps Material 3's tonal accents but turns the base canvas and cards true black.
        val black = Color(0xFF000000)
        scheme = scheme.copy(
            background = black,
            surface = black,
            surfaceDim = black,
            surfaceContainerLowest = black,
            surfaceContainerLow = Color(0xFF0A0A0A),
            surfaceContainer = Color(0xFF101010),
            surfaceContainerHigh = Color(0xFF161616),
            surfaceContainerHighest = Color(0xFF1C1C1C),
            surfaceBright = Color(0xFF202020),
        )
    }
    if (config.customTextColor) {
        val ink = Color(config.textColor)
        scheme = scheme.copy(
            onSurface = ink, onBackground = ink,
            onSurfaceVariant = ink.copy(alpha = 0.72f),
        )
    }
    val mapped = config.copy(
        accent = argbOf(scheme.primary),
        // Carry the chosen surface override directly as the app palette's background/card too, so every
        // screen that reads ThemeConfig.backgroundColor (background layer, window, launch/editor screens)
        // follows the same colour as the Material 3 scheme.
        background = if (isAmoledMode(config.material3Mode)) argbOf(Color.Black) else if (!config.material3AutoBackground) config.material3Background else argbOf(scheme.surface),
        card = if (isAmoledMode(config.material3Mode)) argbOf(scheme.surfaceContainerLow) else if (!config.material3AutoCards) config.material3Card else argbOf(scheme.surfaceContainerHigh),
        headingColor = if (config.customHeadingColor) config.headingColor else argbOf(scheme.onSurface),
    )
    return ResolvedTheme(mapped, scheme, dark)
}
