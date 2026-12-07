package app.lernet.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbPartControls
import app.lernet.ui.icons.LerNetSymbols

@Composable
internal fun BranchSelection(
    bounds: Rect,
    viewport: IntSize,
    title: String,
    condition: String?,
    onOpenBranch: (() -> Unit)?,
    onAdd: (() -> Unit)?,
    onEdit: () -> Unit,
    menuOpen: Boolean,
    setMenuOpen: (Boolean) -> Unit,
    nearby: Collection<Rect> = emptyList(),
    menuItems: @Composable (close: () -> Unit) -> Unit,
) {
    var reading by rememberSaveable(title, condition) { mutableStateOf(false) }
    val close = { setMenuOpen(false) }
    val editLabel = stringResource(if (condition == null) R.string.branch_map_edit_default else R.string.branch_map_edit)
    if (reading && condition != null) {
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
    PcbPartControls(bounds, viewport, if (onAdd == null) 2 else 3, menuOpen,
        Modifier.testTag("branch-map-selection"), nearby) {
        InstrumentIconKey(onEdit, Modifier.size(42.dp).testTag("branch-map-edit")) {
            Icon(LerNetSymbols.edit(), contentDescription = editLabel)
        }
        if (onAdd != null) InstrumentIconKey(onAdd, Modifier.size(42.dp).testTag("branch-map-add")) {
            KeyIcon(KeyGlyph.Add, description = stringResource(R.string.route_add_child))
        }
        Box {
            InstrumentIconKey({ setMenuOpen(true) }, Modifier.size(42.dp).testTag("branch-map-actions")) {
                KeyIcon(KeyGlyph.MoreHorizontal, description = stringResource(R.string.expert_node_options))
            }
            InstrumentMenu(menuOpen, onDismissRequest = close) {
                if (onOpenBranch != null) InstrumentMenuItem(
                    { Text(stringResource(R.string.branch_map_open)) }, { close(); onOpenBranch() },
                    Modifier.testTag("branch-map-branch"),
                )
                if (condition != null) InstrumentMenuItem(
                    { Text(stringResource(R.string.branch_read_condition)) }, { close(); reading = true },
                    Modifier.testTag("branch-full-condition"),
                )
                menuItems(close)
            }
        }
    }
}
