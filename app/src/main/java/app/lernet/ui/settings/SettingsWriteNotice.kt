package app.lernet.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsPlatform

@Composable
private fun issueText(issue: SettingIssue): String =
    stringResource(R.string.settings_write_failed, stringResource(issue.field.title))

/** Route late failures back to Settings even if the initiating screen has already been popped. */
@Composable
internal fun SettingsWriteNotice(
    issue: SettingIssue?,
    inline: Boolean,
    host: SnackbarHostState,
    open: () -> Unit,
) {
    var shown by remember { mutableLongStateOf(0L) }
    val currentOpen by rememberUpdatedState(open)
    val action = stringResource(R.string.settings_write_action)
    val message = issue?.let { stringResource(R.string.settings_write_short, stringResource(it.field.title)) }
    LaunchedEffect(issue, inline, host) {
        if (issue == null || issue.attempt <= shown || message == null) return@LaunchedEffect
        if (!inline && host.showSnackbar(message, action, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
            currentOpen()
        }
        shown = issue.attempt
    }
}

@Composable
internal fun SettingsWriteCard(
    issue: SettingIssue,
    page: SettingPanel?,
    open: (SettingPanel) -> Unit,
    acknowledge: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            issueText(issue),
            Modifier.testTag("settings_save_error").semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
        val target = issue.field.panel
        if (target != page) {
            InstrumentAuxKey({ open(target) }, Modifier.fillMaxWidth().testTag("settings_write_open")) {
                Text(stringResource(R.string.settings_write_open, target.titleFor(SettingsPlatform.ANDROID)))
            }
        }
        InstrumentAuxKey(acknowledge, Modifier.fillMaxWidth().testTag("settings_write_dismiss")) {
            Text(stringResource(R.string.dismiss))
        }
    }
}
