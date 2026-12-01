package app.lernet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import app.lernet.ui.controls.LightGuide

@Composable
fun LerNetTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightGuide.scheme,
        typography = LerNetTypography,
        shapes = LerNetShapes,
        content = content,
    )
}
