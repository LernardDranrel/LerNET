package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.PatternSign
import app.lernet.ui.routes.CountryCatalog
import app.lernet.ui.routes.CountryNames
import app.lernet.ui.routes.MapRegions

private val names by lazy { CountryNames.all.associate { it.code to it.nameRu } }
private fun titleOf(code: String): String = when {
    code.equals("private", ignoreCase = true) -> "Частные сети"
    code.lowercase() !in names -> code.uppercase()
    else -> names[code.lowercase()] + " · " + code.uppercase()
}

/** One destination has one observed country. No negative or multiple selection here. */
@Composable
fun DestinationCountry(current: String?, onSelect: (String?) -> Unit) {
    var open by rememberSaveable(current) { mutableStateOf(false) }
    val name = current?.takeIf { it.isNotBlank() }?.let(::titleOf) ?: "неизвестна"
    InstrumentAuxKey({ open = true }, Modifier.fillMaxWidth().testTag("country_fact")) {
        Text("Страна IP · " + name)
    }
    if (open) {
        CountryDirectory(
            null, current, emptyList(), { open = false },
            { code ->
                open = false
                onSelect(code)
            }, {}
        )
    }
}

@Composable
fun RouteCountryEditor(block: ConditionBlock, change: (ConditionBlock) -> Unit) {
    val values = block.values
    if (block.kind == ConditionKind.PRIVATE &&
        values.size <= 1 &&
        values.all { PatternSign.body(it).equals("private", true) }
    ) {
        val token = values.firstOrNull()?.lowercase().orEmpty()
        InstrumentTabs(
            listOf("private", "!private"),
            token,
            {
                if (it == "private") "Частные адреса" else "Кроме частных"
            },
            { change(block.copy(values = listOf(it))) },
            options = TabOptions(tag = { "country_" + it }),
        )
        Text(
            "Проверяется IP назначения. Сеть подключения задаётся отдельно.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
        return
    }
    var open by rememberSaveable(block) { mutableStateOf(false) }
    var recent by rememberSaveable { mutableStateOf("") }
    var lookup by remember { mutableStateOf("") }
    RouteValueShelf(
        values, "Выбранные страны", { index ->
            lookup = PatternSign.body(values[index])
            open = true
        }, { index -> change(block.copy(values = values.filterIndexed { i, _ -> i != index })) },
        tag = "country", label = ::titleOf
    )
    InstrumentKey({
        lookup = ""
        open = true
    }, Modifier.fillMaxWidth().testTag("country_open")) {
        Text(if (values.isEmpty()) "Выбрать страны" else "Изменить список")
    }
    if (open) {
        CountryDirectory(
            values, lookup, recent.split(',').filter(String::isNotBlank),
            { open = false }, {}, { next ->
                open = false
                next.filterNot(values::contains).forEach { code ->
                    recent = CountryCatalog.pin(recent.split(','), PatternSign.body(code))
                }
                change(block.copy(values = next))
            }
        )
    }
}

private enum class PickerMode(val title: String) { INCLUDE("Включать"), EXCLUDE("Исключать") }

@Composable
private fun CountryDirectory(
    original: List<String>?,
    current: String?,
    recent: List<String>,
    close: () -> Unit,
    select: (String?) -> Unit,
    apply: (List<String>) -> Unit,
) {
    val one = original == null
    var raw by rememberSaveable { mutableStateOf(if (one) "" else current.orEmpty()) }
    var selected by rememberSaveable(original) { mutableStateOf<List<String>>(original.orEmpty().toList()) }
    var mode by rememberSaveable { mutableStateOf(PickerMode.INCLUDE) }
    val decision = rememberDialogDecision(original to current)
    val cancel = decision.once(close)
    val shown = selected
    val query = raw
    val direction = mode
    val stored = remember(selected) { selected.associateBy { PatternSign.body(it).lowercase() } }
    val entries = remember(raw, recent, original) { countryCodes(raw, recent, original) }
    val list = rememberLazyListState()
    LaunchedEffect(raw) { list.scrollToItem(0) }
    fun choose(code: String?) {
        if (query == raw && decision.close()) select(code)
    }
    fun toggle(code: String) {
        if (one) {
            choose(code.uppercase())
        } else if (query == raw && mode == direction) {
            selected = toggleCountry(selected, code, stored[code], direction)
        }
    }
    InstrumentDialog(
        cancel, title = { Text(if (one) "Страна IP" else "Страны · " + selected.size) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                CountrySearch(raw, { raw = it }, if (one) null else mode) { mode = it }
                DialogList(
                    Modifier.fillMaxWidth().weight(1f, fill = false).testTag("country_list"), state = list,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    countryPlaceholders(one && raw.isBlank(), entries.isEmpty()) { choose(null) }
                    items(entries, key = { it }) { code ->
                        CountryOption(code, one, current, stored[code], ::toggle)
                    }
                }
            }
        },
        dismissButton = if (one) {
            null
        } else {
            (
                {
                    InstrumentAuxKey(cancel, Modifier.testTag("country_cancel")) { Text("Отмена") }
                }
                )
        },
        confirmButton = {
            CountryConfirm(one, cancel, shown) {
                if (selected === shown && decision.close()) apply(shown)
            }
        }
    )
}

