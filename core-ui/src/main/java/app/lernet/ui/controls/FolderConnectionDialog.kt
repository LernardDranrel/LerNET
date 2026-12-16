package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.DisplayNames
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.FolderReadings
import java.util.Locale
import kotlinx.coroutines.delay

fun orderLabel(order: MemberOrder): String = when (order) {
    MemberOrder.IN_ORDER -> "По порядку"
    MemberOrder.STABILITY -> "Стабильность"
    MemberOrder.LATENCY -> "Задержка"
}

enum class FolderPage { CONNECTION, BOOST, REPORT }

@Composable
fun FolderConnectionDialog(
    name: String,
    members: List<Pair<String, String>>,
    initial: FolderConnection,
    autoSwap: Boolean,
    folderId: String? = null,
    boostRuntime: BoostRuntime? = null,
    initialPage: FolderPage = FolderPage.CONNECTION,
    boostSession: BoostSession = BoostSession(),
    readings: () -> FolderReadings = { FolderReadings() },
    liveProfileId: String? = null,
    applyNow: ((Boolean, FolderConnection) -> Unit)? = null,
    chooseFolder: ((Boolean, FolderConnection) -> Unit)? = null,
    close: () -> Unit,
    save: (Boolean, FolderConnection) -> Unit,
) {
    val source = folderId ?: name
    var draft by remember(source, initial) { mutableStateOf(initial) }
    var swap by remember(source, autoSwap) { mutableStateOf(autoSwap) }
    var forecast by remember(source) { mutableStateOf(false) }
    var assign by remember(source) { mutableStateOf(false) }
    var member by remember(source, members) { mutableStateOf<String?>(null) }
    var page by remember(source, initialPage) { mutableStateOf(initialPage) }
    val names = remember(members) { DisplayNames.indexed(members.toMap()) }
    val entries = remember(names) { names.toList() }
    fun policy() = draft.copy(countries = draft.countries.filterKeys(names::containsKey))
    fun commit() = save(swap, policy())
    var leave by remember(source) { mutableStateOf(false) }
    fun requestClose() {
        if (draft != initial || swap != autoSwap) leave = true else close()
    }
    if (leave) {
        DiscardFolderDraft(
            "Закрыть настройки?", "Изменения папки «$name» не сохранятся.",
            { leave = false }, close
        )
        return
    }
    val id = member?.takeIf(names::containsKey)
    if (id != null) {
        ChoiceSheet(
            "Страна выхода · " + names.getValue(id), listOf("" to "Не указана") + countryChoices,
            { member = null }, chosen = draft.countries[id].orEmpty()
        ) { iso ->
            if (id != member) return@ChoiceSheet
            draft = draft.copy(countries = if (iso.isEmpty()) draft.countries - id else draft.countries + (id to iso))
            member = null
        }
        return
    }
    if (assign) {
        ChoiceSheet(
            "Страны выходов",
            entries.map { (id, label) ->
                id to listOfNotNull(label, draft.countries[id]).joinToString(" · ")
            },
            { assign = false }
        ) { member = it }
        return
    }
    if (page != FolderPage.CONNECTION && folderId != null) {
        val next = policy()
        val swapNow = swap
        val setup = BoostSetup(name, folderId, entries, next, initial, swapNow, autoSwap)
        val changes = BoostChanges(
            save = { save(swapNow, next) },
            choose = chooseFolder?.let { accept -> { accept(swapNow, next) } },
            reconnect = applyNow?.let { apply -> { apply(swapNow, next) } },
            openSettings = if (page == FolderPage.REPORT) ({ page = FolderPage.BOOST }) else null,
        )
        BoostFolderDialog(
            setup, boostRuntime, boostSession, changes,
            onChange = { draft = draft.copy(boost = it) }, onCountries = { assign = true },
            onBack = { if (initialPage != FolderPage.CONNECTION) requestClose() else page = FolderPage.CONNECTION }
        )
        return
    }
    if (forecast) {
        FolderForecast(entries, draft, swap, liveProfileId, readings) { forecast = false }
        return
    }
    InstrumentDialog(onDismissRequest = ::requestClose, title = { Text(name) }, scroll = rememberScrollState(), text = {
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
            InstrumentToggleRow(swap, { swap = it }, padding = PaddingValues(vertical = 3.dp)) {
                Text("Смена выхода при сбое", Modifier.weight(1f))
            }
            if (swap) {
                if (folderId != null && !boostSession.expert) {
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
                if (draft.country != CountryFallback.ANY && members.isNotEmpty()) {
                    LightGuideKey(
                        "Страны выходов · ${draft.countries.keys.count(names::containsKey)}",
                        { assign = true },
                        Modifier.fillMaxWidth()
                    )
                }
            }
            if (members.isEmpty()) {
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
    }, confirmButton = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LightGuideKey("Отмена", ::requestClose, Modifier.weight(1f))
            LightGuideKey("Сохранить", ::commit, Modifier.weight(1f), primary = true)
        }
    })
}

