package app.lernet.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.compile.ProfilePart
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.nav.LocalWorkspaceSpace

@Composable
internal fun ProfileSaveCommand(state: ConfigEditorUiState, modifier: Modifier, save: () -> Unit) {
    val space = LocalWorkspaceSpace.current
    InstrumentCommand(
        onClick = save,
        enabled = !state.busy &&
            (state.subscriptionUrl == null || !state.previewPending && state.previewIssue == null),
        modifier = modifier.testTag("profile_save"),
    ) {
        val issue = state.previewIssue
        val label = saveLabel(state, issue)
        if (space.short) {
            CompactLabel(
                label,
                when {
                    state.saving || state.subscriptionUrl != null && state.previewPending -> "Ждём…"
                    issue != null -> "Проверить"
                    else -> stringResource(R.string.cfg_save)
                }
            )
        } else {
            Text(label)
        }
    }
}

@Composable
internal fun ConfigHeader(
    state: ConfigEditorUiState,
    page: ProfileProperty,
    back: () -> Unit,
    hasCommand: Boolean,
    commit: @Composable (Modifier) -> Unit,
) {
    val metrics = rememberCompactMetrics()
    val space = LocalWorkspaceSpace.current
    val title = if (page == ProfileProperty.DETAILS) state.profileName.ifBlank { page.title } else page.title
    if (space.short) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            InstrumentIconKey(back, Modifier.size(48.dp), enabled = !state.busy) {
                Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back))
            }
            Box(Modifier.weight(1f)) {
                CompactLabel(
                    title,
                    when (page) {
                        ProfileProperty.DETAILS -> "Кассета"
                        ProfileProperty.DNS -> "DNS"
                        ProfileProperty.PREVIEW -> "Сборка"
                        ProfileProperty.EXTENSIONS -> "Свойства"
                        ProfileProperty.SERVER -> "Сервер"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            }
            if (hasCommand) commit(Modifier.widthIn(min = 108.dp, max = 196.dp).heightIn(min = 48.dp))
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = metrics.gutter, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            InstrumentIconKey(back, enabled = !state.busy) { Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back)) }
            InstrumentHeading(title, parent = if (page == ProfileProperty.DETAILS) "Конфиг" else state.profileName)
        }
    }
}

@Composable
private fun saveLabel(state: ConfigEditorUiState, issue: ProfilePart?): String = when {
    state.saving -> stringResource(R.string.saving)
    state.subscriptionUrl != null && state.previewPending -> stringResource(R.string.cfg_checking_exit)
    state.subscriptionUrl != null && issue != null -> stringResource(R.string.cfg_invalid_exit)
    state.subscriptionUrl != null -> stringResource(R.string.cfg_save_exit)
    issue == ProfilePart.OUTBOUND -> stringResource(R.string.cfg_check_assembly)
    issue != null -> stringResource(R.string.cfg_check_field, issue.title)
    else -> stringResource(R.string.cfg_save)
}
