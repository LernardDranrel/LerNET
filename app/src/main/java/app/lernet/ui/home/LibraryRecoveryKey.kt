package app.lernet.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.lernet.LibraryIssue
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LightGuide

@Composable
internal fun LibraryRecoveryKey(issue: LibraryIssue?, action: LibraryRecovery, progress: RecoveryProgress) {
    var confirming by remember(issue) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        action.complete(it)
    }
    when (progress) {
        RecoveryProgress.DONE -> Text(stringResource(R.string.library_copy_saved), color = LightGuide.success)
        RecoveryProgress.FAILED -> Text(stringResource(R.string.library_copy_error), color = LightGuide.problem)
        RecoveryProgress.CHANGED -> Text(stringResource(R.string.library_copy_changed), color = LightGuide.warning)
        else -> Unit
    }
    if (progress != RecoveryProgress.WRITING && progress != RecoveryProgress.CHOOSING) {
        InstrumentAuxKey({ confirming = true }, Modifier.fillMaxWidth().testTag("library_copy")) {
            Text(stringResource(R.string.library_copy))
        }
    }
    if (confirming) {
        InstrumentDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.library_copy_title)) },
            scroll = rememberScrollState(), text = {
                Text(
                    stringResource(R.string.library_copy_disclosure),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                InstrumentCommand({
                    confirming = false
                    if (action.approve(issue)) {
                        try {
                            picker.launch("LerNET-recovery.zip")
                        } catch (_: RuntimeException) {
                            action.complete(null, failed = true)
                        }
                    }
                }, Modifier.testTag("library_copy_confirm")) { Text(stringResource(R.string.transfer_save)) }
            },
            dismissButton = {
                InstrumentAuxKey({ confirming = false }, Modifier.testTag("library_copy_cancel")) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
