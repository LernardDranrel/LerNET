package app.lernet.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.rememberDialogDecision

private fun RouteCommit.dialogLayout(requestClose: () -> Unit) = DialogLayout(
    modifier = Modifier.onPreviewKeyEvent { event ->
        when {
            pending -> true
            event.type != KeyEventType.KeyDown -> false
            event.key == Key.Escape -> {
                requestClose()
                true
            }
            event.key == Key.Enter && event.isCtrlPressed && canSave -> {
                onSave()
                true
            }
            else -> false
        }
    }
)

@Composable
internal fun RouteEditorModal(
    title: String,
    onDismiss: () -> Unit,
    commit: RouteCommit,
    showCancel: Boolean = true,
    content: @Composable () -> Unit,
) {
    var leave by rememberSaveable { mutableStateOf(false) }
    fun requestClose() {
        if (commit.pending) return
        if (commit.modified) leave = true else onDismiss()
    }
    with(commit) {
        InstrumentDialog(
            onDismissRequest = ::requestClose,
            layout = commit.dialogLayout(::requestClose),
            title = { Text(title) },
            text = {
                ScrollableForm(pending, content)
            },
            dismissButton = if (showCancel) {
                (
                    {
                        InstrumentAuxKey(::requestClose, Modifier.testTag("route-modal-cancel"), enabled = !pending) {
                            Text("Отмена · Esc")
                        }
                    }
                    )
            } else {
                null
            },
            confirmButton = {
                InstrumentCommand(
                    onSave, Modifier.testTag("route-modal-save"),
                    enabled = canSave &&
                        !pending
                ) { Text(if (pending) "Сохраняем…" else "$saveText · Ctrl+Enter") }
            },
        )
    }
    if (leave) {
        DiscardRouteChanges(
            "Закрыть без сохранения?",
            "Изменения в этом окне будут потеряны. Вы можете остаться и закончить редактирование.",
            stay = { leave = false }, discard = {
                leave = false
                onDismiss()
            }
        )
    }
}

@Composable
private fun ScrollableForm(pending: Boolean, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(end = 14.dp).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { content() }
        if (pending) {
            Box(
                Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            )
        }
        Box(Modifier.matchParentSize()) {
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
internal fun DiscardRouteChanges(
    title: String,
    description: String,
    stay: () -> Unit,
    discard: () -> Unit,
) {
    val decision = rememberDialogDecision(title to description)
    val cancel = decision.once(stay)
    key(decision) {
        InstrumentDialog(cancel, title = { Text(title) }, scroll = rememberScrollState(), text = {
            Text(description)
        }, confirmButton = {
            InstrumentAuxKey(decision.once(discard), Modifier.testTag("route-modal-discard")) {
                Text("Не сохранять", color = LightGuide.problem)
            }
        }, dismissButton = {
            InstrumentAuxKey(cancel, Modifier.testTag("route-modal-stay")) { Text("Остаться") }
        })
    }
}