private fun countryCodes(raw: String, recent: List<String>, original: List<String>?): List<String> {
    val group = CountryCatalog.groups(raw, recent, CountryNames.all)
    val index = (group.recent + group.frequent + group.rest).distinct()
    val legacy = original.orEmpty().any { PatternSign.body(it).equals("private", true) }
    val showPrivate = raw.isBlank() || "private".contains(raw, true) || "частные сети".contains(raw, true)
    return if (legacy && showPrivate) listOf("private") + index else index
}

@Composable
private fun CountryOption(code: String, one: Boolean, current: String?, marked: String?, toggle: (String) -> Unit) {
    val state = when {
        one -> if (code.equals(current, ignoreCase = true)) "Выбрана" else ""
        marked == null -> ""
        PatternSign.negated(marked) -> "Кроме"
        else -> "Включена"
    }
    InstrumentKey(
        { toggle(code) },
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("country_item_$code").semantics {
                stateDescription = state.ifEmpty { "Не выбрана" }
            }
    ) {
        MapRegions.all[code.uppercase()]?.let {
            FlagStamp(CountryMark(it, "Страна"), Modifier.size(24.dp, 18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(titleOf(code), style = MaterialTheme.typography.bodyMedium)
            if (state.isNotEmpty()) {
                Text(
                    state,
                    color = if (state == "Кроме") LightGuide.warning else LightGuide.phosphor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

private fun toggleCountry(selected: List<String>, code: String, expected: String?, direction: PickerMode): List<String> {
    val currentValue = selected.lastOrNull { PatternSign.body(it).equals(code, ignoreCase = true) }
    if (expected != currentValue) return selected
    val next = PatternSign.signed(code, direction == PickerMode.EXCLUDE)
    val keep = selected.filterNot { PatternSign.body(it).equals(code, ignoreCase = true) }
    return if (next.equals(currentValue, ignoreCase = true)) keep else keep + next
}

@Composable
private fun CountrySearch(raw: String, search: (String) -> Unit, mode: PickerMode?, update: (PickerMode) -> Unit) {
    InstrumentSearch(
        raw, search, "Название или код страны", Modifier.fillMaxWidth(),
        inputModifier = Modifier.testTag("country_query")
    )
    if (mode != null) {
        InstrumentTabs(
            PickerMode.entries,
            mode,
            { it.title },
            update,
            options = TabOptions(tag = { "country_mode_" + it.name }),
        )
    }
}

private fun LazyListScope.countryPlaceholders(unknown: Boolean, empty: Boolean, reset: () -> Unit) {
    if (unknown) {
        item {
            InstrumentAuxKey(reset, Modifier.fillMaxWidth().testTag("country_clear")) {
                Text("Неизвестна")
            }
        }
    }
    if (empty) item { Text("Нет такой страны в базе IP", Modifier.padding(8.dp)) }
}

@Composable
private fun CountryConfirm(one: Boolean, cancel: () -> Unit, shown: List<String>, apply: () -> Unit) {
    if (one) {
        InstrumentAuxKey(cancel, Modifier.testTag("country_back")) { Text("Назад") }
    } else {
        key(shown) {
            InstrumentCommand(apply, Modifier.testTag("country_apply")) { Text("Готово") }
        }
    }
}
