package app.lernet.ui.controls

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/** Finishes and signal colours shared by the Windows and Android instrument panels. */
object LightGuide {
    val background = Color(0xFF131F20)
    val surface = Color(0xFF1D2B2C)
    val panel = Color(0xFF283634)
    val elevated = Color(0xFF3B4B47)
    val outline = Color(0xFF60716C)
    val outlineMuted = Color(0xFF394B47)
    val ink = Color(0xFFF4F1E8)
    val muted = Color(0xFFB6C7C7)
    val accent = Color(0xFF87DACE)
    val selection = Color(0xFF2B4841)
    val onSelection = Color(0xFFF3FCF1)
    val success = Color(0xFF8DE5B5)
    val warning = Color(0xFFF2C084)
    val hold = Color(0xFFFFC16F)
    val problem = Color(0xFFFFA397)
    val errorContainer = Color(0xFF402C2E)
    val onErrorContainer = Color(0xFFFFE3D8)
    val well = Color(0xFF111C1D)
    val rim = Color(0xFF455650)
    val bevel = Color(0xFF748782)
    val metal = Color(0xFFADBCAD)
    val paper = Color(0xFFEBDFC0)
    val paperShade = Color(0xFFD3C29C)
    val paperInk = Color(0xFF283631)
    val glass = Color(0xFF0D2928)
    val phosphor = Color(0xFFBFEACA)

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
