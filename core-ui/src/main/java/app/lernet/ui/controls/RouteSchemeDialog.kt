package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class SchemeTransfer(private val scope: CoroutineScope) {
    var pending by mutableStateOf<SchemeComparison?>(null)
        private set
    var choose by mutableStateOf(false)
    var search by mutableStateOf("")
    var working by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    val heading: String
        get() = when {
            pending != null -> "Заменить схему?"
            choose -> "Скопировать с…"
            else -> "Перенос схемы"
        }

    fun back(close: () -> Unit) {
        message = null
        when {
            pending != null -> pending = null
            choose -> choose = false
            else -> close()
        }
    }

    fun runAction(work: suspend () -> Unit) {
        if (working) return
        message = null
        working = true
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = (error as? InvalidScheme)?.issue?.label
                    ?: "Не удалось перенести схему. Проверьте источник и повторите попытку."
            } finally {
                working = false
            }
        }
    }

    suspend fun preview(expert: Boolean, document: RouteScheme, read: suspend () -> RouteScheme) {
        if (document.expert != expert) {
            message = if (expert) SchemeIssue.EXPERT.label else SchemeIssue.VPN.label
            return
        }
        val before = read()
        pending = withContext(Dispatchers.Default) { compareSchemes(before, document) }
    }

    fun confirm(
        current: SchemeComparison,
        read: suspend () -> RouteScheme,
        apply: suspend (RouteScheme) -> Unit,
        close: () -> Unit,
    ) {
        runAction {
            // The destination may have been edited while the comparison was on screen.
            if (read() != current.before) {
                message = SchemeIssue.CHANGED.label
                pending = null
            } else {
                apply(current.after)
                close()
            }
        }
    }
}

@Composable
fun <T> RouteSchemeDialog(
    target: SchemeTarget<T>,
    read: suspend (T) -> RouteScheme,
    apply: suspend (RouteScheme) -> Unit,
    close: () -> Unit,
    filePicker: @Composable ((RouteScheme?, String?) -> Unit) -> SchemeFiles
) = key(target.owner) {
    val scope = rememberCoroutineScope()
    val latestRead by rememberUpdatedState(read)
    val latestApply by rememberUpdatedState(apply)
    val transfer = remember(scope) { SchemeTransfer(scope) }
    val readTarget = suspend { latestRead(target.owner) }
    val files = filePicker { document, result ->
        transfer.message = result
        if (document != null) transfer.runAction { transfer.preview(target.expert, document, readTarget) }
    }
    val busy = transfer.working || files.busy
    val current = transfer.pending
    fun back() {
        if (!busy) transfer.back(close)
    }
    val list = rememberLazyListState()
    LaunchedEffect(transfer.search) { list.scrollToItem(0) }
    val choices = remember(target.sources, target.owner) { target.sources.filterNot { it.first == target.owner } }
    InstrumentDialog(
        onDismissRequest = ::back, title = { Text(transfer.heading) }, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val message = transfer.message
                if (busy || message != null) {
                    Text(
                        message ?: "Обрабатываем схему…", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                when {
                    current != null -> SchemePreview(target.title, current, transfer.choose)
                    transfer.choose -> SchemeChoices(target, choices, transfer, list, busy) { id ->
                        transfer.runAction { transfer.preview(target.expert, latestRead(id), readTarget) }
                    }
                    else -> SchemeActions(target, transfer, files, choices.isNotEmpty(), busy) {
                        transfer.runAction { files.save(readTarget()) }
                    }
                }
            }
        },
        confirmButton = {
            if (current != null) {
                InstrumentCommand(
                    { transfer.confirm(current, readTarget, { latestApply(it) }, close) },
                    Modifier.testTag("scheme_apply"), enabled = !busy,
                ) { Text("В черновик") }
            } else {
                InstrumentAuxKey(::back, Modifier.testTag("scheme_back"), enabled = !busy) {
                    Text(if (transfer.choose) "Назад" else "Закрыть")
                }
            }
        },
        dismissButton = current?.let {
            { InstrumentAuxKey(::back, Modifier.testTag("scheme_cancel"), enabled = !busy) { Text("Отмена") } }
        }
    )
}

@Composable
private fun ColumnScope.SchemePreview(title: String, current: SchemeComparison, choose: Boolean) {
    DialogList(
        Modifier.fillMaxWidth().weight(1f, fill = false)
            .testTag("scheme_comparison"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text("Куда", style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
            Text(title, style = MaterialTheme.typography.titleMedium, color = LightGuide.accent)
        }
        item {
            Text("Откуда", style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
            Text(current.after.title, style = MaterialTheme.typography.titleMedium)
        }
        item {
            InstrumentPlate {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Text(
                            if (choose) "Сейчас → В копии" else "Сейчас → В файле",
                            style = MaterialTheme.typography.labelMedium, color = LightGuide.muted
                        )
                    }
                    current.rows.forEach { (label, old, new) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text("$old → $new", color = if (old == new) LightGuide.muted else LightGuide.accent)
                        }
                    }
                }
            }
        }
        if (current.after.count == 0) {
            item {
                Text("В источнике нет правил. Правила из черновика будут удалены.", color = LightGuide.warning)
            }
        }
        item {
            Text(
                "Черновик получит правила, каналы и расположение узлов из источника. Текущее подключение сохранится.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun <T> ColumnScope.SchemeChoices(
    target: SchemeTarget<T>,
    choices: List<Pair<T, String>>,
    transfer: SchemeTransfer,
    list: LazyListState,
    busy: Boolean,
    choose: (T) -> Unit,
) {
    val search = transfer.search
    InstrumentSearch(
        search, { transfer.search = it }, if (target.expert) "Схема, папка или кассета" else "Папка или кассета",
        Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("scheme_search")
    )
    val matches = remember(choices, search) { choices.filter { it.second.contains(search.trim(), true) } }
    DialogList(Modifier.fillMaxWidth().weight(1f, fill = false), state = list) {
        items(matches) { (id, name) ->
            InstrumentJackRow(name, "", "", { choose(id) }, enabled = !busy)
        }
        if (matches.isEmpty()) item { Text("Совпадений нет", Modifier.padding(8.dp)) }
    }
}

@Composable
private fun ColumnScope.SchemeActions(
    target: SchemeTarget<*>,
    transfer: SchemeTransfer,
    files: SchemeFiles,
    canCopy: Boolean,
    busy: Boolean,
    export: () -> Unit,
) {
    DialogList(
        Modifier.fillMaxWidth().weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Text(
                target.title, style = MaterialTheme.typography.titleMedium, color = LightGuide.accent,
                maxLines = 3, overflow = TextOverflow.Ellipsis
            )
        }
        item {
            InstrumentJackRow(
                "Выгрузить схему", "В файле будут адреса и приложения из правил", "JSON",
                export, Modifier.testTag("scheme-export"), enabled = !busy
            )
        }
        item {
            InstrumentJackRow(
                "Загрузить схему", "Выбрать файл LerNET", "JSON",
                {
                    transfer.message = null
                    files.open()
                }, Modifier.testTag("scheme-import"), enabled = !busy
            )
        }
        item {
            InstrumentJackRow(
                "Скопировать с…",
                when {
                    !canCopy -> "Других схем в библиотеке пока нет"
                    target.expert -> "Из другой схемы «Эксперта»"
                    else -> "Из другой папки или кассеты"
                },
                "", {
                    transfer.choose = true
                    transfer.message = null
                }, Modifier.testTag("scheme-copy"),
                enabled = canCopy && !busy
            )
        }
    }
}
