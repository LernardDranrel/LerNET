package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.HomeWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.LibraryUndoStrip
import app.lernet.ui.controls.LightGuide
import kotlinx.coroutines.delay

/** File and settings commands use the same controller in both modes. Keep VPN status on its own panel. */
@Composable
internal fun ExpertFeedback(controller: DesktopController, shelfHidden: Boolean) {
    val ui by controller.state.collectAsState()
    val pending by controller.library.undoOffer.collectAsState()
    val action = ui.action
    if (action == null && !(shelfHidden && pending != null)) return
    Surface(
        Modifier.padding(8.dp).widthIn(max = 590.dp), color = LightGuide.panel,
        shape = RoundedCornerShape(8.dp), shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (action != null) {
                InfoBar(action.text, null, muted, Modifier.testTag("expert_action_feedback")) {
                    InstrumentAuxKey(
                        { controller.dismissMessage(action.text, action) },
                        Modifier.testTag("expert_action_close"),
                    ) { Text("Закрыть") }
                }
            }
            if (shelfHidden) UndoOnShelf(controller)
        }
    }
}

@Composable
internal fun DesktopPage.DesktopNotices(shelfHidden: Boolean, modifier: Modifier) {
    val message = noticeMessage()
    val pending by controller.library.undoOffer.collectAsState()
    val warning = listOfNotNull(ui.guardProblem, ui.resumeWarning, ui.networkWarning.takeIf(String::isNotBlank))
        .distinct().joinToString("\n")
    var warningClosed by remember(warning) { mutableStateOf(false) }
    val notice = listOfNotNull(warning.takeUnless { warningClosed || it.isBlank() }, message).distinct().joinToString("\n")
    if (notice.isBlank() && !(shelfHidden && pending != null)) return
    Surface(
        modifier.padding(12.dp).widthIn(max = 590.dp), color = LightGuide.panel,
        shape = RoundedCornerShape(8.dp), shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val review = navigation.onReviewExpert.takeIf { !warningClosed && ui.resumeIssue?.expert == true }
            val dismiss: () -> Unit = {
                warningClosed = true
                if (message != null) controller.dismissMessage(message, ui.action)
            }
            if (notice.isNotBlank()) {
                InfoBar(
                    notice, null, noticeColor(warningClosed)
                ) {
                    if (review == null) InstrumentAuxKey(dismiss) { Text("Закрыть") }
                }
            }
            if (review != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InstrumentAuxKey(dismiss, Modifier.weight(1f)) { Text("Закрыть") }
                    InstrumentCommand(review, Modifier.weight(1.4f).testTag("review_expert_sign_in")) {
                        Text("Открыть схему")
                    }
                }
            }
            if (shelfHidden) UndoOnShelf(controller)
        }
    }
}

private fun DesktopPage.noticeMessage(): String? {
    val status = if (holding) {
        HomeWords.HOLDING
    } else {
        (if (tunnel.status == TunnelStatus.RUNNING) ui.healthMessage else tunnel.message).ifBlank { "Готово к подключению" }
    }
    val progress = ui.changingConnection || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING)
    return ui.message.takeIf {
        it.isNotBlank() &&
            it != status &&
            it !in plainStates &&
            (ui.action != null || (!(state.tab == Tab.PROFILES && progress) && ui.connectionError == null))
    }
}

private fun DesktopPage.noticeColor(warningClosed: Boolean): Color =
    if (!warningClosed && ui.guardProblem != null) {
        desktopColors.error
    } else if (!warningClosed &&
        (ui.networkWarning.isNotBlank() || ui.resumeWarning != null)
    ) {
        LightGuide.problem
    } else {
        muted
    }

@Composable
internal fun UndoOnShelf(controller: DesktopController) {
    val pending by controller.library.undoOffer.collectAsState()
    pending?.let { item ->
        LaunchedEffect(item) {
            delay(12_000)
            controller.library.dismissUndo(item)
        }
        LibraryUndoStrip(
            item.message, { controller.library.undo(item) },
            { controller.library.dismissUndo(item) }, Modifier.testTag("deleted_bar")
        )
    }
}
