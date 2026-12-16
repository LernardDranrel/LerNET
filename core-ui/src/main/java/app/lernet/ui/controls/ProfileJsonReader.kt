package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Limit paragraph size even for a single very long base64 string. The copy action always
 * receives the original input. Never store fragments, the search or disclosure in a Bundle. */
private class JsonFragment(val start: Int, val end: Int, val first: Int, val until: Int)

/** Prefer complete lines while keeping large single-line JSON and UTF-16 pairs intact. */
private fun fragmentEnd(raw: String, start: Int): Int {
    val limit = minOf(start + 900, raw.length)
    var end = start
    var lineEnd = -1
    var lines = 0
    while (end < limit && lines < 9) {
        if (raw[end++] == '\n') {
            lines++
            lineEnd = end
        }
    }
    if (end < raw.length) {
        if (lineEnd > start) end = lineEnd
        if (raw[end - 1].isHighSurrogate() && raw[end].isLowSurrogate()) end--
    }
    return end
}

private suspend fun fragments(raw: String, query: String): List<JsonFragment> {
    val result = ArrayList<JsonFragment>()
    var start = 0
    var next = if (query.isBlank()) -1 else raw.indexOf(query, ignoreCase = true)
    var continuation = -1
    while (start < raw.length) {
        currentCoroutineContext().ensureActive()
        val end = fragmentEnd(raw, start)
        if (query.isBlank()) {
            result += JsonFragment(start, end, -1, -1)
        } else {
            val first = when {
                continuation > start -> start
                next in start until end -> next
                else -> -1
            }
            if (first >= 0) {
                result += JsonFragment(
                    start, end, first,
                    if (continuation > start) continuation else first + query.length
                )
            }
            if (next in start until end) {
                val last = raw.lastIndexOf(query, end - 1, ignoreCase = true)
                continuation = last + query.length
                next = raw.indexOf(query, end, ignoreCase = true)
            }
            if (next < 0 && continuation <= end) break
        }
        start = end
    }
    return result
}

@Composable
internal fun ProfileJsonReader(raw: String, close: () -> Unit, requestCopy: () -> Unit) {
    var search by remember(raw) { mutableStateOf("") }
    val query = search.trim()
    var shown by remember(raw, query) { mutableStateOf<List<JsonFragment>?>(null) }
    LaunchedEffect(raw, query) {
        if (query.isNotEmpty()) delay(120)
        shown = withContext(Dispatchers.Default) { fragments(raw, query) }
    }
    InstrumentDialog(
        close, title = { Text("Итоговый JSON") }, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InstrumentSearch(
                    search, { search = it }, "Найти ключ или значение", Modifier.fillMaxWidth(),
                    wellHeight = 46.dp, inputModifier = Modifier.testTag("profile_json_query")
                )
                val results = shown
                val note = when {
                    results == null -> "Ищем…"
                    results.isEmpty() -> "Совпадений нет"
                    query.isNotEmpty() -> "Фрагментов с совпадениями · " + results.size
                    else -> "Текст разбит на фрагменты для чтения. Копируется целиком."
                }
                Text(
                    note, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted,
                    modifier = Modifier.testTag("profile_json_feedback")
                )
                key(query) {
                    DialogList(
                        Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 128.dp, max = 540.dp)
                            .testTag("profile_json_list")
                    ) {
                        itemsIndexed(results.orEmpty(), key = { _, part -> part.start }) { index, part ->
                            if (query.isNotEmpty() && index > 0) PrintedDivider()
                            val text = remember(raw, part, query) {
                                buildAnnotatedString {
                                    append(raw.substring(part.start, part.end).trimEnd('\n', '\r'))
                                    if (part.first >= part.start) {
                                        val offset = part.first - part.start
                                        if (offset < length) {
                                            addStyle(
                                                SpanStyle(
                                                    color = LightGuide.paperInk,
                                                    background = LightGuide.accent
                                                ),
                                                offset, minOf(length, part.until - part.start)
                                            )
                                        }
                                    }
                                }
                            }
                            SelectionContainer {
                                Text(
                                    text, Modifier.fillMaxWidth().testTag("profile_json_fragment_$index"),
                                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }, dismissButton = { InstrumentAuxKey(close, Modifier.testTag("profile_json_hide")) { Text("Скрыть") } },
        confirmButton = { InstrumentCommand(requestCopy, Modifier.testTag("profile_json_copy_all")) { Text("Копировать всё") } }
    )
}
