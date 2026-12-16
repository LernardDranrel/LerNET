package app.lernet.ui.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.LibraryIssue
import app.lernet.R
import app.lernet.ui.controls.InstrumentWindow
import app.lernet.ui.controls.LibraryAccessPanel
import app.lernet.ui.controls.instrumentDesk

/** After a good first read leave the editor, keyboard state and navigation entries mounted below the window. */
@Composable
internal fun LibraryOpening(
    issue: LibraryIssue?,
    retry: () -> Unit,
    compact: Boolean = false,
    overlay: Boolean = false,
    recovery: LibraryRecovery? = null,
) {
    val progress = recovery?.progress?.collectAsStateWithLifecycle()?.value ?: RecoveryProgress.IDLE
    val copying = progress == RecoveryProgress.CHOOSING || progress == RecoveryProgress.WRITING
    val message = stringResource(openingMessage(issue))
    val failed = issue != null && issue != LibraryIssue.RETRYING
    val hint = if (failed) {
        stringResource(
            when (issue) {
                LibraryIssue.NEWER -> R.string.library_newer_hint
                LibraryIssue.LEGACY -> R.string.library_legacy_hint
                LibraryIssue.DAMAGED -> R.string.library_damaged_hint
                else -> R.string.library_retry_hint
            }
        )
    } else {
        null
    }
    val other: (@Composable () -> Unit)? = if (issue.preservable && recovery != null) {
        { LibraryRecoveryKey(issue, recovery, progress) }
    } else {
        null
    }
    val caption = if (copying) stringResource(R.string.library_copy_writing) else message
    val attempt = retry.takeIf { failed && !copying }
    if (overlay) {
        InstrumentWindow({}, DialogProperties(usePlatformDefaultWidth = false)) {
            LibraryAccessPanel(caption, Modifier.padding(12.dp), true, hint, attempt, other = other)
        }
    } else {
        val bounds = if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize().instrumentDesk().safeDrawingPadding()
        LibraryAccessPanel(caption, bounds, compact, hint, attempt, other = other)
    }
}

private fun openingMessage(issue: LibraryIssue?): Int = when (issue) {
    LibraryIssue.CONFIGS -> R.string.library_unreadable
    LibraryIssue.PREFERENCES -> R.string.preferences_unreadable
    LibraryIssue.NEWER -> R.string.library_newer
    LibraryIssue.LEGACY -> R.string.library_legacy
    LibraryIssue.DAMAGED -> R.string.library_damaged
    else -> R.string.library_opening
}
