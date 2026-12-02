package app.lernet.ui.controls

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/** Finishes and signal colours shared by the Windows and Android instrument panels. */
object LightGuide {
    val background = Color(0xFF11171C)
    val surface = Color(0xFF1B2228)
    val panel = Color(0xFF242C32)
    val elevated = Color(0xFF303C42)
    val outline = Color(0xFF586970)
    val outlineMuted = Color(0xFF3D484E)
    val ink = Color(0xFFF2F2EB)
    val muted = Color(0xFFBBC5C6)
    val accent = Color(0xFFA9D8D0)
    val selection = Color(0xFF2C4144)
    val onSelection = Color(0xFFEBF6F1)
    val success = Color(0xFF91E1BB)
    val warning = Color(0xFFF2C584)
    val hold = Color(0xFFF0A93B)
    val problem = Color(0xFFFFABA6)
    val errorContainer = Color(0xFF392B2C)
    val onErrorContainer = Color(0xFFFFDAD6)
    val well = Color(0xFF10181B)
    val rim = Color(0xFF465158)
    val bevel = Color(0xFF647477)
    val metal = Color(0xFFAFB9B0)
    val paper = Color(0xFFE5DDC3)
    val paperShade = Color(0xFFCFC5A6)
    val paperInk = Color(0xFF283330)
    val glass = Color(0xFF142722)
    val phosphor = Color(0xFFB2E5C4)

    val scheme = darkColorScheme(
        primary = accent,
        onPrimary = background,
        primaryContainer = selection,
        onPrimaryContainer = onSelection,
        inversePrimary = Color(0xFF34655E),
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
