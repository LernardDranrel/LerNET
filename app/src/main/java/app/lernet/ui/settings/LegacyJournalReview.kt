package app.lernet.ui.settings

import android.text.format.Formatter
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.log.LegacyCopy
import app.lernet.log.LegacyJournalCopies
import app.lernet.log.OwnJournalDownloads
import app.lernet.ui.controls.DialogList
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.rememberDialogDecision
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@RequiresApi(29)
@Composable
internal fun LegacyJournalKey() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    InstrumentJackRow(
        stringResource(R.string.journal_legacy_title), stringResource(R.string.journal_legacy_hint),
        stringResource(R.string.journal_legacy_action), { open = true }, Modifier.testTag("journal-legacy")
    )
    if (open) LegacyJournalReview(remember(context) { OwnJournalDownloads(context) }) { open = false }
}

@Composable
internal fun LegacyJournalReview(files: LegacyJournalCopies, close: () -> Unit) = key(files) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copies by remember { mutableStateOf<List<LegacyCopy>?>(null) }
    var selected by remember { mutableStateOf<Set<LegacyCopy>>(emptySet()) }
    var failure by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val date = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm").withZone(ZoneId.systemDefault()) }
    suspend fun refresh() {
        val scan = withContext(Dispatchers.IO) { runCatching { files.list() } }
        if (scan.isFailure) failure = true
        copies = scan.getOrDefault(emptyList())
    }
    LaunchedEffect(files) { refresh() }
    val choices = copies.orEmpty()
    val targets = selected
    val reviewing = confirm
    val decision = rememberDialogDecision(reviewing to targets)
    val shown = if (reviewing) choices.filter { it in targets } else choices
    fun cancel() {
        if (deleting || reviewing != confirm || !decision.close()) return
        if (reviewing) confirm = false else close()
    }
    fun proceed() {
        if (deleting || reviewing != confirm || selected != targets || targets.isEmpty() || !decision.close()) return
        if (!reviewing) {
            confirm = true
            return
        }
        deleting = true
        scope.launch {
            val removed = withContext(Dispatchers.IO) { runCatching { files.remove(targets) } }
            result = removed.getOrNull()?.let { it to targets.size }
            failure = removed.isFailure
            selected = emptySet()
            refresh()
            confirm = false
            deleting = false
        }
    }
    InstrumentDialog(::cancel, title = {
        Text(stringResource(if (confirm) R.string.journal_legacy_confirm else R.string.journal_legacy_title))
    }, text = {
        key(confirm) {
            DialogList(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(
                        if (confirm) {
                            stringResource(
                                R.string.journal_legacy_warning, selected.size,
                                Formatter.formatShortFileSize(context, selected.sumOf { it.size })
                            )
                        } else {
                            stringResource(R.string.journal_legacy_review)
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (failure) item { Text(stringResource(R.string.journal_legacy_error), color = MaterialTheme.colorScheme.error) }
                result?.let { (removed, total) ->
                    item {
                        Text(stringResource(R.string.journal_legacy_removed, removed, total), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (copies == null || deleting) {
                    item {
                        Text(stringResource(if (deleting) R.string.journal_legacy_removing else R.string.journal_legacy_running))
                    }
                } else if (choices.isEmpty() && !failure) {
                    item { Text(stringResource(R.string.journal_legacy_empty)) }
                }
                if (!confirm && choices.size > 1) {
                    item {
                        CopyChoice(
                            stringResource(R.string.journal_legacy_all),
                            stringResource(
                                R.string.journal_legacy_summary, choices.size,
                                Formatter.formatShortFileSize(context, choices.sumOf { it.size })
                            ),
                            selected.size == choices.size,
                            Modifier.testTag("journal-select-all")
                        ) { all -> if (!confirm && !deleting) selected = if (all) choices.toSet() else emptySet() }
                    }
                }
                items(shown, key = { it.id }) { row ->
                    CopyChoice(
                        row.name,
                        date.format(Instant.ofEpochSecond(row.modifiedSeconds)) + " · " +
                            Formatter.formatShortFileSize(context, row.size),
                        row in selected,
                        Modifier.testTag("journal-copy-" + row.id),
                        if (reviewing) {
                            null
                        } else {
                            { checked ->
                                if (!confirm && !deleting) selected = if (checked) selected + row else selected - row
                            }
                        }
                    )
                }
            }
        }
    }, confirmButton = {
        if (targets.isNotEmpty()) {
            key(decision) {
                InstrumentKey(::proceed, enabled = !deleting, modifier = Modifier.testTag("legacy-action")) {
                    Text(
                        if (reviewing) {
                            stringResource(R.string.journal_legacy_commit)
                        } else {
                            stringResource(R.string.journal_legacy_delete, targets.size)
                        }
                    )
                }
            }
        }
    }, dismissButton = {
        key(decision) {
            InstrumentAuxKey(::cancel, enabled = !deleting) {
                Text(stringResource(if (reviewing) R.string.journal_legacy_back else R.string.journal_legacy_close))
            }
        }
    })
}

@Composable
private fun CopyChoice(title: String, subtitle: String, checked: Boolean, modifier: Modifier, change: ((Boolean) -> Unit)?) {
    val label: @Composable RowScope.() -> Unit = {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (change == null) {
        Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, content = label)
    } else {
        InstrumentToggleRow(checked, change, modifier.fillMaxWidth(), role = Role.Checkbox, content = label)
    }
}
