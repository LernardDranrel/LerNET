package app.lernet.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentWindow
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentPlate

@Composable
internal fun RuleEditorDialog(
    title: String,
    onDismiss: () -> Unit,
    errors: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    InstrumentWindow(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        BoxWithConstraints(Modifier.safeDrawingPadding().imePadding().padding(10.dp).widthIn(max = 596.dp)) {
            val compact = maxHeight < 320.dp
            val errorLimit = maxHeight * .25f
            Column(
                Modifier.fillMaxWidth().heightIn(max = maxHeight).instrumentPlate(fasteners = true).padding(if (compact) 6.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)
            ) {
                if (!compact) InstrumentHeading(title)
                CompositionLocalProvider(
                    LocalContentColor provides LightGuide.ink
                ) {
                    Column(
                        Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (compact) InstrumentHeading(title)
                        content()
                    }
                }
                Column(Modifier.fillMaxWidth().heightIn(max = errorLimit).verticalScroll(rememberScrollState())) { errors() }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
            }
        }
    }
}
