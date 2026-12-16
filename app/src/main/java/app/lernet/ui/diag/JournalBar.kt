package app.lernet.ui.diag

import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import app.lernet.R
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.text.JournalWords
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.icons.LerNetSymbols

@Composable
internal fun JournalSession.JournalBar(
    state: DiagUiState,
    navigation: DiagNavigation,
    lines: List<String>,
    onIntent: (DiagIntent) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    InstrumentPageBar(
        title = { Text(if (technical) JournalWords.TECHNICAL else stringResource(R.string.diag_title)) },
        navigationIcon = {
            InstrumentIconKey(onClick = { if (technical) technical = false else navigation.onBack() }) {
                Icon(LerNetSymbols.arrowBack(), contentDescription = stringResource(R.string.back))
            }
        },
        actions = {
            if (!technical) RecordingKey(state.recording, onIntent)
            InstrumentIconKey(onClick = { menu = true }, Modifier.testTag("journal_more")) {
                Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.journal_more))
            }
            InstrumentMenu(menu, onDismissRequest = { menu = false }) {
                MenuChoices(state, navigation, lines, onIntent) { menu = false }
            }
        },
    )
}

@Composable
private fun RecordingKey(recording: Boolean, onIntent: (DiagIntent) -> Unit) {
    InstrumentIconKey(
        onClick = { onIntent(DiagIntent.SetRecording(!recording)) },
        Modifier.testTag("journal_live")
    ) {
        Icon(
            if (recording) LerNetSymbols.pause() else LerNetSymbols.record(),
            contentDescription = stringResource(
                if (recording) R.string.journal_live_pause else R.string.journal_live_resume
            ),
            tint =
            if (recording) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun JournalSession.MenuChoices(
    state: DiagUiState,
    navigation: DiagNavigation,
    lines: List<String>,
    onIntent: (DiagIntent) -> Unit,
    dismiss: () -> Unit,
) {
    if (technical) {
        InstrumentMenuItem(text = { Text("Обновить журнал") }, onClick = {
            dismiss()
            refresh++
        })
    } else {
        InstrumentMenuItem(text = { Text(JournalWords.TECHNICAL) }, onClick = {
            dismiss()
            technical = true
        })
    }
    InstrumentMenuItem(text = {
        Text(
            when {
                !technical -> stringResource(R.string.journal_copy_choice)
                logQuery.isNotBlank() -> stringResource(R.string.journal_copy_matches, lines.size)
                else -> stringResource(R.string.journal_copy)
            }
        )
    }, enabled = !technical || lines.isNotEmpty(), onClick = {
        dismiss()
        if (technical) onIntent(DiagIntent.CopyTechnical(lines)) else copyOptions = true
    })
    InstrumentMenuItem(text = {
        Text(
            stringResource(
                if (technical && logQuery.isNotBlank()) R.string.journal_save_all else R.string.journal_share
            )
        )
    }, onClick = {
        dismiss()
        onIntent(DiagIntent.ShareLogs)
    })
    if (!technical) {
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.journal_save_record)) },
            onClick = {
                dismiss()
                onIntent(DiagIntent.ExportRecording)
            }
        )
    }
    if (!technical && (state.recorded != null || state.rows.any { it.status != LiveConnStatus.OPEN })) {
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.journal_clear)) },
            onClick = {
                dismiss()
                clear = true
            }
        )
    }
    if (technical || navigation.onOpenTrace == null) {
        HorizontalDivider()
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.expert_device_network)) },
            onClick = {
                dismiss()
                navigation.onOpenNetwork()
            }
        )
    }
}
