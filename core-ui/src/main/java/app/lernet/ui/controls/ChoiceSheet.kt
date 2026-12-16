package app.lernet.ui.controls

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DisplayNames
import java.util.Locale

internal val countryChoices by lazy {
    val language = Locale.forLanguageTag("ru")
    Locale.getISOCountries().map {
        it to (Locale.Builder().setRegion(it).build().getDisplayCountry(language) + " · " + it)
    }.sortedBy { it.second }
}

@Composable
fun ChoiceSheet(
    title: String,
    choices: List<Pair<String, String>>,
    close: () -> Unit,
    enabled: (String) -> Boolean = { true },
    chosen: String? = null,
    pick: (String) -> Unit,
) {
    var search by remember(title) { mutableStateOf("") }
    val shown = search
    val decision = rememberDialogDecision(Triple(title, choices, chosen))
    val dismiss = decision.once(close)
    val canPick by rememberUpdatedState(enabled)
    val entries = remember(choices) {
        val labels = DisplayNames.distinct(choices.map { it.second })
        choices.mapIndexed { index, (id, _) -> id to labels[index] }
    }
    val visible = remember(entries, search) {
        entries.filter { (code, label) -> choiceMatches(code, label, search.trim()) }
    }
    val searchable = choices.size > 6 || search.isNotEmpty()
    val field: @Composable () -> Unit = {
        InstrumentSearch(
            search, { search = it }, "Поиск",
            Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("choice_search")
        )
    }
    InstrumentDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inline = searchable && maxHeight < 94.dp + 24.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
            val list = rememberLazyListState()
            LaunchedEffect(title, search, chosen, inline) {
                list.scrollToItem(choicePosition(visible, search, chosen, inline))
            }
            Column(Modifier.fillMaxWidth()) {
                if (searchable && !inline) field()
                DialogList(Modifier.fillMaxWidth().heightIn(max = 350.dp).testTag("choice_list"), state = list) {
                    if (inline) item { field() }
                    items(visible, key = { it.first }) { (id, label) ->
                        ChoiceKey(id, label, chosen, enabled(id)) {
                            if (shown == search && canPick(id) && decision.close()) pick(id)
                        }
                    }
                    if (visible.isEmpty()) item { Text("Совпадений нет", Modifier.padding(12.dp)) }
                }
            }
        }
    }, confirmButton = { LightGuideKey("Назад", dismiss, Modifier.fillMaxWidth()) })
}

private fun choiceMatches(code: String, label: String, query: String): Boolean {
    val country = code.length == 2 && code.all { it in 'A'..'Z' }
    return country && code.equals(query, true) || label.contains(query, true)
}

private fun choicePosition(visible: List<Pair<String, String>>, search: String, chosen: String?, inline: Boolean): Int {
    val index = if (search.isBlank() && chosen != null) visible.indexOfFirst { it.first == chosen } else 0
    return when {
        index <= 0 -> 0
        inline -> index + 1
        else -> index
    }
}

@Composable
private fun ChoiceKey(id: String, label: String, chosen: String?, enabled: Boolean, pick: () -> Unit) {
    val selection = if (chosen == null) {
        Modifier
    } else {
        Modifier.testTag("choice:" + id).semantics {
            selected = id == chosen
        }
    }
    InstrumentKey(pick, Modifier.fillMaxWidth().heightIn(min = 48.dp).then(selection), enabled = enabled) {
        Text(if (id == chosen) "Выбрано · $label" else label)
    }
}
