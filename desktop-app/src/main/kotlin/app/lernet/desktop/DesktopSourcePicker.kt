package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderConnection
import app.lernet.engine.RunMode
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.SourceChange
import app.lernet.ui.controls.SourceChangeExpired
import app.lernet.ui.controls.SpringCommand
import app.lernet.ui.controls.sourceCaption

/** Both the cassette shelf and the Boost dialog must use the same restart confirmation. */
internal class DesktopSourcePicker(
    private val saved: StoredState,
    private val tunnel: TunnelSnapshot,
    private val controller: DesktopController,
    private val review: (WindowsSelection) -> Unit,
) : (String, Boolean) -> Unit {
    override fun invoke(id: String, folder: Boolean) {
        val choice = controller.choices.selection(saved, id, folder, tunnel)
        if (choice == null) controller.showMessage("Источник больше не доступен.") else review(choice)
    }

    fun chooseBoost(id: String, swap: Boolean, policy: FolderConnection): Boolean {
        val choice = controller.choices.prepareBoostFolder(saved, tunnel, id, swap, policy) ?: return false
        review(choice)
        return true
    }
}

@Composable
internal fun confirmedProfileSelection(
    saved: StoredState,
    tunnel: TunnelSnapshot,
    controller: DesktopController,
    onSelect: (WindowsSelection) -> Unit,
): DesktopSourcePicker {
    var pending by remember(controller) { mutableStateOf<WindowsSelection?>(null) }
    pending?.let { choice ->
        val dismiss = { if (pending === choice) pending = null }
        var expired by remember(choice) { mutableStateOf(false) }
        // The controller can already see a new attempt or library revision before the next UI frame.
        // A Boost edit, conversely, may have saved the new revision before it reaches this composition.
        if (expired || !controller.choices.choiceCurrent(choice)) {
            SideEffect { expired = true }
            SourceChangeExpired(dismiss)
        } else {
            SourceReview(choice, controller.liveSession.runningMode(), dismiss) {
                if (pending === choice && !expired) {
                    if (controller.choices.choiceCurrent(choice)) {
                        pending = null
                        onSelect(choice)
                    } else {
                        expired = true
                    }
                }
            }
        }
    }
    return DesktopSourcePicker(saved, tunnel, controller) { choice ->
        if (choice.restart) pending = choice else onSelect(choice)
    }
}

@Composable
private fun SourceReview(choice: WindowsSelection, currentMode: RunMode?, dismiss: () -> Unit, accept: () -> Unit) {
    val saved = choice.before
    val names = remember(saved) { saved.libraryLabels() }
    InstrumentDialog(
        onDismissRequest = dismiss, layout = DialogLayout(modifier = Modifier.testTag("source_change_dialog")),
        title = { Text("Сменить и переподключить?") }, scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (choice.needsElevation) {
                    Text(
                        "Нет прав администратора. Доступен только локальный прокси.", color = LightGuide.warning,
                    )
                }
                SourceChange(
                    saved.profiles.firstOrNull { it.id == choice.installed.member }?.let {
                        names.sourceCaption(it.id, it.name, choice.installed.folder)
                    },
                    names.sourceCaption(choice.profile.id, choice.profile.name, choice.folder?.id),
                    choice.mode == RunMode.PROXY, choice.target.boost, currentMode,
                )
            }
        },
        confirmButton = { SpringCommand("Отмена", "Сменить", true, dismiss) { accept() } },
    )
}
