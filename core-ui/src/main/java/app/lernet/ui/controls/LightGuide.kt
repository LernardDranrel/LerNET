package app.lernet.ui.controls

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/** Finishes and signal colours shared by the Windows and Android instrument panels. */
object LightGuide {
    val background = Color(0xFF191E22)
    val surface = Color(0xFF222A2D)
    val panel = Color(0xFF2C3437)
    val elevated = Color(0xFF3E494A)
    val outline = Color(0xFF647474)
    val outlineMuted = Color(0xFF3B494A)
    val ink = Color(0xFFECECE2)
    val muted = Color(0xFFAFBBBB)
    val accent = Color(0xFF96DFC8)
    val selection = Color(0xFF2C423D)
    val onSelection = Color(0xFFF3FCF1)
    val success = Color(0xFF93E9C0)
    val warning = Color(0xFFF2C084)
    val hold = Color(0xFFFFC16F)
    val problem = Color(0xFFFFA397)
    val errorContainer = Color(0xFF402C2E)
    val onErrorContainer = Color(0xFFFFE3D8)
    val well = Color(0xFF111B1D)
    val rim = Color(0xFF526463)
    val bevel = Color(0xFF748782)
    val metal = Color(0xFFADBCAD)
    val paper = Color(0xFFF0D7AF)
    val paperShade = Color(0xFFBA9768)
    val paperInk = Color(0xFF283631)
    val glass = Color(0xFF182A27)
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
