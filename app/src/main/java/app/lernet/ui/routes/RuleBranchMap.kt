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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.ConditionDirectory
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
    bounds: Rect,
    viewport: IntSize,
    title: String,
    condition: String?,
    onOpenBranch: (() -> Unit)?,
    onAdd: (() -> Unit)?,
    onEdit: () -> Unit,
    menuOpen: Boolean,
    setMenuOpen: (Boolean) -> Unit,
    nearby: Collection<Rect>,
    placement: Map<PcbDirection, () -> Unit>,
    positioning: Boolean,
    setPositioning: (Boolean) -> Unit,
    directory: ConditionDirectory? = null,
    menuItems: @Composable (close: () -> Unit) -> Unit,
) {
    var reading by rememberSaveable(title, condition, directory) { mutableStateOf(false) }
    val close = { setMenuOpen(false) }
    val editLabel = stringResource(if (condition == null) R.string.branch_map_edit_default else R.string.branch_map_edit)
    if (positioning && placement.isNotEmpty()) {
        PcbPlacementKeys(placement, close = { setPositioning(false) })
        return
    }
    if (reading && directory != null) {
        directory.ReadDialog(title) { reading = false }
    } else if (reading && condition != null) {
        InstrumentDialog(
            onDismissRequest = { reading = false },
            title = { Text(stringResource(R.string.branch_read_condition)) },
            scroll = rememberScrollState(), text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(condition, Modifier.testTag("branch-full-condition-text"))
                }
            },
            confirmButton = { InstrumentAuxKey({ reading = false }) { Text(stringResource(R.string.expert_close)) } },
        )
    }
    PcbPartControls(
        bounds, viewport, if (onAdd == null) 2 else 3, menuOpen,
        Modifier.testTag("branch-map-selection"), nearby
    ) {
        InstrumentIconKey(onEdit, Modifier.size(42.dp).testTag("branch-map-edit")) {
            Icon(LerNetSymbols.edit(), contentDescription = editLabel)
        }
        if (onAdd != null) {
            InstrumentIconKey(onAdd, Modifier.size(42.dp).testTag("branch-map-add")) {
                KeyIcon(KeyGlyph.Add, description = stringResource(R.string.route_add_child))
            }
        }
        Box {
            InstrumentIconKey({ setMenuOpen(true) }, Modifier.size(42.dp).testTag("branch-map-actions")) {
                KeyIcon(KeyGlyph.MoreHorizontal, description = stringResource(R.string.expert_node_options))
            }
            InstrumentMenu(menuOpen, onDismissRequest = close) {
                if (onOpenBranch != null) {
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.branch_map_open)) }, {
                            close()
                            onOpenBranch()
                        },
                        Modifier.testTag("branch-map-branch"),
                    )
                }
                if (condition != null) {
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.branch_read_condition)) }, {
                            close()
                            reading = true
                        },
                        Modifier.testTag("branch-full-condition"),
                    )
                }
                if (placement.isNotEmpty()) {
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.pcb_position)) }, {
                            close()
                            setPositioning(true)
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
