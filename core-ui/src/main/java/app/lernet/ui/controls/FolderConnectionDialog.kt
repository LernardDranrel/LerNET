package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import java.util.Locale

fun orderLabel(order: MemberOrder): String = when (order) {
    MemberOrder.IN_ORDER -> "По порядку"
    MemberOrder.STABILITY -> "Стабильность"
    MemberOrder.LATENCY -> "Задержка"
}

@Composable
fun FolderConnectionDialog(
    name: String, members: List<Pair<String, String>>, initial: FolderConnection, autoSwap: Boolean,
    close: () -> Unit, save: (Boolean, FolderConnection) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var swap by remember(autoSwap) { mutableStateOf(autoSwap) }
    var assign by remember { mutableStateOf(false) }
    var member by remember { mutableStateOf<String?>(null) }
    val countries = remember {
        val language = Locale.forLanguageTag("ru")
        Locale.getISOCountries().map { it to Locale("", it).getDisplayCountry(language) }.sortedBy { it.second }
    }
    if (member != null) {
        ChoiceSheet("Страна выхода", listOf("" to "Не указана") + countries, { member = null }) { iso ->
            val id = member ?: return@ChoiceSheet
            draft = draft.copy(countries = if (iso.isEmpty()) draft.countries - id else draft.countries + (id to iso))
            member = null
        }
        return
    }
    if (assign) {
        ChoiceSheet("Страны выходов", members.map { (id, label) -> id to listOfNotNull(label, draft.countries[id]).joinToString(" · ") },
            { assign = false }) { member = it }
        return
    }
    ExpertFormDialog(onDismissRequest = close, title = { Text(name) }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("При выборе выхода", style = MaterialTheme.typography.labelLarge)
            InstrumentTabs(MemberOrder.entries, draft.order, ::orderLabel, { draft = draft.copy(order = it) })
            Text(when (draft.order) {
                MemberOrder.IN_ORDER -> "Сначала проверяется первый доступный конфиг в порядке папки."
                MemberOrder.STABILITY -> "При выборе выше стоят выходы с серией успешных прикладных проверок."
                MemberOrder.LATENCY -> "При выборе сначала используются свежие замеры отклика через выход."
            }, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { swap = !swap }.padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Смена выхода при сбое", Modifier.weight(1f))
                InstrumentSwitch(swap, onCheckedChange = null)
            }
            if (swap) {
                Text("Страна после сбоя", style = MaterialTheme.typography.labelLarge)
                InstrumentTabs(CountryFallback.entries, draft.country, { when (it) {
                    CountryFallback.ANY -> "Любая"
                    CountryFallback.PREFER_PREVIOUS -> "Приоритет"
                    CountryFallback.REQUIRE_PREVIOUS -> "Только своя"
                } }, { draft = draft.copy(country = it) })
                Text(when (draft.country) {
                    CountryFallback.ANY -> "Можно переключиться на выход любой страны."
                    CountryFallback.PREFER_PREVIOUS -> "Сначала проверяются выходы указанной у прежнего конфига страны."
                    CountryFallback.REQUIRE_PREVIOUS -> "Без известной страны или подходящего соседа автоматическая смена остановится."
                }, style = MaterialTheme.typography.bodySmall)
                if (draft.country != CountryFallback.ANY && members.isNotEmpty())
                    LightGuideKey("Страны выходов · ${draft.countries.size}", { assign = true }, Modifier.fillMaxWidth())
            }
        }
    }, confirmButton = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LightGuideKey("Отмена", close, Modifier.weight(1f))
            LightGuideKey("Сохранить", { save(swap, draft.copy(countries =
                draft.countries.filterKeys { id -> members.any { it.first == id } })) }, Modifier.weight(1f), primary = true)
        }
    })
}

@Composable
private fun ChoiceSheet(title: String, choices: List<Pair<String, String>>, close: () -> Unit, pick: (String) -> Unit) {
    var search by remember(title) { mutableStateOf("") }
    ExpertFormDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth()) {
            InstrumentField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Поиск") }, singleLine = true)
            val visible = choices.filter { it.first.contains(search, true) || it.second.contains(search, true) }
            LazyColumn(Modifier.fillMaxWidth().height((choices.size.coerceIn(1, 6) * 46).dp)) {
                items(visible, key = { it.first }) { (id, label) ->
                    Text(label, Modifier.fillMaxWidth().clickable(role = Role.Button) { pick(id) }.padding(12.dp))
                }
                if (visible.isEmpty()) item { Text("Совпадений нет", Modifier.padding(12.dp)) }
            }
        }
    }, confirmButton = { LightGuideKey("Назад", close, Modifier.fillMaxWidth()) })
}
