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
    /** The complete Material 3 scheme, or null for the app's own glass and custom themes. */
    val material3: ColorScheme?,
    val dark: Boolean,
)

/** Builds every Material 3 role (primary/secondary/tertiary, surfaces, containers, outlines, error and their on-colors)
 *  from one seed colour, using the selected Material 3 scheme family (tonal spot by default). */
@SuppressLint("RestrictedApi")
fun material3ColorScheme(seedArgb: Int, dark: Boolean, style: String = "Tonal Spot", backgroundOverride: Int? = null): ColorScheme {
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
    val background = role(roles.background())
    val onBackground = role(roles.onBackground())
    val surface = role(roles.surface())
    val onSurface = role(roles.onSurface())
    val surfaceVariant = role(roles.surfaceVariant())
    val onSurfaceVariant = role(roles.onSurfaceVariant())
    val inverseSurface = role(roles.inverseSurface())
    val inverseOnSurface = role(roles.inverseOnSurface())
    val error = role(roles.error())
    val onError = role(roles.onError())
    val errorContainer = role(roles.errorContainer())
    val onErrorContainer = role(roles.onErrorContainer())
    val outline = role(roles.outline())
    val outlineVariant = role(roles.outlineVariant())
    val scrim = role(roles.scrim())
    var surfaceBright = role(roles.surfaceBright())
    var surfaceContainer = role(roles.surfaceContainer())
    var surfaceContainerHigh = role(roles.surfaceContainerHigh())
    var surfaceContainerHighest = role(roles.surfaceContainerHighest())
    var surfaceContainerLow = role(roles.surfaceContainerLow())
    var surfaceContainerLowest = role(roles.surfaceContainerLowest())
    var surfaceDim = role(roles.surfaceDim())
    val surfaceTint = role(roles.surfaceTint())

    // A custom background recolours the whole surface family while keeping the generated roles (and their
    // contrast) readable: the container layers step up or down from it the way Material's tonal surfaces do.
    if (backgroundOverride != null) {
        val custom = Color(backgroundOverride)
        val toward = if (dark) Color.White else Color.Black
        fun step(alpha: Float) = lerpColor(custom, toward, alpha)
        surfaceBright = step(0.06f)
        surfaceDim = custom
        surfaceContainerLowest = custom
        surfaceContainerLow = step(0.03f)
        surfaceContainer = step(0.05f)
        surfaceContainerHigh = step(0.08f)
        surfaceContainerHighest = step(0.11f)
        return buildScheme(
            dark, primary, onPrimary, primaryContainer, onPrimaryContainer, inversePrimary, secondary, onSecondary,
            secondaryContainer, onSecondaryContainer, tertiary, onTertiary, tertiaryContainer, onTertiaryContainer,
            background = custom, onBackground = onSurface, surface = custom, onSurface = onSurface,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant, surfaceTint = surfaceTint,
            inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, error = error, onError = onError,
            errorContainer = errorContainer, onErrorContainer = onErrorContainer, outline = outline,
            outlineVariant = outlineVariant, scrim = scrim, surfaceBright = surfaceBright,
            surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest, surfaceContainerLow = surfaceContainerLow,
            surfaceContainerLowest = surfaceContainerLowest, surfaceDim = surfaceDim,
        )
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

fun material3IsDark(config: ThemeConfig, systemDark: Boolean): Boolean = when (config.material3Mode) {
    "Light" -> false
    "Dark" -> true
    else -> systemDark
}

/** Resolves the saved config into what is drawn now. Material 3 turns its seed into the full role scheme and maps
 *  the app's palette onto those roles; every other theme is its own fixed palette. */
fun resolveTheme(config: ThemeConfig, systemDark: Boolean): ResolvedTheme {
    if (!config.material3) return ResolvedTheme(config, null, systemDark)
    val dark = material3IsDark(config, systemDark)
    val scheme = material3ColorScheme(
        config.material3Seed.toInt(), dark, config.material3Style,
        if (!config.material3AutoBackground && config.material3Background != 0L) config.material3Background.toInt() else null,
    )
    val mapped = config.copy(
        accent = argbOf(scheme.primary),
        background = argbOf(scheme.surface),
        card = argbOf(scheme.surfaceContainerHigh),
        themedCards = true,
        cardOpacity = 1f,
        cardBlur = false,
        gradientBackground = false,
        liquidGlass = false,
        motionBlur = false,
        customTextColor = false,
        customHeadingColor = true,
        headingColor = argbOf(scheme.onSurface),
    )
    return ResolvedTheme(mapped, scheme, dark)
}
