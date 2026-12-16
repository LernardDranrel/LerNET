package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

sealed interface TemplateAction {
    data class Select(val id: String) : TemplateAction
    data class Create(val name: String) : TemplateAction
    data class Rename(val id: String, val name: String) : TemplateAction
    data class Delete(val id: String) : TemplateAction
}

private enum class TemplateDialog { CREATE, RENAME, DELETE }

private class TemplateRequest(val dialog: TemplateDialog, val id: String)

// A name draft may survive recreation. A request to delete a template must be reviewed again.
private val templateRequestSaver = listSaver<TemplateRequest?, String>(
    save = { form ->
        if (form == null || form.dialog == TemplateDialog.DELETE) emptyList() else listOf(form.dialog.name, form.id)
    },
    restore = { saved ->
        val editing = TemplateDialog.entries.firstOrNull { it != TemplateDialog.DELETE && it.name == saved.firstOrNull() }
        if (editing != null && saved.size == 2) TemplateRequest(editing, saved[1]) else null
    },
)

/** Edits the selected workspace; publishing its policy is a separate action at the call site. */
@Composable
fun ExpertTemplatePicker(
    choices: List<Pair<String, String>>,
    selectedId: String,
    enabled: Boolean,
    onChange: suspend (TemplateAction) -> String?,
    modifier: Modifier = Modifier,
    protectedId: String? = null,
    compact: Boolean = false,
    catalog: List<*> = choices,
) {
    // Drop any confirmation tied to a replaced template, even if an import reused its name and ID.
    key(selectedId, catalog, protectedId) {
        TemplatePickerContent(choices, selectedId, enabled, onChange, modifier, protectedId, compact)
    }
}

