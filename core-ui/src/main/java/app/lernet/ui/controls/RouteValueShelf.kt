package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.PatternSign

/** Avoid composing hundreds of keys inside a non-lazy, scrolling rule editor. */
@Composable
internal fun RouteValueShelf(
    values: List<String>,
    title: String,
    edit: ((Int) -> Unit)?,
    remove: (Int) -> Unit,
    tag: String = "route",
    label: (String) -> String = { it },
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    if (values.isEmpty()) return
    @Composable fun Entry(index: Int) {
        val raw = values[index]
        val excluded = PatternSign.negated(raw)
        val name = label(PatternSign.body(raw)).ifBlank { "Пустое значение" }
        val text = if (excluded) "Кроме " + name else name
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            InstrumentKey(
                {
                    open = false
                    edit?.invoke(index)
                },
                Modifier.weight(1f)
                    .heightIn(min = 48.dp).testTag(tag + "_value_" + index),
                enabled = edit != null
            ) {
                Text(
                    text,
                    Modifier.weight(1f),
                    color = if (excluded) LightGuide.warning else LocalContentColor.current
                )
            }
            InstrumentIconKey({ remove(index) }, Modifier.size(48.dp).testTag(tag + "_remove_" + index)) {
                KeyIcon(KeyGlyph.Close, description = "Убрать " + text)
            }
        }
    }
    val many = values.size > 4
    repeat(if (many) 2 else values.size) { Entry(it) }
    if (many) {
        InstrumentAuxKey({
            query = ""
            open = true
        }, Modifier.fillMaxWidth().testTag(tag + "_more")) {
            KeyIcon(KeyGlyph.Search)
            Text("Все значения · " + values.size)
        }
    }
    if (open && many) {
        val matches = remember(values, query) {
            val part = query.trim()
            values.indices.filter { values[it].contains(part, true) || label(PatternSign.body(values[it])).contains(part, true) }
        }
        val scroll = rememberLazyListState()
        LaunchedEffect(query) { scroll.scrollToItem(0) }
        InstrumentDialog(
            { open = false }, title = { Text(title + " · " + values.size) },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InstrumentSearch(
                        query, { query = it }, "Поиск по значениям", Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag(tag + "_search")
                    )
                    DialogList(
                        Modifier.fillMaxWidth().weight(1f, fill = false).testTag(tag + "_list"), state = scroll,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (matches.isEmpty()) item { Text("Нет совпадений", Modifier.padding(8.dp), color = LightGuide.muted) }
                        items(matches) { index -> Entry(index) }
                    }
                }
            },
            confirmButton = {
                InstrumentAuxKey({ open = false }, Modifier.testTag(tag + "_close")) { Text("Назад") }
            }
        )
    } else if (open) {
        LaunchedEffect(Unit) { open = false }
    }
}
