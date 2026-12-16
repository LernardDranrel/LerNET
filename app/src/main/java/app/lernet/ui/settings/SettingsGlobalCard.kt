package app.lernet.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.engine.log.JournalCeiling
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.ProxyCredentialsEditor

@Composable
internal fun ProxyCredentialsFields(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    ProxyCredentialsEditor(state.settings.proxyUsername, state.settings.proxyPassword) { user, password ->
        onIntent(SettingsIntent.SetProxyCredentials(user, password))
    }
}

@Composable
internal fun JournalDefaultsCard(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    val saved = state.settings.journalMaxMb
    val limits = JournalCeiling.MIN_MB..JournalCeiling.MAX_MB
    var draft by remember(saved) { mutableStateOf(saved.toString()) }
    PanelCard {
        Text(stringResource(R.string.settings_journal), style = MaterialTheme.typography.titleMedium)
        SettingHelp(stringResource(R.string.settings_journal_help))
        InstrumentNumberField(
            stringResource(R.string.settings_journal_limit),
            draft,
            { draft = it },
            NumberFormatSpec(limits, initial = saved, unit = stringResource(R.string.settings_megabytes)),
        )
        InstrumentKey(
            onClick = { draft.toIntOrNull()?.let { onIntent(SettingsIntent.ProposeJournal(it)) } },
            enabled = draft.toIntOrNull()?.let { it in limits && it != saved } == true,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.apply)) }
        LogLevelRows(state, onIntent)
    }
    val pending = state.pendingJournalMb
    if (pending != null) {
        InstrumentDialog(
            onDismissRequest = { onIntent(SettingsIntent.DismissJournal) },
            title = { Text(stringResource(R.string.settings_journal_confirm_title)) },
            scroll = rememberScrollState(),
            text = { Text(stringResource(R.string.settings_journal_confirm_body, JournalCeiling.mb(pending))) },
            confirmButton = {
                InstrumentAuxKey(onClick = { onIntent(SettingsIntent.ConfirmJournal(pending)) }) { Text(stringResource(R.string.apply)) }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { onIntent(SettingsIntent.DismissJournal) }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun SettingHelp(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