@Composable
private fun TemplatePickerContent(
    choices: List<Pair<String, String>>,
    selectedId: String,
    enabled: Boolean,
    onChange: suspend (TemplateAction) -> String?,
    modifier: Modifier,
    protectedId: String?,
    compact: Boolean,
) {
    val scope = rememberCoroutineScope()
    val current = choices.firstOrNull { it.first == selectedId }?.second
    var choosing by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    var pickRemoval by remember { mutableStateOf(false) }
    var request by rememberSaveable(stateSaver = templateRequestSaver) { mutableStateOf<TemplateRequest?>(null) }
    val dialog = request?.dialog
    var name by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val available = enabled && !busy && current != null
    val many = choices.size > 6
    val removable = remember(choices, selectedId, protectedId) {
        choices.filter { it.first != selectedId && it.first != protectedId }
    }
    fun closeDialog() {
        request = null
        error = null
    }
    fun submit(action: TemplateAction) {
        if (!available || busy || (action is TemplateAction.Select && request != null)) return
        if (action is TemplateAction.Delete && removable.none { it.first == action.id }) return
        busy = true
        error = null
        scope.launch {
            try {
                error = onChange(action)
                if (error == null) closeDialog()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Не удалось изменить шаблон. Проверьте список и повторите попытку."
            } finally {
                busy = false
            }
        }
    }
    fun openDialog(next: TemplateDialog, id: String = selectedId) {
        if (busy || request != null) return
        managing = false
        pickRemoval = false
        request = TemplateRequest(next, id)
        name = if (next == TemplateDialog.RENAME) current.orEmpty() else ""
        error = null
    }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.weight(1f)) {
                InstrumentKey(
                    { choosing = true }, enabled = available,
                    modifier = Modifier.fillMaxWidth().heightIn(min = if (compact) 32.dp else 48.dp)
                        .semantics { contentDescription = "Выбрать шаблон" }.testTag("expert_template_picker"),
                    contentPadding = if (compact) {
                        PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    } else {
                        ButtonDefaults.ContentPadding
                    },
                ) {
                    if (!compact || !many) {
                        Text(
                            "Шаблон",
                            Modifier.padding(end = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        current ?: "…", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center
                    )
                    Text("▾")
                }
                if (dialog == null && choosing && many) {
                    ChoiceSheet("Выбрать шаблон", choices, { choosing = false }, chosen = selectedId) { id ->
                        choosing = false
                        if (id != selectedId) submit(TemplateAction.Select(id))
                    }
                }
                if (dialog == null && !many && !managing) {
                    InstrumentMenu(choosing, { choosing = false }) {
                        choices.forEach { (id, label) ->
                            InstrumentMenuItem(
                                text = { Text(label) },
                                trailingIcon = { if (id == selectedId) Text("✓") },
                                onClick = {
                                    choosing = false
                                    if (id != selectedId) submit(TemplateAction.Select(id))
                                },
                            )
                        }
                        HorizontalDivider()
                        InstrumentMenuItem(text = { Text("Создать копию…") }, onClick = {
                            choosing = false
                            openDialog(TemplateDialog.CREATE)
                        })
                        if (compact) {
                            InstrumentMenuItem(text = { Text("Действия с шаблонами…") }, onClick = {
                                choosing = false
                                pickRemoval = false
                                managing = true
                            })
                        }
                    }
                }
            }
            Box {
                if (!compact || many) {
                    InstrumentAuxKey(
                        {
                            managing = true
                            pickRemoval = false
                        }, enabled = available,
                        modifier = Modifier.heightIn(min = if (compact) 36.dp else 48.dp).widthIn(min = if (compact) 36.dp else 48.dp)
                            .semantics { contentDescription = "Действия с шаблонами" }.testTag("expert_template_actions"),
                    ) { KeyIcon(KeyGlyph.MoreHorizontal) }
                }
                if (dialog == null && managing && pickRemoval && removable.size > 6) {
                    ChoiceSheet("Какой шаблон удалить?", removable, { managing = false }) {
                        openDialog(TemplateDialog.DELETE, it)
                    }
                } else if (dialog == null && !choosing) {
                    InstrumentMenu(managing, { managing = false }) {
                        if (pickRemoval) {
                            removable.forEach { (id, label) ->
                                InstrumentMenuItem(text = { Text(label) }, onClick = { openDialog(TemplateDialog.DELETE, id) })
                            }
                        } else {
                            InstrumentMenuItem(text = { Text("Создать копию…") }, onClick = { openDialog(TemplateDialog.CREATE) })
                            InstrumentMenuItem(text = { Text("Переименовать…") }, onClick = { openDialog(TemplateDialog.RENAME) })
                            InstrumentMenuItem(
                                text = { Text("Удалить другой шаблон…") },
                                enabled = removable.isNotEmpty(), onClick = { pickRemoval = true }
                            )
                        }
                    }
                }
            }
        }
        if (dialog == null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    val shown = request ?: return
    val editing = shown.dialog
    val target = shown.id
    val displayedName = name
    val targetName = choices.firstOrNull { it.first == target }?.second ?: return
    val renaming = editing == TemplateDialog.RENAME
    val changed = if (renaming) name.trim() != targetName else name.isNotBlank()
    val issue = when {
        editing == TemplateDialog.DELETE -> null
        name.isNotEmpty() && name.isBlank() -> "Введите название шаблона"
        name.any { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' } ->
            "Введите название в одну строку без управляющих символов"
        choices.any { (id, label) -> (!renaming || id != target) && label.lowercase() == name.trim().lowercase() } ->
            "Шаблон с таким названием уже есть"
        else -> null
    }
    val close = rememberExpertDismiss(editing != TemplateDialog.DELETE && changed, busy) {
        if (!busy && request === shown) closeDialog()
    }
    val title = when (editing) {
        TemplateDialog.CREATE -> "Копия шаблона"
        TemplateDialog.RENAME -> "Переименовать шаблон"
        TemplateDialog.DELETE -> "Удалить шаблон?"
    }
    val actionLabel = when (editing) {
        TemplateDialog.CREATE -> "Создать"
        TemplateDialog.RENAME -> "Сохранить"
        TemplateDialog.DELETE -> "Удалить"
    }
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(title) },
        scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (editing) {
                    TemplateDialog.CREATE -> Text("Скопируются сохранённая схема и черновик «$targetName».")
                    TemplateDialog.RENAME -> Unit
                    TemplateDialog.DELETE -> Text("Будут удалены сохранённая схема и черновик «$targetName». Это действие нельзя отменить.")
                }
                if (editing != TemplateDialog.DELETE) {
                    InstrumentField(
                        name, {
                            name = it
                            error = null
                        }, label = { Text("Название шаблона") },
                        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("expert_template_name")
                    )
                }
                (issue ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            InstrumentCommand(
                {
                    if (request === shown && name == displayedName) {
                        submit(
                            when (editing) {
                                TemplateDialog.CREATE -> TemplateAction.Create(displayedName.trim())
                                TemplateDialog.RENAME -> TemplateAction.Rename(target, displayedName.trim())
                                TemplateDialog.DELETE -> TemplateAction.Delete(target)
                            }
                        )
                    }
                }, modifier = Modifier.testTag("expert_template_submit"),
                enabled = available &&
                    (
                        editing == TemplateDialog.DELETE ||
                            (changed && name.isNotBlank() && issue == null)
                        )
            ) {
                Text(if (busy) "Сохраняем…" else actionLabel)
            }
        },
        dismissButton = {
            InstrumentAuxKey(close, enabled = !busy) { Text("Отмена") }
        },
    )
}
