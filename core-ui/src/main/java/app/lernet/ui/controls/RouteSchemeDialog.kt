package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.transfer.RouteScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class SchemeFiles(val open: () -> Unit, val save: (RouteScheme) -> Unit)

@Composable
fun <T> RouteSchemeDialog(owner: T, title: String, sources: List<Pair<T, String>>, expert: Boolean,
                          read: suspend (T) -> RouteScheme, apply: suspend (RouteScheme) -> Unit, close: () -> Unit,
                          filePicker: @Composable ((RouteScheme?, String?) -> Unit) -> SchemeFiles) {
    val scope = rememberCoroutineScope()
    var pending by remember(owner) { mutableStateOf<RouteScheme?>(null) }
    var choose by remember(owner) { mutableStateOf(false) }
    var search by remember(owner) { mutableStateOf("") }
    var busy by remember(owner) { mutableStateOf(false) }
    var message by remember(owner) { mutableStateOf<String?>(null) }
    fun preview(document: RouteScheme) {
        require(document.expert == expert) { if (expert) "Выберите схему режима Эксперт" else "Выберите схему режима VPN" }
        pending = document
        choose = false
    }
    val files = filePicker { document, result ->
        busy = false
        message = result
        if (document != null) runCatching { preview(document) }.onFailure { message = it.localizedMessage }
    }
    fun runAction(awaitPicker: Boolean = false, work: suspend () -> Unit) {
        if (busy) return
        message = null
        busy = true
        scope.launch {
            try {
                work()
                if (!awaitPicker) busy = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                message = e.localizedMessage ?: "Действие не завершилось"
                busy = false
            }
        }
    }
    val current = pending
    InstrumentDialog(onDismissRequest = { if (!busy) close() }, title = {
        Text(when { current != null -> "Заменить схему в черновике?"; choose -> "Скопировать схему с…"; else -> "Перенос схемы" })
    }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = LightGuide.accent)
            when {
                current != null -> Text("Источник «${current.title}» · правил: ${current.count}. После переноса можно проверить черновик и сохранить его.")
                choose -> {
                    InstrumentSearch(search, { search = it }, "Найти папку или конфиг", Modifier.fillMaxWidth())
                    val matches = sources.filter { it.first != owner && it.second.contains(search, ignoreCase = true) }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        items(matches) { (id, name) ->
                            InstrumentJackRow(name, "", "", { runAction { preview(read(id)) } })
                        }
                        if (matches.isEmpty()) item { Text("Подходящих источников нет", Modifier.padding(8.dp)) }
                    }
                }
                else -> LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { InstrumentJackRow("Выгрузить схему", "Правила и расположение узлов", "JSON",
                        { runAction(awaitPicker = true) { files.save(read(owner)) } }, Modifier.testTag("scheme-export"), enabled = !busy) }
                    item { InstrumentJackRow("Загрузить схему", "Выбрать файл LerNET", "JSON",
                        { runAction(awaitPicker = true) { files.open() } }, Modifier.testTag("scheme-import"), enabled = !busy) }
                    item { InstrumentJackRow("Скопировать с…", "Из другой папки или конфига", "",
                        { choose = true; message = null }, Modifier.testTag("scheme-copy"), enabled = !busy) }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }, confirmButton = {
        if (current != null) InstrumentCommand({ runAction { apply(current); close() } }, enabled = !busy) { Text("В черновик") }
        else InstrumentAuxKey({ if (choose) choose = false else close() }, enabled = !busy) { Text(if (choose) "Назад" else "Закрыть") }
    }, dismissButton = if (current == null) null else ({
        InstrumentAuxKey({ pending = null; message = null }, enabled = !busy) { Text("Отмена") }
    }))
}