/** Dry run of the draft. Never probes a server, changes the live selection or writes a setting. */
@Composable
private fun FolderForecast(
    members: List<Pair<String, String>>,
    policy: FolderConnection,
    swap: Boolean,
    liveId: String?,
    readings: () -> FolderReadings,
    close: () -> Unit,
) {
    val names = remember(members) { members.toMap() }
    val ids = remember(names) { names.keys.toList() }
    var outage by remember(liveId, swap) { mutableStateOf(swap && liveId in names) }
    var from by remember(liveId, members) { mutableStateOf(liveId?.takeIf(names::containsKey)) }
    var pick by remember { mutableStateOf(false) }
    if (pick) {
        ChoiceSheet("Если перестанет отвечать", members, { pick = false }, chosen = from) {
            from = it
            pick = false
        }
        return
    }
    val latest by rememberUpdatedState(readings)
    var evidence by remember { mutableStateOf(readings()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(members) {
        while (true) {
            evidence = latest()
            now = System.currentTimeMillis()
            delay(3_000)
        }
    }
    val first = evidence.order(policy, ids, nowMs = now).firstOrNull()
    val previous = (from ?: first).takeIf { outage && swap }
    val ordered = evidence.order(policy, ids, previous, now)
    val rank = ordered.withIndex().associate { it.value to it.index + 1 }
    val other = ids.filter { it !in rank && it != previous }
    InstrumentDialog(onDismissRequest = close, title = { Text("Выбор выхода") }, text = {
        DialogList(
            Modifier.fillMaxWidth().testTag("folder-forecast-list"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (swap) {
                item {
                    InstrumentTabs(listOf(false, true), outage, { if (it) "При сбое" else "При запуске" }, { outage = it })
                }
            }
            if (previous != null) {
                item {
                    LightGuideKey(
                        "Если недоступен · ${names[previous]}", { pick = true },
                        Modifier.fillMaxWidth().testTag("folder-forecast-previous")
                    )
                }
            }
            item {
                InstrumentPlate(fasteners = true, modifier = Modifier.fillMaxWidth()) {
                    val target = ordered.firstOrNull()
                    Text(
                        when {
                            target == null -> "Нет подходящего резерва"
                            previous == null -> "При запуске · ${names[target]}"
                            else -> "Проверим первым · ${names[target]}"
                        },
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("folder-forecast-result")
                    )
                    Text(
                        when {
                            names.isEmpty() -> "В папке пока нет конфигов."
                            previous != null && policy.country == CountryFallback.REQUIRE_PREVIOUS && previous !in policy.countries ->
                                "Для этого выхода не указана страна. Укажите её в настройках папки."
                            target == null && ids.size == 1 -> "Для смены выхода добавьте ещё один конфиг."
                            target == null -> "Проверьте ограничения страны и паузы после сбоев."
                            previous != null && policy.country == CountryFallback.REQUIRE_PREVIOUS ->
                                "Подходят только выходы той же страны · ${policy.countries[previous]}. " +
                                    "Переключимся после ответа через резерв."
                            previous != null &&
                                policy.country == CountryFallback.PREFER_PREVIOUS &&
                                policy.countries[previous] != null &&
                                policy.countries[target] != policy.countries[previous] ->
                                "Нет доступной пары в той же стране. Разрешён выход из другого региона."
                            policy.order != MemberOrder.IN_ORDER && ordered.none { evidence.paths[it]?.freshAt(now) == true } ->
                                "Свежих проверок пути нет. Используется порядок папки."
                            previous != null && policy.order == MemberOrder.IN_ORDER ->
                                "Учитываем ответ сервера. Перед переключением отдельно проверим путь через выход."
                            policy.order == MemberOrder.STABILITY -> "У этого выхода самая длинная серия успешных проверок."
                            policy.order == MemberOrder.LATENCY -> "У этого выхода самый быстрый ответ среди подходящих."
                            else -> "Используется порядок папки."
                        },
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
            }
            item {
                Text(
                    "Расчёт по текущим настройкам без подключения. Замеры пути действуют 45 секунд.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
            items(ordered + other, key = { "exit-$it" }) { id ->
                val sample = evidence.paths[id]?.takeIf { it.freshAt(now) }
                val server = evidence.servers[id]?.takeIf { it.freshAt(now) }
                val detail = when {
                    id !in rank && id in evidence.resting -> "Пауза после сбоя"
                    id !in rank -> "Другая или неизвестная страна"
                    sample?.latencyMs != null -> "Путь · ${sample.latencyMs} мс · подряд ${sample.consecutiveSuccesses}"
                    sample != null -> "Путь не ответил"
                    server?.ok == true -> "Сервер отвечает · путь не проверен"
                    server != null -> "Сервер не ответил"
                    else -> "Нет свежего замера"
                }
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(
                        listOfNotNull(rank[id]?.let { "$it." }, names[id], policy.countries[id]).joinToString("  "),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
            }
        }
    }, confirmButton = { LightGuideKey("Назад", close, Modifier.fillMaxWidth()) })
}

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
        val query = search.trim()
        entries.filter { (code, label) ->
            val country = code.length == 2 && code.all { it in 'A'..'Z' }
            country && code.equals(query, true) || label.contains(query, true)
        }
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
                val index = if (search.isBlank() && chosen != null) visible.indexOfFirst { it.first == chosen } else 0
                list.scrollToItem(
                    if (index <= 0) {
                        0
                    } else if (inline) {
                        index + 1
                    } else {
                        index
                    }
                )
            }
            Column(Modifier.fillMaxWidth()) {
                if (searchable && !inline) field()
                DialogList(Modifier.fillMaxWidth().heightIn(max = 350.dp).testTag("choice_list"), state = list) {
                    if (inline) item { field() }
                    items(visible, key = { it.first }) { (id, label) ->
                        val selection = if (chosen == null) {
                            Modifier
                        } else {
                            Modifier.testTag("choice:" + id).semantics {
                                selected = id == chosen
                            }
                        }
                        InstrumentKey(
                            {
                                if (shown == search && canPick(id) && decision.close()) pick(id)
                            }, Modifier.fillMaxWidth().heightIn(min = 48.dp).then(selection),
                            enabled = enabled(id)
                        ) {
                            Text(if (id == chosen) "Выбрано · $label" else label)
                        }
                    }
                    if (visible.isEmpty()) item { Text("Совпадений нет", Modifier.padding(12.dp)) }
                }
            }
        }
    }, confirmButton = { LightGuideKey("Назад", dismiss, Modifier.fillMaxWidth()) })
}
