package app.lernet.ui.controls

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/** «Световод»: cool surfaces, a neutral frame, and separate colours for the state of the connection. */
object LightGuide {
    val background = Color(0xFF111728)
    val surface = Color(0xFF161E31)
    val panel = Color(0xFF1B223A)
    val elevated = Color(0xFF242E49)
    val outline = Color(0xFF435273)
    val outlineMuted = Color(0xFF343E5C)
    val ink = Color(0xFFF3F5FF)
    val muted = Color(0xFFADB9D0)
    val accent = Color(0xFFA9B5FF)
    val selection = Color(0xFF303A65)
    val onSelection = Color(0xFFEDF0FF)
    val success = Color(0xFF87DDBD)
    val warning = Color(0xFFF5C67B)
    val hold = Color(0xFFF0A93B)
    val problem = Color(0xFFFFABA6)
    val errorContainer = Color(0xFF8C1D18)
    val onErrorContainer = Color(0xFFFFDAD6)
    val well = Color(0xFF0D1424)
    val rim = Color(0xFF32405E)
    val bevel = Color(0xFF425272)

    val scheme = darkColorScheme(
        primary = accent,
        onPrimary = background,
        primaryContainer = selection,
        onPrimaryContainer = onSelection,
        inversePrimary = Color(0xFF4B5BAC),
        secondary = success,
        onSecondary = background,
        secondaryContainer = Color(0xFF1D3E3A),
        onSecondaryContainer = Color(0xFFD4F7EB),
        tertiary = warning,
        onTertiary = background,
        tertiaryContainer = Color(0xFF392F22),
        onTertiaryContainer = Color(0xFFF9E0B8),
        background = background,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceVariant = panel,
        onSurfaceVariant = muted,
        surfaceTint = accent,
        outline = outline,
        outlineVariant = outlineMuted,
        error = problem,
        onError = Color(0xFF690005),
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        surfaceBright = elevated,
        surfaceDim = background,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = panel,
        surfaceContainerHigh = elevated,
        surfaceContainerHighest = outlineMuted,
    )
}
