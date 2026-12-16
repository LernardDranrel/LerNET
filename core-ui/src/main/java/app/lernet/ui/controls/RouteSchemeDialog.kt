package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import app.lernet.config.transfer.TransferCodec
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SchemeFiles(val open: () -> Unit, val save: (RouteScheme) -> Unit, val busy: Boolean = false)

fun Throwable.schemeFileError(writing: Boolean): String = when {
    this is InvalidScheme -> issue.label
    writing -> "Не удалось записать схему. Проверьте место и доступ к файлу."
    else -> "Не удалось прочитать схему. Проверьте файл и доступ к нему."
}

private data class Summary(
    val rules: Int,
    val channels: Int,
    val disabled: Int,
    val detached: Int,
    val direct: Int,
    val redirects: Int,
    val protected: Int,
    val pins: Int,
)

private fun RouteScheme.summary(): Summary {
    val items = rules.orEmpty()
    val nodes = tree?.nodes.orEmpty()
    val named = (items.map { it.pipeName } + layout.keys.filter { it.startsWith("pipe:") }.map { it.removePrefix("pipe:") })
        .filter(String::isNotBlank).distinct()
    return Summary(
        count, if (expert) channels.size else named.size,
        items.count { !it.enabled } + nodes.count { !it.enabled },
        items.count { it.parentId == TransferCodec.ORPHAN_PARENT } + nodes.count { it.detached },
        items.count { it.action.equals("direct", true) } + nodes.count { it.target == PolicyTarget.Direct },
        nodes.count { it.redirect != null }, nodes.count { it.protected },
        tree?.positions?.size ?: layout.keys.count { it.startsWith("pin:") }
    )
}

private data class Comparison(val before: RouteScheme, val after: RouteScheme, val rows: List<Triple<String, Int, Int>>)

private fun comparison(before: RouteScheme, after: RouteScheme): Comparison {
    val a = before.summary()
    val b = after.summary()
    return Comparison(
        before, after,
        buildList {
            fun row(label: String, old: Int, new: Int, always: Boolean = false) {
                if (always || old != 0 || new != 0) add(Triple(label, old, new))
            }
            row("Правила", a.rules, b.rules, always = true)
            row("Каналы", a.channels, b.channels)
            row("Правила «Напрямую»", a.direct, b.direct)
            row("С защитой", a.protected, b.protected)
            row("Переадресации", a.redirects, b.redirects)
            row("Выключены", a.disabled, b.disabled)
            row("Отсоединённые ветки", a.detached, b.detached)
            row("Закреплённые узлы", a.pins, b.pins)
        }
    )
}

@Composable
fun <T> RouteSchemeDialog(
    owner: T,
    title: String,
    sources: List<Pair<T, String>>,
    expert: Boolean,
    read: suspend (T) -> RouteScheme,
    apply: suspend (RouteScheme) -> Unit,
    close: () -> Unit,
    filePicker: @Composable ((RouteScheme?, String?) -> Unit) -> SchemeFiles
) = key(owner) {
    val scope = rememberCoroutineScope()
    val latestRead by rememberUpdatedState(read)
    val latestApply by rememberUpdatedState(apply)
    var pending by remember { mutableStateOf<Comparison?>(null) }
    var choose by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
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
    suspend fun preview(document: RouteScheme) {
        if (document.expert != expert) {
            message = if (expert) SchemeIssue.EXPERT.label else SchemeIssue.VPN.label
            return
        }
        val before = latestRead(owner)
        pending = withContext(Dispatchers.Default) { comparison(before, document) }
    }
    val files = filePicker { document, result ->
        message = result
        if (document != null) runAction { preview(document) }
    }
    val busy = working || files.busy
    val current = pending
    fun back() {
        if (busy) return
        message = null
        when {
            current != null -> pending = null
            choose -> choose = false
            else -> close()
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(search) { list.scrollToItem(0) }
    val choices = remember(sources, owner) { sources.filterNot { it.first == owner } }
    InstrumentDialog(
        onDismissRequest = ::back, title = {
            Text(
                when {
                    current != null -> "Заменить схему?"
                    choose -> "Скопировать с…"
                    else -> "Перенос схемы"
                }
            )
        }, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy || message != null) {
                    Text(
                        message ?: "Обрабатываем схему…", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                when {
                    current != null -> DialogList(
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
                                            "Сейчас → В файле".takeIf { !choose } ?: "Сейчас → В копии",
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
                    choose -> {
                        InstrumentSearch(
                            search, { search = it }, if (expert) "Схема, папка или кассета" else "Папка или кассета",
                            Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("scheme_search")
                        )
                        val matches = remember(choices, search) { choices.filter { it.second.contains(search.trim(), true) } }
                        DialogList(Modifier.fillMaxWidth().weight(1f, fill = false), state = list) {
                            items(matches) { (id, name) ->
                                InstrumentJackRow(name, "", "", { runAction { preview(latestRead(id)) } }, enabled = !busy)
                            }
                            if (matches.isEmpty()) item { Text("Совпадений нет", Modifier.padding(8.dp)) }
                        }
                    }
                    else -> DialogList(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item {
                            Text(
                                title, style = MaterialTheme.typography.titleMedium, color = LightGuide.accent,
                                maxLines = 3, overflow = TextOverflow.Ellipsis
                            )
                        }
                        item {
                            InstrumentJackRow(
                                "Выгрузить схему", "В файле будут адреса и приложения из правил", "JSON",
                                { runAction { files.save(latestRead(owner)) } }, Modifier.testTag("scheme-export"), enabled = !busy
                            )
                        }
                        item {
                            InstrumentJackRow(
                                "Загрузить схему", "Выбрать файл LerNET", "JSON",
                                {
                                    message = null
                                    files.open()
                                }, Modifier.testTag("scheme-import"), enabled = !busy
                            )
                        }
                        item {
                            InstrumentJackRow(
                                "Скопировать с…",
                                when {
                                    choices.isEmpty() -> "Других схем в библиотеке пока нет"
                                    expert -> "Из другой схемы «Эксперта»"
                                    else -> "Из другой папки или кассеты"
                                },
                                "", {
                                    choose = true
                                    message = null
                                }, Modifier.testTag("scheme-copy"),
                                enabled = choices.isNotEmpty() && !busy
                            )
                        }
                    }
                }
            }
        }, confirmButton = {
            if (current != null) {
                InstrumentCommand({
                    runAction {
                        if (latestRead(owner) != current.before) {
                            message = SchemeIssue.CHANGED.label
                            pending = null
                            return@runAction
                        }
                        latestApply(current.after)
                        close()
                    }
                }, Modifier.testTag("scheme_apply"), enabled = !busy) { Text("В черновик") }
            } else {
                InstrumentAuxKey(::back, Modifier.testTag("scheme_back"), enabled = !busy) {
                    Text(if (choose) "Назад" else "Закрыть")
                }
            }
        },
        dismissButton = if (current == null) {
            null
        } else {
            (
                {
                    InstrumentAuxKey(::back, Modifier.testTag("scheme_cancel"), enabled = !busy) { Text("Отмена") }
                }
                )
        }
    )
}
