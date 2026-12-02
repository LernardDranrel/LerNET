package app.lernet.ui.controls

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties

@Composable
fun InstrumentCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, colors: CardColors? = null,
    border: BorderStroke? = null, content: @Composable ColumnScope.() -> Unit) {
    val accent = colors?.containerColor
    val plate = if (accent == null || accent in listOf(LightGuide.surface, LightGuide.panel, LightGuide.background,
            LightGuide.elevated, MaterialTheme.colorScheme.surfaceContainerHighest)) Modifier.instrumentPlate()
        else Modifier.background(accent, InstrumentShapes.medium).border(1.dp, LightGuide.rim, InstrumentShapes.medium)
    Column(modifier.clip(InstrumentShapes.medium).then(plate)
        .then(if (border != null) Modifier.border(border, InstrumentShapes.medium) else Modifier)
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)) {
        CompositionLocalProvider(LocalContentColor provides (colors?.contentColor ?: LightGuide.ink)) { content() }
    }
}

@Composable
fun InstrumentMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    properties: PopupProperties = PopupProperties(focusable = true), content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(expanded, onDismissRequest, modifier, properties = properties, shape = InstrumentShapes.small,
        containerColor = LightGuide.panel, tonalElevation = 0.dp, border = BorderStroke(1.dp, LightGuide.bevel), content = content)
}

@Composable
fun InstrumentMenuItem(text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null, enabled: Boolean = true) {
    DropdownMenuItem(text = { ProvideTextStyle(MaterialTheme.typography.bodyMedium, text) }, onClick = onClick,
        modifier = modifier, leadingIcon = leadingIcon, trailingIcon = trailingIcon, enabled = enabled,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 3.dp))
}
