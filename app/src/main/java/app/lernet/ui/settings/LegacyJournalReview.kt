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

private class JournalReview(
    private val files: LegacyJournalCopies,
) {
    var copies by mutableStateOf<List<LegacyCopy>?>(null)
        private set
    var selected by mutableStateOf<Set<LegacyCopy>>(emptySet())
        private set
    var failure by mutableStateOf(false)
        private set
    var result by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var confirm by mutableStateOf(false)
    var deleting by mutableStateOf(false)

    val choices get() = copies.orEmpty()

    fun choose(presented: List<LegacyCopy>, checked: Boolean, item: LegacyCopy? = null) {
        if (confirm || deleting || presented !== copies) return
        selected = when {
            item == null -> if (checked) choices.toSet() else emptySet()
            checked -> selected + item
            else -> selected - item
        }
    }

    fun current(reviewing: Boolean) = !deleting && reviewing == confirm

    suspend fun refresh() {
        val scan = withContext(Dispatchers.IO) { runCatching { files.list() } }
        if (scan.isFailure) failure = true
        copies = scan.getOrDefault(emptyList())
    }

    suspend fun remove(targets: Set<LegacyCopy>) {
        val removed = withContext(Dispatchers.IO) { runCatching { files.remove(targets) } }
        result = removed.getOrNull()?.let { it to targets.size }
        failure = removed.isFailure
        selected = emptySet()
        refresh()
        confirm = false
        deleting = false
    }
}

@Composable
internal fun LegacyJournalReview(files: LegacyJournalCopies, close: () -> Unit) = key(files) {
    val review = remember(files) { JournalReview(files) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(files) { review.refresh() }
    val targets = review.selected
    val reviewing = review.confirm
    val decision = rememberDialogDecision(reviewing to targets)
    fun cancel() {
        if (!review.current(reviewing) || !decision.close()) return
        if (reviewing) review.confirm = false else close()
    }
    fun proceed() {
        if (!review.current(reviewing) || review.selected != targets || targets.isEmpty()) return
        if (!decision.close()) return
        if (!reviewing) {
            review.confirm = true
            return
        }
        review.deleting = true
        scope.launch { review.remove(targets) }
    }
    InstrumentDialog(::cancel, title = {
        Text(stringResource(if (reviewing) R.string.journal_legacy_confirm else R.string.journal_legacy_title))
    }, text = {
        key(reviewing) { JournalChoices(review) }
    }, confirmButton = {
        if (targets.isNotEmpty()) {
            key(decision) {
                InstrumentKey(::proceed, enabled = !review.deleting, modifier = Modifier.testTag("legacy-action")) {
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
            InstrumentAuxKey(::cancel, enabled = !review.deleting) {
                Text(stringResource(if (reviewing) R.string.journal_legacy_back else R.string.journal_legacy_close))
            }
        }
    })
}

@Composable
private fun JournalChoices(review: JournalReview) {
    val context = LocalContext.current
    val date = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm").withZone(ZoneId.systemDefault()) }
    val reviewing = review.confirm
    val choices = review.choices
    val selected = review.selected
    val shown = if (reviewing) choices.filter { it in selected } else choices
    DialogList(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { JournalReviewSummary(review) }
        if (!reviewing && choices.size > 1) {
            item {
                CopyChoice(
                    stringResource(R.string.journal_legacy_all),
                    stringResource(
                        R.string.journal_legacy_summary, choices.size,
                        Formatter.formatShortFileSize(context, choices.sumOf { it.size })
                    ),
                    selected.size == choices.size,
                    Modifier.testTag("journal-select-all")
                ) { all -> review.choose(choices, all) }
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
                    { checked -> review.choose(choices, checked, row) }
                }
            )
        }
    }
}

@Composable
private fun JournalReviewSummary(review: JournalReview) {
    val context = LocalContext.current
    val selected = review.selected
    Text(
        if (review.confirm) {
            stringResource(
                R.string.journal_legacy_warning, selected.size,
                Formatter.formatShortFileSize(context, selected.sumOf { it.size })
            )
        } else {
            stringResource(R.string.journal_legacy_review)
        },
        style = MaterialTheme.typography.bodySmall
    )
    if (review.failure) Text(stringResource(R.string.journal_legacy_error), color = MaterialTheme.colorScheme.error)
    review.result?.let { (removed, total) ->
        Text(stringResource(R.string.journal_legacy_removed, removed, total), style = MaterialTheme.typography.bodyMedium)
    }
    if (review.copies == null || review.deleting) {
        Text(stringResource(if (review.deleting) R.string.journal_legacy_removing else R.string.journal_legacy_running))
    } else if (review.choices.isEmpty() && !review.failure) {
        Text(stringResource(R.string.journal_legacy_empty))
    }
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
