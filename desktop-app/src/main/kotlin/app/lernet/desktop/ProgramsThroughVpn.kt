package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.SettingsWords
import app.lernet.routing.RoutePatterns
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldFeedback
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ToggleLayout

private enum class BypassAction { CATALOGUE, NAME, RESET }

/** A simple VPN exception applies to every process with exactly this file name. */
@Composable
internal fun ProgramsThroughVpn(
    bypass: List<String>,
    proxyDefault: Boolean,
    commit: (Collection<String>, List<String>) -> Boolean,
    modifier: Modifier = Modifier,
    footer: @Composable () -> Unit = {},
) {
    val source = LocalProgramSource.current
    val queryState = rememberSaveable { mutableStateOf("") }
    val exceptionState = rememberSaveable { mutableStateOf(false) }
    val filter = remember { ProgramFilter(queryState, exceptionState) }
    val query = filter.query
    val onlyExceptions = filter.onlyExceptions
    val listing = rememberProgramListing(source, filter.reload, includeInstalled = false)
    val running = remember(listing.running) { listing.running.map(WindowsAppEntry::processName).distinct() }
    var retained by remember(onlyExceptions) { mutableStateOf(emptySet<String>()) }
    var beforeEdit by remember { mutableStateOf<Set<String>?>(null) }
    var panel by remember(bypass) { mutableStateOf<BypassAction?>(null) }
    val selected = remember(bypass) { bypass.toSet() }
    val priority = beforeEdit ?: selected
    fun save(next: Collection<String>) {
        val edited = next.toSet()
        if (edited == selected || commit(next, bypass)) {
            if (edited != selected && beforeEdit == null) beforeEdit = selected
            if (panel == null) {
                retained += selected - edited
            } else {
                retained = emptySet()
                if (next.isEmpty()) filter.onlyExceptions = false
            }
            panel = null
        }
    }
    // Changing a checkmark must not move another program under the pointer.
    val names = remember(running, selected, retained, priority, query, onlyExceptions) {
        val review = selected + retained
        val known = if (onlyExceptions) review else review + running
        known.filter { it.contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareBy<String> { it !in priority }.thenBy { it.lowercase() }.thenBy { it })
    }
    val variants = remember(running) { running.groupBy { it.lowercase() } }
    val statusWidth = rememberStatusWidth()
    LazyColumn(modifier.fillMaxWidth().testTag("programs_surface"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item("controls") {
            filter.Controls(selected, priority != selected, proxyDefault, listing.pending == null) { panel = it }
        }
        item("status") {
            ProgramListStatus(listing, names.size, query, onlyExceptions)
        }
        items(names, key = { "program_$it" }) { name ->
            ProgramToggle(name, selected, variants, statusWidth, ::save)
        }
        item("effects") { footer() }
    }
    ProgramActionDialog(panel, bypass, selected, running, { panel = null }, ::save)
}

private class ProgramFilter(queryState: MutableState<String>, exceptionState: MutableState<Boolean>) {
    var query by queryState
    var onlyExceptions by exceptionState
    var reload by mutableIntStateOf(0)
}

@Composable
private fun ProgramFilter.Controls(
    selected: Set<String>,
    changed: Boolean,
    proxyDefault: Boolean,
    canRefresh: Boolean,
    open: (BypassAction) -> Unit,
) {
    InstrumentPlate(fasteners = true) {
        Text(SettingsWords.APPS_HELP, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        Text(
            "Имя файла должно совпасть до буквы. Исключение действует во всех папках. DNS остаётся в LerNET.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
        if (proxyDefault) {
            Text(
                "Для локального прокси список не действует.", color = LightGuide.accent,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            SettingsWords.APPS_RECONNECT,
            color = if (changed) LightGuide.phosphor else LightGuide.muted,
            style = MaterialTheme.typography.bodySmall,
        )
        InstrumentActions(
            listOf(
                InstrumentAction("Выбрать программы", { open(BypassAction.CATALOGUE) }, tag = "programs_choose", primary = true),
                InstrumentAction("По имени файла", { open(BypassAction.NAME) }, tag = "programs_name"),
                InstrumentAction("Обновить список", { reload++ }, canRefresh, "programs_refresh"),
            )
        )
        InstrumentSearch(
            query, { query = it }, "Имя файла", Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("programs_search")
        )
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            InstrumentChoice(
                onlyExceptions, { onlyExceptions = !onlyExceptions },
                { Text("Исключения · ${selected.size}") },
                Modifier.weight(1f).fillMaxHeight().testTag("programs_exceptions"),
                enabled = onlyExceptions || selected.isNotEmpty()
            )
            InstrumentAuxKey(
                { open(BypassAction.RESET) },
                Modifier.weight(1f).fillMaxHeight().testTag("programs_reset"),
                enabled = selected.isNotEmpty()
            ) { Text(SettingsWords.APPS_ALL_ON) }
        }
    }
}

@Composable
private fun rememberStatusWidth(): Dp {
    // Reserve the same trailing column in both states. Otherwise the file name may gain or lose a line.
    val statusText = MaterialTheme.typography.bodySmall
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(statusText, density, measurer) {
        val width = listOf("по правилам", "напрямую", "не действует").maxOf { measurer.measure(it, statusText).size.width }
        with(density) { width.toDp() }
    }
}

@Composable
private fun ProgramToggle(
    name: String,
    selected: Set<String>,
    variants: Map<String, List<String>>,
    statusWidth: Dp,
    save: (Collection<String>) -> Unit,
) {
    val through = name !in selected
    val invalid = !RoutePatterns.processFileName(name)
    val spelling = variants[name.lowercase()].orEmpty()
    val mismatch = spelling.isNotEmpty() && name !in spelling
    InstrumentToggleRow(
        through,
        { useTunnel ->
            save(if (useTunnel) selected - name else selected + name)
        },
        Modifier.fillMaxWidth().testTag("program_$name"),
        enabled = !through || !invalid,
        role = Role.Checkbox,
        layout = ToggleLayout(padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)),
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink)
            if (invalid) {
                Text(
                    "Имя не подходит. Удалите исключение и выберите программу заново.",
                    color = LightGuide.problem, style = MaterialTheme.typography.bodySmall
                )
            } else if (mismatch) {
                Text(
                    "Запущена «${spelling.first()}». Регистр отличается.",
                    color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Text(
            when {
                invalid -> "не действует"
                through -> "по правилам"
                else -> "напрямую"
            },
            Modifier.width(statusWidth), color = if (through) LightGuide.muted else LightGuide.accent,
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End
        )
    }
}

@Composable
private fun ProgramActionDialog(
    panel: BypassAction?,
    bypass: List<String>,
    selected: Set<String>,
    running: List<String>,
    close: () -> Unit,
    save: (Collection<String>) -> Unit,
) {
    when (panel) {
        BypassAction.CATALOGUE -> WindowsProgramPicker(bypass, defaultPath = false, close, bypass = true, apply = { save(it) })
        BypassAction.NAME -> ProgramNameDialog(selected, running, close) { save(selected + it) }
        BypassAction.RESET -> InstrumentDialog(
            close, title = { Text("Вернуть все программы в VPN?") },
            scroll = rememberScrollState(),
            text = { Text("Снимем все исключения, включая скрытые поиском. Всего · ${selected.size}.") },
            confirmButton = {
                InstrumentCommand({ save(emptyList()) }, Modifier.testTag("programs_reset_confirm")) {
                    Text("Вернуть все")
                }
            },
            dismissButton = { InstrumentAuxKey(close, Modifier.testTag("programs_reset_cancel")) { Text("Отмена") } }
        )
        null -> Unit
    }
}

@Composable
private fun ProgramListStatus(listing: ProgramListing, visibleCount: Int, query: String, onlyExceptions: Boolean) {
    val settled = programSummary(visibleCount, query, onlyExceptions)
    val reading = "Сверяем список программ…"
    val failed = if (listing.running.isEmpty()) "Список запущенных недоступен." else "Не удалось обновить. Показан прошлый список."
    val busy = listing.pending != null
    val warning = listing.runningFailed && !busy
    val caption = when {
        busy -> reading
        warning -> failed
        else -> settled
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = MaterialTheme.typography.bodySmall
        val measurer = rememberTextMeasurer()
        val width = constraints.maxWidth
        // At large type sizes a longer failure notice must not push another switch under the pointer.
        val lines = remember(measurer, style, width, settled, failed, visibleCount) {
            if (visibleCount == 0) {
                1
            } else {
                listOf(settled, reading, failed).maxOf {
                    measurer.measure(it, style, constraints = Constraints(maxWidth = width)).lineCount
                }
            }
        }
        Text(
            caption,
            Modifier.testTag(if (warning) "programs_unavailable" else "programs_status"),
            color = if (warning) LightGuide.warning else LightGuide.muted,
            minLines = lines,
            style = style,
        )
    }
}

private fun programSummary(visibleCount: Int, query: String, onlyExceptions: Boolean): String = when {
    onlyExceptions && visibleCount == 0 && query.isNotBlank() ->
        "В исключениях нет совпадений. Снимите фильтр или измените запрос."
    onlyExceptions && visibleCount == 0 -> "Исключений нет. Снимите фильтр, чтобы увидеть все программы."
    onlyExceptions -> SettingsWords.APPS_REVIEW_HINT
    visibleCount == 0 && query.isNotBlank() -> "Нет совпадений. Попробуйте другое имя или выберите программу из списка."
    visibleCount == 0 -> "Не видно запущенных программ. Можно выбрать файл или указать его имя."
    query.isNotBlank() -> "Найдено · $visibleCount"
    else -> "Программы · $visibleCount"
}

@Composable
private fun ProgramNameDialog(
    selected: Set<String>,
    running: List<String>,
    close: () -> Unit,
    add: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val problem = when {
        name.isEmpty() -> null
        name in selected -> "Такое исключение уже есть"
        name.length > 255 -> "Имя слишком длинное. Максимум 255 знаков."
        !RoutePatterns.processFileName(name) -> "Введите имя файла без пути и шаблонов"
        else -> null
    }
    // A pasted path can be shortened only by explicit choice. Never access it.
    val path = name.removeSurrounding("\"")
    val suggestion = when {
        RoutePatterns.processPath(path) -> path.substringAfterLast('\\')
        else -> running.firstOrNull { it != name && it.equals(name, ignoreCase = true) }?.takeIf { name !in running }
    }?.takeIf { RoutePatterns.processFileName(it) }
    InstrumentDialog(close, title = { Text("В обход VPN") }, scroll = rememberScrollState(), text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentField(
                name,
                { name = it },
                Modifier.fillMaxWidth().testTag("programs_filename"),
                input = FieldInput(singleLine = true),
                content = FieldContent(
                    label = { Text("Имя файла с расширением") },
                    placeholder = { Text("Например, Game.exe") },
                ),
                feedback = FieldFeedback(isError = problem != null, validationMessage = problem),
            )
            if (problem != null) Text(problem, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
            if (suggestion != null) {
                InstrumentAuxKey(
                    { name = suggestion },
                    Modifier.fillMaxWidth().testTag("programs_use_name")
                ) { Text("Использовать «$suggestion»") }
            }
            Text(
                "При следующем подключении все копии с этим именем пойдут напрямую. Регистр букв важен.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }, confirmButton = {
        InstrumentCommand({ add(name) }, Modifier.testTag("programs_add"), enabled = name.isNotEmpty() && problem == null) {
            Text("Добавить")
        }
    }, dismissButton = { InstrumentAuxKey(close, Modifier.testTag("programs_cancel")) { Text("Отмена") } })
}
