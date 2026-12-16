package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.DisplayNames
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.FolderReadings

fun orderLabel(order: MemberOrder): String = when (order) {
    MemberOrder.IN_ORDER -> "По порядку"
    MemberOrder.STABILITY -> "Стабильность"
    MemberOrder.LATENCY -> "Задержка"
}

enum class FolderPage { CONNECTION, BOOST, REPORT }

class FolderSession(
    val folderId: String? = null,
    val boostRuntime: BoostRuntime? = null,
    val boostSession: BoostSession = BoostSession(),
    val readings: () -> FolderReadings = { FolderReadings() },
    val liveProfileId: String? = null,
)

private class FolderDraft(
    val folder: FolderSource,
    val names: Map<String, String>,
    policy: MutableState<FolderConnection>,
    autoSwap: MutableState<Boolean>,
    pageState: MutableState<FolderPage>,
    navigation: FolderNavigation,
    memberState: MutableState<String?>,
    private val close: () -> Unit,
    private val save: (Boolean, FolderConnection) -> Unit,
) {
    var draft by policy
    var swap by autoSwap
    var page by pageState
    var leave by navigation.leave
    var assign by navigation.assign
    var member by memberState
    var forecast by navigation.forecast
    val entries = names.toList()

    fun policy() = draft.copy(countries = draft.countries.filterKeys(names::containsKey))

    fun commit() = save(swap, policy())

    fun requestClose() {
        if (draft != folder.initial || swap != folder.autoSwap) leave = true else close()
    }
}

private class FolderNavigation {
    val leave = mutableStateOf(false)
    val assign = mutableStateOf(false)
    val forecast = mutableStateOf(false)
}

@Composable
fun FolderConnectionDialog(
    folder: FolderSource,
    session: FolderSession = FolderSession(),
    initialPage: FolderPage = FolderPage.CONNECTION,
    applyNow: ((Boolean, FolderConnection) -> Unit)? = null,
    chooseFolder: ((Boolean, FolderConnection) -> Unit)? = null,
    close: () -> Unit,
    save: (Boolean, FolderConnection) -> Unit,
) {
    val source = session.folderId ?: folder.name
    val names = remember(folder.members) { DisplayNames.indexed(folder.members.toMap()) }
    val navigation = remember(source) { FolderNavigation() }
    val editor = FolderDraft(
        folder, names,
        remember(source, folder.initial) { mutableStateOf(folder.initial) },
        remember(source, folder.autoSwap) { mutableStateOf(folder.autoSwap) },
        remember(source, initialPage) { mutableStateOf(initialPage) },
        navigation,
        remember(source, folder.members) { mutableStateOf<String?>(null) },
        close, save,
    )
    val member = editor.member?.takeIf(names::containsKey)
    when {
        editor.leave -> DiscardFolderDraft(
            "Закрыть настройки?", "Изменения папки «${folder.name}» не сохранятся.",
            { editor.leave = false }, close
        )
        member != null -> editor.Country(member)
        editor.assign -> editor.CountryList()
        editor.page != FolderPage.CONNECTION && session.folderId != null ->
            editor.Boost(session, session.folderId, initialPage, applyNow, chooseFolder, save)
        editor.forecast -> FolderForecast(editor.entries, editor.draft, editor.swap, session.liveProfileId, session.readings) {
            editor.forecast = false
        }
        else -> editor.Settings(session)
    }
}

@Composable
private fun FolderDraft.Country(id: String) {
    ChoiceSheet(
        "Страна выхода · " + names.getValue(id), listOf("" to "Не указана") + countryChoices,
        { member = null }, chosen = draft.countries[id].orEmpty()
    ) { iso ->
        if (id != member) return@ChoiceSheet
        draft = draft.copy(countries = if (iso.isEmpty()) draft.countries - id else draft.countries + (id to iso))
        member = null
    }
}

@Composable
private fun FolderDraft.CountryList() {
    ChoiceSheet(
        "Страны выходов",
        entries.map { (id, label) ->
            id to listOfNotNull(label, draft.countries[id]).joinToString(" · ")
        },
        { assign = false }
    ) { member = it }
}

