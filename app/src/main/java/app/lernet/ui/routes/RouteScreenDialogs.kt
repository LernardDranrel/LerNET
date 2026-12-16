package app.lernet.ui.routes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.components.InstrumentSheet
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteOwnerPicker
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.SchemeTarget
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton

/** Pending callbacks from another destination must be ignored, even when it has the same display name. */
@Composable
internal fun RouteEditorSession.rememberBackRequest(): () -> Unit {
    val target = overlays.leaveTo
    val destination = target?.let { id -> directory.primary.firstOrNull { it.id == id } }
    val prompt = remember(overlays.confirmLeave, state, target, destination) { Any() }
    val latestPrompt by rememberUpdatedState(prompt)
    val request: (String?) -> Unit = { id ->
        if (prompt === latestPrompt) requestLeave(id)
    }
    BackHandler(enabled = state.saving || needsSave) { request(null) }
    if (overlays.picker) {
        RouteOwnerPicker(directory, state.ownerId, select = { id ->
            overlays.picker = false
            request(id)
        }, close = { overlays.picker = false })
    }
    if (overlays.confirmLeave) {
        val canLeave = !state.saving && state.question == null && (target == null || destination != null)
        val stay = { if (prompt === latestPrompt) overlays.confirmLeave = false }
        fun accept(): Boolean {
            if (prompt !== latestPrompt || !overlays.confirmLeave || !canLeave || target != overlays.leaveTo) return false
            overlays.confirmLeave = false
            return true
        }
        LeaveDialog(target, destination, canLeave, stay, ::accept)
    }
    return { request(null) }
}

@Composable
private fun RouteEditorSession.LeaveDialog(
    target: String?,
    destination: RouteOwnerChoice?,
    canLeave: Boolean,
    stay: () -> Unit,
    accept: () -> Boolean,
) {
    InstrumentDialog(
        onDismissRequest = stay,
        title = { Text(stringResource(R.string.routes_unsaved_title)) },
        scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    when {
                        destination != null -> stringResource(R.string.routes_target, directory.name(destination))
                        target != null -> stringResource(R.string.routes_target_missing)
                        else -> stringResource(R.string.routes_unsaved_body)
                    }
                )
                if (canLeave) {
                    InstrumentAuxKey({
                        if (accept()) leave(target)
                    }, Modifier.fillMaxWidth().heightIn(min = 42.dp).testTag("routes_discard")) {
                        Text(
                            stringResource(if (target != null) R.string.routes_discard_open else R.string.routes_leave),
                            color = LightGuide.problem
                        )
                    }
                }
            }
        },
        confirmButton = {
            InstrumentCommand(
                { if (accept()) save(target) },
                Modifier.testTag("routes_save_and_leave"), enabled = canLeave
            ) {
                Text(stringResource(if (target != null) R.string.routes_save_open else R.string.save))
            }
        },
        dismissButton = {
            InstrumentKey(stay, Modifier.testTag("routes_stay")) { Text(stringResource(R.string.stay)) }
        },
    )
}

@Composable
internal fun RouteEditorSession.Dialogs() {
    val readScheme = sources.readScheme
    val importScheme = sources.importScheme
    if (overlays.transferOpen && readScheme != null && importScheme != null) {
        RouteSchemeDialog(
            SchemeTarget(state.ownerId, title = heading, sources = directory.sources(), expert = false),
            readScheme,
            { importScheme(state.ownerId, it) },
            { overlays.transferOpen = false },
        ) { rememberSchemeFiles(it) }
    }
    RouteDialogs(state, onIntent)
    if (overlays.helpOpen) {
        if (navigation.view == BranchView.MAP || state.routesLocked || state.loading) {
            SchemaHelpSheet { overlays.helpOpen = false }
        } else {
            RuleBranchHelp(navigation.view) { overlays.helpOpen = false }
        }
    }
    overlays.openChannel?.let { name ->
        ChannelDetailsDialog(name, state.nodes, { onIntent(RouteEditorIntent.Edit(it)) }) { overlays.openChannel = null }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchemaHelpSheet(onDismiss: () -> Unit) {
    InstrumentSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .padding(horizontal = LerNetDimens.contentPadding)
                .padding(bottom = LerNetDimens.sectionGap * 2)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
        ) {
            Text(stringResource(R.string.canvas_help), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.canvas_help_root))
            Text(stringResource(R.string.canvas_help_rule))
            Text(stringResource(R.string.wire_help))
            Text(stringResource(R.string.canvas_help_priority))
            Text(stringResource(R.string.canvas_help_pipe))
            Text(stringResource(R.string.canvas_help_edge))
            Text(stringResource(R.string.canvas_help_read))
            Text(stringResource(R.string.canvas_help_else))
            InstrumentAuxKey(onClick = onDismiss, modifier = Modifier.align(Alignment.End).lernetButton()) {
                Text(stringResource(R.string.done))
            }
        }
    }
}
