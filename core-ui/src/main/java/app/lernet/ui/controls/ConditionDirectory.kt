package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.PatternSign
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise

internal fun ConditionKind.conditionLabel(): String = when (this) {
    ConditionKind.DOMAIN -> "Домен"
    ConditionKind.GEOIP -> "Страна"
    ConditionKind.PRIVATE -> "Частная сеть"
    ConditionKind.CIDR -> "IP-сеть"
    ConditionKind.PORT -> "Порт назначения"
    ConditionKind.NETWORK -> "Транспорт"
    ConditionKind.APP -> "Приложение"
    ConditionKind.PROCESS -> "Процесс"
    ConditionKind.CONNECTION_NETWORK -> "Сеть подключения"
}

@Composable
fun rememberConditionDirectory(node: PolicyNode?): ConditionDirectory? {
    val conditions = node?.takeUnless(PolicyOtherwise::isOtherwise)?.conditions
    return remember(conditions) { ConditionDirectory.from(conditions) }
}

/** Keep short rules in place. Long imports open in reading order with their original block and item numbers. */
class ConditionDirectory private constructor(private val rules: RuleConditions, val count: Int) {
    private class Entry(val block: Int, val index: Int, val label: String, val value: String) {
        val key = "condition-entry-$block-$index"
        fun matches(query: String) = value.contains(query, true) || label.contains(query, true)
    }

    private fun entries(): List<Entry> = buildList {
        for ((i, block) in rules.blocks.withIndex()) {
            val name = block.kind.conditionLabel()
            val values = block.displayValues()
            if (values.isEmpty()) add(Entry(i, 0, name, "Не задано"))
            for ((j, value) in values.withIndex()) {
                val ip = block.kind == ConditionKind.GEOIP || block.kind == ConditionKind.PRIVATE
                val shown = if (ip && PatternSign.body(value).equals("private", ignoreCase = true)) {
                    "$value · Частная сеть"
                } else {
                    value
                }
                add(Entry(i, j, name, shown))
            }
        }
    }

    val summary: String by lazy {
        val first = rules.blocks.first()
        val values = first.displayValues()
        val value = values.firstOrNull().orEmpty()
        val caption = if (value.length > 80) value.take(79).dropLastWhile(Char::isHighSurrogate) + "…" else value
        val title = first.kind.conditionLabel()
        val number = if (values.size > 1) " · ${values.size}" else ""
        val more = if (rules.blocks.size > 1) " · Блоков ${rules.blocks.size}" else ""
        "$title$number$more\n$caption".trimEnd()
    }

    @Composable
    fun OpenKey(title: String, modifier: Modifier = Modifier) {
        var open by remember(this, title) { mutableStateOf(false) }
        InstrumentKey({ open = true }, modifier.heightIn(min = 46.dp).testTag("condition-directory")) {
            Text("Все значения · $count")
        }
        if (open) ReadDialog(title) { open = false }
    }

    @Composable
    fun ReadDialog(title: String, onClose: () -> Unit) {
        val close = rememberDialogDecision(this).once(onClose)
        // The text may contain a private host or the name of a local network. Never save the filter.
        var raw by remember(this) { mutableStateOf("") }
        val query = raw.trim()
        val all = remember(this) { entries() }
        val results = remember(all, query) { if (query.isEmpty()) all else all.filter { it.matches(query) } }
        val state = rememberLazyListState()
        LaunchedEffect(query, all) { state.scrollToItem(0) }
        InstrumentDialog(close, title = { Text(title) }, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InstrumentSearch(
                    raw, { raw = it }, "Тип или значение", Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("condition-filter")
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val logic = when {
                        rules.blocks.size == 1 -> "Значения"
                        rules.join == MatchJoin.AND -> "Связь блоков · И"
                        else -> "Связь блоков · ИЛИ"
                    }
                    Text(logic, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
                    Text("${results.size} из $count", Modifier.testTag("condition-filter-count"), color = LightGuide.phosphor)
                }
                DialogList(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("condition-values"), state) {
                    if (results.isEmpty()) item { Text("Нет совпадений", Modifier.padding(vertical = 8.dp)) }
                    items(results, key = { it.key }) { entry ->
                        EntryRow(entry)
                    }
                }
            }
        }, confirmButton = {
            InstrumentAuxKey(close, Modifier.testTag("condition-directory-close")) { Text("Закрыть") }
        })
    }

    @Composable
    private fun EntryRow(entry: Entry) {
        val block = if (rules.blocks.size == 1) "" else "Блок ${entry.block + 1} · "
        val suffix = if (PatternSign.negated(entry.value)) " · Исключение" else ""
        HorizontalDivider(color = LightGuide.muted.copy(alpha = .20f))
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(
                "$block${entry.label} №${entry.index + 1}$suffix", style = MaterialTheme.typography.labelMedium,
                color = if (suffix.isEmpty()) LightGuide.muted else LightGuide.accent
            )
            Text(entry.value, Modifier.testTag(entry.key), style = MaterialTheme.typography.bodyMedium)
        }
    }

    companion object {
        fun from(conditions: RuleConditions?): ConditionDirectory? {
            val blocks = conditions?.blocks?.takeIf { it.isNotEmpty() } ?: return null
            val count = blocks.sumOf { if (it.kind == ConditionKind.CONNECTION_NETWORK) 1 else it.values.size.coerceAtLeast(1) }
            val large = count > 24 || blocks.size > 12 || blocks.sumOf { block -> block.values.sumOf { it.length } } > 640
            return if (large) ConditionDirectory(conditions, count) else null
        }
    }
}
