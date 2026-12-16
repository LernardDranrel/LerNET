package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePatterns
import java.net.IDN

/** Always retain the ASCII spelling next to a decoded international name. */
private fun readableDomain(value: String): String {
    if (!value.contains("xn--", true)) return value
    val host = value.removePrefix("*.")
    val decoded = runCatching { IDN.toUnicode(host) }.getOrNull() ?: return value
    if (decoded.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return value
    return (if (value.startsWith("*.")) "*." else "") + decoded
}

private fun displayDomain(value: String): String {
    val decoded = readableDomain(value)
    return if (decoded == value) value else "$decoded\n$value"
}

@Composable
fun RoutePatternEditor(block: ConditionBlock, change: (ConditionBlock) -> Unit) {
    val kind = block.kind
    val (title, add) = when (kind) {
        ConditionKind.DOMAIN -> "Домены" to "Добавить домен"
        ConditionKind.APP -> "Пакеты Android" to "Ввести имя пакета"
        ConditionKind.PROCESS -> "Процессы Windows" to "Указать программу вручную"
        else -> error("Expected a text condition")
    }
    var editing by rememberSaveable(block) { mutableStateOf<Int?>(null) }
    RouteValueShelf(
        block.values, title, { editing = it },
        { i -> change(block.copy(values = block.values.filterIndexed { index, _ -> i != index })) }, tag = "pattern",
        label = { if (kind == ConditionKind.DOMAIN) displayDomain(it) else it }
    )
    InstrumentKey({ editing = -1 }, Modifier.fillMaxWidth().testTag("pattern_add")) {
        KeyIcon(KeyGlyph.Add)
        Text(add, Modifier.weight(1f, fill = false))
    }
    editing?.let { index ->
        val original = remember { block }
        if (original != block || index >= block.values.size) {
            // A card can be replaced while a dialog is open. Never write into a different list.
            LaunchedEffect(Unit) { editing = null }
        } else {
            PatternInput(block, index, { editing = null }) { additions ->
                val next = if (index < 0) {
                    block.values + additions
                } else {
                    block.values.toMutableList().apply {
                        set(index, additions.single())
                    }
                }
                editing = null
                change(block.withReviewedPatterns(next))
            }
        }
    }
}

private data class PatternProposal(val input: String, val exclude: Boolean, val suffix: Boolean, val exactFile: Boolean)

private class PatternEdit(initial: String, kind: ConditionKind) {
    val domain = kind == ConditionKind.DOMAIN
    val app = kind == ConditionKind.APP
    val process = kind == ConditionKind.PROCESS
    private val body = PatternSign.body(initial)

    // An unaccepted paste may contain a private link. Never copy it to the saved-state bundle.
    var raw by mutableStateOf(if (domain) body.removePrefix("*").removePrefix(".") else body)
    var exclude by mutableStateOf(PatternSign.negated(initial))
    var suffix by mutableStateOf(domain && body.startsWith('*'))
    var exactFile by mutableStateOf(process && RoutePatterns.processPath(body))

    fun proposal() = PatternProposal(raw, exclude, suffix, exactFile)

    fun edit(text: String) {
        val single = text.none { it == '\n' || it == '\r' || it == ',' }
        var value = text
        if (single && value.startsWith('!') && !value.startsWith("!!")) {
            exclude = true
            value = value.drop(1)
        }
        if (single && domain && value.startsWith("*.")) {
            suffix = true
            value = value.drop(2)
        }
        raw = value
    }

    fun issue(preview: RoutePatterns.Review, host: String?): String? {
        val first = preview.additions.firstOrNull()
        return when (preview.problem) {
            RoutePatterns.Problem.MALFORMED -> malformed(host)
            RoutePatterns.Problem.TOO_MANY -> "Для замены оставьте одно значение. Список можно добавить отдельно."
            RoutePatterns.Problem.CONFLICT -> "Для этого значения уже задано обратное условие. Измените его в списке."
            RoutePatterns.Problem.EMPTY -> null
            null -> if (first == null) "Все эти значения уже есть в списке" else null
        }?.let { if (preview.line > 0 && raw.contains('\n')) "Строка ${preview.line}. $it" else it }
    }

    private fun malformed(host: String?) = when {
        host != null -> "В ссылке есть лишние данные. Для правила нужен только домен."
        domain -> "Введите домен без пути и порта. Маска *. подходит только в начале."
        app -> "Укажите имя пакета целиком, например org.example.app"
        exactFile -> "Укажите полный путь к файлу Windows без маски."
        RoutePatterns.processPath(raw.trim()) -> "Вы вставили путь. Для совпадения только с этим файлом выберите «Путь»."
        else -> "Укажите имя процесса без пути и маски, например My App.exe"
    }

    fun label(adding: Boolean) = when {
        !adding -> "Новое значение"
        domain -> "Домен или список по строкам"
        app -> "По одному пакету на строку"
        exactFile -> "По одному пути на строку"
        else -> "По одному имени на строку"
    }

    fun placeholder() = when {
        domain -> "example.org"
        app -> "org.example.app"
        exactFile -> "C:\\Apps\\My App.exe"
        else -> "My App.exe"
    }

    fun example() = when {
        domain && suffix -> "Сработает и для example.org, и для mail.example.org."
        domain -> "Например, для example.org без его поддоменов."
        app -> "Имя пакета можно узнать в свойствах приложения."
        exactFile -> "Например, C:\\Apps\\My App.exe"
        else -> "Название файла с расширением. Пробелы внутри имени сохраняются."
    }
}

@Composable
private fun PatternInput(block: ConditionBlock, index: Int, dismiss: () -> Unit, commit: (List<String>) -> Unit) {
    val adding = index < 0
    val initial = block.values.getOrNull(index).orEmpty()
    val edit = remember { PatternEdit(initial, block.kind) }
    val decision = rememberDialogDecision(block to index)
    val cancel = decision.once(dismiss)
    val shown = edit.proposal()
    val host = remember(shown.input) { if (edit.domain) RoutePatterns.suggestedHost(shown.input) else null }
    val preview = remember(block, index, shown) {
        RoutePatterns.review(block, shown.input, index, shown.exclude, shown.suffix, shown.exactFile)
    }
    val issue = edit.issue(preview, host)
    fun accept() {
        if (preview.ready && shown == edit.proposal() && decision.close()) commit(preview.additions)
    }
    InstrumentDialog(
        cancel, title = {
            Text(
                when {
                    edit.domain -> "Домен"
                    edit.app -> "Имя пакета"
                    else -> "Программа Windows"
                }
            )
        }, text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                PatternField(edit, adding, issue, ::accept)
                if (host != null) {
                    key(shown) {
                        InstrumentAuxKey({
                            if (shown == edit.proposal()) edit.raw = host
                        }, Modifier.fillMaxWidth().testTag("pattern_host")) {
                            Text("Взять только " + displayDomain(host))
                        }
                    }
                }
                PatternOptions(edit)
                PatternSummary(edit, preview)
                ExclusionNote(adding, block, preview)
            }
        }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("pattern_cancel")) { Text("Отмена") } },
        confirmButton = {
            key(shown) {
                InstrumentCommand(::accept, Modifier.testTag("pattern_apply"), enabled = preview.ready) {
                    Text(if (adding) "Добавить" else "Готово")
                }
            }
        }
    )
}