@Composable
private fun FolderDraft.Boost(
    session: FolderSession,
    folderId: String,
    initialPage: FolderPage,
    applyNow: ((Boolean, FolderConnection) -> Unit)?,
    chooseFolder: ((Boolean, FolderConnection) -> Unit)?,
    save: (Boolean, FolderConnection) -> Unit,
) {
    val next = policy()
    val swapNow = swap
    val setup = BoostSetup(folder.name, folderId, entries, next, folder.initial, swapNow, folder.autoSwap)
    val changes = BoostChanges(
        save = { save(swapNow, next) },
        choose = chooseFolder?.let { accept -> { accept(swapNow, next) } },
        reconnect = applyNow?.let { apply -> { apply(swapNow, next) } },
        openSettings = if (page == FolderPage.REPORT) ({ page = FolderPage.BOOST }) else null,
    )
    BoostFolderDialog(
        setup, session.boostRuntime, session.boostSession, changes,
        onChange = { draft = draft.copy(boost = it) }, onCountries = { assign = true },
        onBack = { if (initialPage != FolderPage.CONNECTION) requestClose() else page = FolderPage.CONNECTION }
    )
}

@Composable
private fun FolderDraft.Settings(session: FolderSession) {
    InstrumentDialog(onDismissRequest = ::requestClose, title = { Text(folder.name) }, scroll = rememberScrollState(), text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupLegend("При выборе выхода")
            InstrumentTabs(MemberOrder.entries, draft.order, ::orderLabel, { draft = draft.copy(order = it) })
            Text(
                when (draft.order) {
                    MemberOrder.IN_ORDER -> "Сначала проверяется первый доступный конфиг в порядке папки."
                    MemberOrder.STABILITY -> "Первыми идут выходы, которые прошли больше проверок подряд."
                    MemberOrder.LATENCY -> "Первыми идут выходы с самым быстрым ответом за последние 45 секунд."
                },
                style = MaterialTheme.typography.bodySmall
            )
            InstrumentToggleRow(
                swap,
                { swap = it },
                layout = ToggleLayout(padding = PaddingValues(vertical = 3.dp)),
            ) {
                Text("Смена выхода при сбое", Modifier.weight(1f))
            }
            if (swap) CountryFallbackOptions(session)
            ForecastAndBoost(session.folderId)
        }
    }, confirmButton = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LightGuideKey("Отмена", ::requestClose, Modifier.weight(1f))
            LightGuideKey("Сохранить", ::commit, Modifier.weight(1f), primary = true)
        }
    })
}

@Composable
private fun FolderDraft.CountryFallbackOptions(session: FolderSession) {
    if (session.folderId != null && !session.boostSession.expert) {
        Text(
            "Автосмена действует и при выборе отдельной кассеты этой папки. Для Boost выберите папку целиком.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    GroupLegend("Страна после сбоя")
    InstrumentTabs(CountryFallback.entries, draft.country, {
        when (it) {
            CountryFallback.ANY -> "Любая"
            CountryFallback.PREFER_PREVIOUS -> "Приоритет"
            CountryFallback.REQUIRE_PREVIOUS -> "Только своя"
        }
    }, { draft = draft.copy(country = it) })
    Text(
        when (draft.country) {
            CountryFallback.ANY -> "Можно переключиться на выход любой страны."
            CountryFallback.PREFER_PREVIOUS ->
                "Сначала проверим выходы той же страны. Если они не ответят, попробуем остальные."
            CountryFallback.REQUIRE_PREVIOUS ->
                "Переключимся только в пределах одной страны. Для этого укажите страну у обоих выходов."
        },
        style = MaterialTheme.typography.bodySmall
    )
    if (draft.country != CountryFallback.ANY && folder.members.isNotEmpty()) {
        LightGuideKey(
            "Страны выходов · ${draft.countries.keys.count(names::containsKey)}",
            { assign = true },
            Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun FolderDraft.ForecastAndBoost(folderId: String?) {
    if (folder.members.isEmpty()) {
        Text(
            "Добавьте конфиг в папку, чтобы выбрать выход.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    } else {
        LightGuideKey(
            "Какой выход будет выбран?", { forecast = true },
            Modifier.fillMaxWidth().testTag("folder-forecast")
        )
    }
    if (folderId != null) {
        val detail = when {
            !draft.boost.enabled -> ""
            draft.boost.discoversDomains -> " · Авто"
            else -> " · ${draft.boost.services.size} сервисов"
        }
        LightGuideKey("Boost$detail", { page = FolderPage.BOOST }, Modifier.fillMaxWidth().testTag("folder-boost-open"))
    }
}
