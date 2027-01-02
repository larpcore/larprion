package com.orion.emu.ui

import android.annotation.SuppressLint
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.google.android.material.color.utilities.DynamicColor
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.SchemeTonalSpot

/** A theme after Material 3 has turned its seed into a complete set of color roles. */
data class ResolvedTheme(
    val config: ThemeConfig,
    /** The complete Material 3 scheme, or null for the app's own glass and custom themes. */
    val material3: ColorScheme?,
    val dark: Boolean,
)

/** Builds every Material 3 role (primary/secondary/tertiary, surfaces, containers, outlines, error and their on-colors)
 *  from one seed colour, exactly as Material's tonal-spot scheme does. */
@SuppressLint("RestrictedApi")
fun material3ColorScheme(seedArgb: Int, dark: Boolean): ColorScheme {
    val source = SchemeTonalSpot(Hct.fromInt(seedArgb), dark, 0.0)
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
    val surfaceBright = role(roles.surfaceBright())
    val surfaceContainer = role(roles.surfaceContainer())
    val surfaceContainerHigh = role(roles.surfaceContainerHigh())
    val surfaceContainerHighest = role(roles.surfaceContainerHighest())
    val surfaceContainerLow = role(roles.surfaceContainerLow())
    val surfaceContainerLowest = role(roles.surfaceContainerLowest())
    val surfaceDim = role(roles.surfaceDim())
    val surfaceTint = role(roles.surfaceTint())

    val scheme = if (dark) darkColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary, secondary = secondary, onSecondary = onSecondary,
        secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary, onTertiary = onTertiary, tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer, background = background, onBackground = onBackground,
        surface = surface, onSurface = onSurface, surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint, inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface,
        error = error, onError = onError, errorContainer = errorContainer, onErrorContainer = onErrorContainer,
        outline = outline, outlineVariant = outlineVariant, scrim = scrim, surfaceBright = surfaceBright,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest, surfaceDim = surfaceDim,
    ) else lightColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary, secondary = secondary, onSecondary = onSecondary,
        secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary, onTertiary = onTertiary, tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer, background = background, onBackground = onBackground,
        surface = surface, onSurface = onSurface, surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint, inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface,
        error = error, onError = onError, errorContainer = errorContainer, onErrorContainer = onErrorContainer,
        outline = outline, outlineVariant = outlineVariant, scrim = scrim, surfaceBright = surfaceBright,
        surfaceContainer = surfaceContainer, surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest, surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest, surfaceDim = surfaceDim,
    )
    return scheme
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
    val scheme = material3ColorScheme(config.material3Seed.toInt(), dark)
    val mapped = config.copy(
        accent = argbOf(scheme.primary),
        background = argbOf(scheme.surface),
        card = argbOf(scheme.surfaceContainerHigh),
        themedCards = true,
        cardOpacity = 1f,
        customTextColor = false,
        customHeadingColor = true,
        headingColor = argbOf(scheme.onSurface),
    )
    return ResolvedTheme(mapped, scheme, dark)
}
