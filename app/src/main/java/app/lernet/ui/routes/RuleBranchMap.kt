package app.lernet.ui.routes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PcbPartControls
import app.lernet.ui.icons.LerNetSymbols

@Composable
internal fun BranchSelection(
    frame: SelectionFrame,
    part: SelectedBranch,
    actions: SelectionActions,
    menus: SelectionMenus,
    menuItems: @Composable (close: () -> Unit) -> Unit,
) {
    var reading by rememberSaveable(part.title, part.condition, part.directory) { mutableStateOf(false) }
    val close = { menus.setMenuOpen(false) }
    val editLabel = stringResource(if (part.condition == null) R.string.branch_map_edit_default else R.string.branch_map_edit)
    if (menus.positioning && frame.placement.isNotEmpty()) {
        PcbPlacementKeys(frame.placement, close = { menus.setPositioning(false) })
        return
    }
    if (reading) FullCondition(part) { reading = false }
    PcbPartControls(
        frame.bounds, frame.viewport, if (actions.onAdd == null) 2 else 3, menus.menuOpen,
        Modifier.testTag("branch-map-selection"), frame.nearby
    ) {
        InstrumentIconKey(actions.onEdit, Modifier.size(42.dp).testTag("branch-map-edit")) {
            Icon(LerNetSymbols.edit(), contentDescription = editLabel)
        }
        if (actions.onAdd != null) {
            InstrumentIconKey(actions.onAdd, Modifier.size(42.dp).testTag("branch-map-add")) {
                KeyIcon(KeyGlyph.Add, description = stringResource(R.string.route_add_child))
            }
        }
        Box {
            InstrumentIconKey({ menus.setMenuOpen(true) }, Modifier.size(42.dp).testTag("branch-map-actions")) {
                KeyIcon(KeyGlyph.MoreHorizontal, description = stringResource(R.string.expert_node_options))
            }
            InstrumentMenu(menus.menuOpen, onDismissRequest = close) {
                if (actions.onOpenBranch != null) {
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.branch_map_open)) }, {
                            close()
                            actions.onOpenBranch()
                        },
                        Modifier.testTag("branch-map-branch"),
                    )
                }
                if (part.condition != null) {
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.branch_read_condition)) }, {
                            close()
                            reading = true
                        },
                        Modifier.testTag("branch-full-condition"),
                    )
                }
                if (frame.placement.isNotEmpty()) {
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.pcb_position)) }, {
                            close()
                            menus.setPositioning(true)
                        },
                        Modifier.testTag("pcb-position-open"),
                    )
                }
                menuItems(close)
            }
        }
    }
}

@Composable
internal fun PcbPlacementKeys(actions: Map<PcbDirection, () -> Unit>, close: () -> Unit) {
    val shape = InstrumentShapes.small
    Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier.background(LightGuide.well, shape).border(1.dp, LightGuide.rim, shape).padding(3.dp)
                .testTag("pcb-position-keys"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            PcbDirection.entries.forEach { direction ->
                val action = actions[direction]
                InstrumentIconKey({ action?.invoke() }, Modifier.size(44.dp), enabled = action != null) {
                    Icon(LerNetSymbols.arrowBack(), stringResource(direction.label), Modifier.size(19.dp).rotate(direction.rotation))
                }
            }
            InstrumentIconKey(close, Modifier.size(44.dp)) {
                Icon(LerNetSymbols.close(), stringResource(R.string.pcb_position_close), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun FullCondition(part: SelectedBranch, close: () -> Unit) {
    if (part.directory != null) {
        part.directory.ReadDialog(part.title) { close() }
    } else if (part.condition != null) {
        InstrumentDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.branch_read_condition)) },
            scroll = rememberScrollState(), text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(part.title, style = MaterialTheme.typography.titleMedium)
                    Text(part.condition, Modifier.testTag("branch-full-condition-text"))
                }
            },
            confirmButton = { InstrumentAuxKey(close) { Text(stringResource(R.string.expert_close)) } },
        )
    }
}
