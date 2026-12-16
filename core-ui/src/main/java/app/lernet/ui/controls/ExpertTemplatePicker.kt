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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private enum class TemplateMenu { CLOSED, CHOICES, ACTIONS, REMOVE }

private enum class TemplateDialog(val title: String, val actionLabel: String) {
    CREATE("Копия шаблона", "Создать"),
    RENAME("Переименовать шаблон", "Сохранить"),
    DELETE("Удалить шаблон?", "Удалить"),
}

private class TemplateRequest(val dialog: TemplateDialog, val id: String) {
    fun action(name: String): TemplateAction = when (dialog) {
        TemplateDialog.CREATE -> TemplateAction.Create(name.trim())
        TemplateDialog.RENAME -> TemplateAction.Rename(id, name.trim())
        TemplateDialog.DELETE -> TemplateAction.Delete(id)
    }

    fun issue(name: String, templates: TemplateChoices): String? = when {
        dialog == TemplateDialog.DELETE -> null
        name.isNotEmpty() && name.isBlank() -> "Введите название шаблона"
        name.any { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' } ->
            "Введите название в одну строку без управляющих символов"
        templates.choices.any { (key, label) ->
            (dialog != TemplateDialog.RENAME || key != id) && label.lowercase() == name.trim().lowercase()
        } -> "Шаблон с таким названием уже есть"
        else -> null
    }
}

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
    templates: TemplateChoices,
    enabled: Boolean,
    onChange: suspend (TemplateAction) -> String?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    // Drop any confirmation tied to a replaced template, even if an import reused its name and ID.
    key(templates.selectedId, templates.catalog, templates.protectedId) {
        val editor = rememberTemplateEditor(templates, enabled, onChange)
        editor.TemplatePickerContent(modifier, compact)
    }
}

