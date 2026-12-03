package app.lernet.ui.settings

import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.log.JournalCeiling
import app.lernet.ui.components.PanelCard

/** Audit S2: login and password of the local proxy live in the «Режим» row and only when «Прокси» is chosen. */
@Composable
internal fun ProxyCredentialsFields(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    val savedUser = state.settings.proxyUsername
    val savedPassword = state.settings.proxyPassword
    var user by remember(savedUser) { mutableStateOf(savedUser) }
    var password by remember(savedPassword) { mutableStateOf(savedPassword) }
    val clearing = user.isBlank() && password.isEmpty()
    val valid = clearing || (LocalProxyAccess.valid(user.trim()) && LocalProxyAccess.valid(password))
    Column(Modifier.testTag("settings_proxy_credentials"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.settings_proxy_access), style = MaterialTheme.typography.labelLarge)
        SettingHelp(stringResource(R.string.settings_proxy_password_help))
        InstrumentField(
            value = user,
            onValueChange = { user = it.take(64) },
            label = { Text(stringResource(R.string.proxy_login)) },
            singleLine = true,
            isError = !valid && user.isNotEmpty() && !LocalProxyAccess.valid(user.trim()),
            modifier = Modifier.fillMaxWidth(),
        )
        InstrumentField(
            value = password,
            onValueChange = { password = it.take(64) },
            label = { Text(stringResource(R.string.proxy_password)) },
            singleLine = true,
            isError = !valid && password.isNotEmpty() && !LocalProxyAccess.valid(password),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        SettingHelp(stringResource(R.string.settings_proxy_password_rules))
    }
    LaunchedEffect(user, password) {
        kotlinx.coroutines.delay(900)
        if (valid && (user.trim() != savedUser || password != savedPassword)) onIntent(SettingsIntent.SetProxyCredentials(user, password))
    }
}

@Composable
internal fun JournalDefaultsCard(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    val saved = state.settings.journalMaxMb
    var draft by remember(saved) { mutableStateOf(saved.toString()) }
    PanelCard {
        Text(stringResource(R.string.settings_journal), style = MaterialTheme.typography.titleMedium)
        SettingHelp(stringResource(R.string.settings_journal_help))
        InstrumentNumberField(stringResource(R.string.settings_journal_limit), draft,
            { draft = it }, 1..500, unit = stringResource(R.string.settings_megabytes))
        InstrumentKey(
            onClick = { draft.toIntOrNull()?.let { onIntent(SettingsIntent.ProposeJournal(it)) } },
            enabled = draft.toIntOrNull()?.let { it in 1..500 && it != saved } == true,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.apply)) }
        LogLevelRows(state, onIntent)
    }
    val pending = state.pendingJournalMb
    if (pending != null) {
        InstrumentDialog(
            onDismissRequest = { onIntent(SettingsIntent.DismissJournal) },
            title = { Text(stringResource(R.string.settings_journal_confirm_title)) },
            text = { Text(stringResource(R.string.settings_journal_confirm_body, JournalCeiling.mb(pending))) },
            confirmButton = {
                InstrumentAuxKey(onClick = { onIntent(SettingsIntent.ConfirmJournal) }) { Text(stringResource(R.string.apply)) }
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
