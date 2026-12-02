package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A bounded instrument window. The header and the command rail stay outside the scrolling editor. */
@Composable
fun InstrumentDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null) {
    Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.padding(12.dp).widthIn(max = 680.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth >= 620.dp
            Column(modifier.widthIn(max = if (wide) 650.dp else 520.dp).fillMaxWidth().heightIn(max = maxHeight)
                .clip(InstrumentShapes.large).instrumentPlate().padding(if (wide) 19.dp else 13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (title != null) {
                    CompositionLocalProvider(LocalContentColor provides LightGuide.ink) {
                        ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                    }
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(LightGuide.outlineMuted))
                }
                if (text != null) Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    CompositionLocalProvider(LocalContentColor provides LightGuide.ink) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (dismissButton != null) Box(Modifier.weight(1f), propagateMinConstraints = true) { dismissButton() }
                    Box(if (dismissButton != null) Modifier.weight(1f) else Modifier.fillMaxWidth(), propagateMinConstraints = true) {
                        confirmButton()
                    }
                }
            }
        }
    }
}