private class TemplateEditor(
    val templates: TemplateChoices,
    private val scope: CoroutineScope,
    private val enabled: State<Boolean>,
    private val onChange: State<suspend (TemplateAction) -> String?>,
    requestState: MutableState<TemplateRequest?>,
    nameState: MutableState<String>,
    errorState: MutableState<String?>,
) {
    var menu by mutableStateOf(TemplateMenu.CLOSED)
    var request by requestState
        private set
    var name by nameState
        private set
    var error by errorState
        private set
    var busy by mutableStateOf(false)
        private set

    val available get() = enabled.value && !busy && templates.current != null

    fun closeDialog() {
        request = null
        error = null
    }

    fun editName(value: String) {
        name = value
        error = null
    }

    fun select(id: String) {
        menu = TemplateMenu.CLOSED
        if (id != templates.selectedId) submit(TemplateAction.Select(id))
    }

    fun openDialog(next: TemplateDialog, id: String = templates.selectedId) {
        if (busy || request != null) return
        menu = TemplateMenu.CLOSED
        request = TemplateRequest(next, id)
        editName(if (next == TemplateDialog.RENAME) templates.current.orEmpty() else "")
    }

    fun submit(action: TemplateAction) {
        if (!available || (action is TemplateAction.Select && request != null)) return
        if (action is TemplateAction.Delete && templates.removable.none { it.first == action.id }) return
        busy = true
        error = null
        scope.launch {
            try {
                error = onChange.value(action)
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
}

@Composable
private fun rememberTemplateEditor(
    templates: TemplateChoices,
    enabled: Boolean,
    onChange: suspend (TemplateAction) -> String?,
): TemplateEditor {
    val scope = rememberCoroutineScope()
    val editable = rememberUpdatedState(enabled)
    val commit = rememberUpdatedState(onChange)
    val request = rememberSaveable(stateSaver = templateRequestSaver) { mutableStateOf<TemplateRequest?>(null) }
    val name = rememberSaveable { mutableStateOf("") }
    val error = rememberSaveable { mutableStateOf<String?>(null) }
    return remember(templates.choices) { TemplateEditor(templates, scope, editable, commit, request, name, error) }
}

@Composable
private fun TemplateEditor.TemplatePickerContent(modifier: Modifier, compact: Boolean) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.weight(1f)) {
                TemplateButton(compact)
                // Drop the choice popup before opening actions so its rows cannot receive the next click.
                if (request == null && menu != TemplateMenu.ACTIONS && menu != TemplateMenu.REMOVE) TemplateSelection(compact)
            }
            Box {
                TemplateActions(compact)
            }
        }
        if (request == null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    request?.let { TemplateConfirmation(it) }
}

@Composable
private fun TemplateEditor.TemplateButton(compact: Boolean) {
    val many = templates.many
    val current = templates.current
    InstrumentKey(
        { menu = TemplateMenu.CHOICES }, enabled = available,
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
}

@Composable
private fun TemplateEditor.TemplateSelection(compact: Boolean) {
    val choosing = menu == TemplateMenu.CHOICES
    val close = { menu = TemplateMenu.CLOSED }
    if (templates.many) {
        if (choosing) ChoiceSheet("Выбрать шаблон", templates.choices, close, chosen = templates.selectedId) { select(it) }
        return
    }
    InstrumentMenu(choosing, close) {
        templates.choices.forEach { (id, label) ->
            InstrumentMenuItem(
                text = { Text(label) },
                trailingIcon = { if (id == templates.selectedId) Text("✓") },
                onClick = { select(id) },
            )
        }
        HorizontalDivider()
        InstrumentMenuItem(text = { Text("Создать копию…") }, onClick = { openDialog(TemplateDialog.CREATE) })
        if (compact) {
            InstrumentMenuItem(text = { Text("Действия с шаблонами…") }, onClick = { menu = TemplateMenu.ACTIONS })
        }
    }
}

@Composable
private fun TemplateEditor.TemplateActions(compact: Boolean) {
    if (!compact || templates.many) {
        val size = if (compact) 36.dp else 48.dp
        InstrumentAuxKey(
            { menu = TemplateMenu.ACTIONS },
            enabled = available,
            modifier = Modifier.heightIn(min = size).widthIn(min = size)
                .semantics { contentDescription = "Действия с шаблонами" }.testTag("expert_template_actions"),
        ) { KeyIcon(KeyGlyph.MoreHorizontal) }
    }
    if (request != null || menu == TemplateMenu.CHOICES) return
    val removable = templates.removable
    val close = { menu = TemplateMenu.CLOSED }
    val pickRemoval = menu == TemplateMenu.REMOVE
    if (pickRemoval && removable.size > 6) {
        ChoiceSheet("Какой шаблон удалить?", removable, close) { openDialog(TemplateDialog.DELETE, it) }
    } else {
        InstrumentMenu(menu == TemplateMenu.ACTIONS || pickRemoval, close) {
            if (pickRemoval) {
                removable.forEach { (id, label) ->
                    InstrumentMenuItem(text = { Text(label) }, onClick = { openDialog(TemplateDialog.DELETE, id) })
                }
            } else {
                InstrumentMenuItem(text = { Text("Создать копию…") }, onClick = { openDialog(TemplateDialog.CREATE) })
                InstrumentMenuItem(text = { Text("Переименовать…") }, onClick = { openDialog(TemplateDialog.RENAME) })
                InstrumentMenuItem(
                    text = { Text("Удалить другой шаблон…") },
                    enabled = removable.isNotEmpty(), onClick = { menu = TemplateMenu.REMOVE }
                )
            }
        }
    }
}

@Composable
private fun TemplateEditor.TemplateConfirmation(shown: TemplateRequest) {
    val editing = shown.dialog
    val displayedName = name
    val targetName = templates.choices.firstOrNull { it.first == shown.id }?.second ?: return
    val renaming = editing == TemplateDialog.RENAME
    val changed = if (renaming) name.trim() != targetName else name.isNotBlank()
    val issue = shown.issue(name, templates)
    val close = rememberExpertDismiss(editing != TemplateDialog.DELETE && changed, busy) {
        if (!busy && request === shown) closeDialog()
    }
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(editing.title) },
        scroll = rememberScrollState(), text = {
            TemplateDescription(editing, targetName, issue)
        },
        confirmButton = {
            InstrumentCommand(
                {
                    if (request === shown && name == displayedName) {
                        submit(shown.action(displayedName))
                    }
                }, modifier = Modifier.testTag("expert_template_submit"),
                enabled = available &&
                    (
                        editing == TemplateDialog.DELETE ||
                            (changed && name.isNotBlank() && issue == null)
                        )
            ) {
                Text(if (busy) "Сохраняем…" else editing.actionLabel)
            }
        },
        dismissButton = {
            InstrumentAuxKey(close, enabled = !busy) { Text("Отмена") }
        },
    )
}

@Composable
private fun TemplateEditor.TemplateDescription(editing: TemplateDialog, targetName: String, issue: String?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (editing) {
            TemplateDialog.CREATE -> Text("Скопируются сохранённая схема и черновик «$targetName».")
            TemplateDialog.RENAME -> Unit
            TemplateDialog.DELETE -> Text("Будут удалены сохранённая схема и черновик «$targetName». Это действие нельзя отменить.")
        }
        if (editing != TemplateDialog.DELETE) {
            InstrumentField(
                name,
                ::editName,
                modifier = Modifier.fillMaxWidth().testTag("expert_template_name"),
                input = FieldInput(enabled = !busy, singleLine = true),
                content = FieldContent(label = { Text("Название шаблона") }),
            )
        }
        (issue ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
