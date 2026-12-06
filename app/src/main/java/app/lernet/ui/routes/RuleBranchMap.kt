package app.lernet.ui.routes

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R

@Composable
internal fun BranchSelection(title: String, condition: String, onOpen: (() -> Unit)?, isRule: Boolean, actions: @Composable () -> Unit, onEdit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var titleOverflows by remember(title) { mutableStateOf(false) }
    var conditionOverflows by remember(condition) { mutableStateOf(false) }
    var reading by rememberSaveable(title, condition) { mutableStateOf(false) }
    if (reading) {
        InstrumentDialog(
            onDismissRequest = { reading = false },
            title = { Text(stringResource(R.string.branch_read_condition)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(condition, Modifier.testTag("branch-full-condition-text"))
                }
            },
            confirmButton = { InstrumentAuxKey({ reading = false }) { Text(stringResource(R.string.expert_close)) } },
        )
    }
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outline)
    ) {
        BoxWithConstraints(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            val stack = maxWidth < 250.dp || LocalDensity.current.fontScale > 1.45f || onOpen != null
            val details: @Composable (Modifier) -> Unit = { contentModifier ->
                val readLabel = stringResource(R.string.branch_read_condition)
                val read = if (titleOverflows || conditionOverflows) {
                    Modifier.testTag("branch-full-condition").clickable(role = Role.Button, onClickLabel = readLabel) { reading = true }
                } else Modifier
                Column(contentModifier.then(read)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { titleOverflows = it.hasVisualOverflow })
                    Text(
                        condition, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = { conditionOverflows = it.hasVisualOverflow },
                    )
                }
            }
            val edit: @Composable () -> Unit = {
                InstrumentCommand(onEdit, Modifier.testTag("branch-map-edit")) {
                    Text(stringResource(if (isRule) R.string.branch_map_edit else R.string.branch_map_edit_default), maxLines = 1)
                }
            }
            if (stack) {
                Column(Modifier.fillMaxWidth()) {
                    details(Modifier.fillMaxWidth())
                    if (onOpen != null && LocalDensity.current.fontScale > 1.45f) {
                        InstrumentAuxKey(onOpen) { Text(stringResource(R.string.branch_map_open)) }
                        edit()
                        actions()
                    } else {
                        Row(
                            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onOpen != null) InstrumentAuxKey(onOpen) { Text(stringResource(R.string.branch_map_open)) }
                            edit()
                            actions()
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    details(Modifier.weight(1f))
                    edit()
                    actions()
                }
            }
        }
    }
}