@Composable
private fun PatternField(edit: PatternEdit, adding: Boolean, issue: String?, accept: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    InstrumentField(
        edit.raw,
        edit::edit,
        Modifier.fillMaxWidth().testTag("pattern_input").focusRequester(focus).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.isCtrlPressed && it.key in listOf(Key.Enter, Key.NumPadEnter)) {
                accept()
                true
            } else {
                false
            }
        },
        input = FieldInput(
            keyboardOptions = KeyboardOptions(
                keyboardType = if (edit.domain) KeyboardType.Uri else KeyboardType.Text,
                autoCorrectEnabled = false
            ),
            maxLines = 5,
            minLines = if (adding) 2 else 1,
        ),
        content = FieldContent(
            label = { Text(edit.label(adding)) },
            placeholder = { Text(edit.placeholder()) },
        ),
        feedback = FieldFeedback(isError = issue != null, validationMessage = issue),
    )
    if (issue != null) {
        Text(
            issue, style = MaterialTheme.typography.bodySmall, color = LightGuide.problem,
            modifier = Modifier.testTag("pattern_issue").semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

@Composable
private fun PatternOptions(edit: PatternEdit) {
    if (edit.domain) {
        InstrumentTabs(
            listOf(false, true),
            edit.suffix,
            { if (it) "С поддоменами" else "Точное имя" },
            { edit.suffix = it },
            options = TabOptions(tag = { "pattern_suffix_" + it }),
        )
    }
    if (edit.process) {
        InstrumentTabs(
            listOf(false, true),
            edit.exactFile,
            { if (it) "Путь" else "Имя файла" },
            { edit.exactFile = it },
            options = TabOptions(tag = { "pattern_path_" + it }),
        )
        Text(
            if (edit.exactFile) {
                "Сработает только для этого пути. Учитывается регистр букв."
            } else {
                "Папка не учитывается. Подойдут все файлы с таким же именем и регистром букв."
            },
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    InstrumentTabs(
        listOf(false, true),
        edit.exclude,
        { if (it) "Кроме" else "Совпадает" },
        { edit.exclude = it },
        options = TabOptions(tag = { "pattern_except_" + it }),
    )
}

@Composable
private fun PatternSummary(edit: PatternEdit, preview: RoutePatterns.Review) {
    val domain = edit.domain
    val first = preview.additions.firstOrNull()
    val multiple = preview.additions.size > 1 || preview.duplicates > 0
    val summary = when {
        first == null -> edit.example()
        multiple -> listOfNotNull(
            "Новых значений · ${preview.additions.size}",
            if (preview.duplicates > 0) "Повторов · ${preview.duplicates}" else null
        ).joinToString("   ")
        else -> {
            val value = PatternSign.body(first)
            (if (PatternSign.negated(first)) "Кроме " else "") + when {
                domain && value.startsWith("*.") -> value.drop(2) + " и всех поддоменов"
                else -> value
            }
        }
    }
    Text(
        summary, Modifier.testTag("pattern_summary"), color = if (first == null) LightGuide.muted else LightGuide.phosphor,
        style = MaterialTheme.typography.bodySmall
    )
    if (domain && !multiple && first != null) {
        val ascii = PatternSign.body(first)
        val human = readableDomain(ascii)
        if (human != ascii) {
            Text(
                human, Modifier.testTag("pattern_idn"),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ExclusionNote(adding: Boolean, block: ConditionBlock, preview: RoutePatterns.Review) {
    val hasExclusions = preview.additions.any(PatternSign::negated) || block.values.any(PatternSign::negated)
    if (adding && preview.ready && block.values.size + preview.additions.size > 1 && hasExclusions) {
        Text(
            "Внутри одного блока достаточно любого совпадения. Для одновременных исключений нужны отдельные блоки с «И».",
            color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
        )
    }
}
