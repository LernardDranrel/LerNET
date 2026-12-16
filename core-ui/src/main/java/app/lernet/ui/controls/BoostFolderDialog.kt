package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostCoverage
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostHistory
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostProbeDetail
import app.lernet.engine.boost.BoostProbeIndex
import app.lernet.engine.boost.BoostRange
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.boost.BoostTrafficSources
import app.lernet.engine.policy.VpnStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
private fun BoostReconnectPrompt(review: BoostReview, valid: Boolean, checking: Boolean, close: () -> Unit) {
    InstrumentDialog(
        onDismissRequest = close, title = { Text("Переподключить папку?") },
        scroll = rememberScrollState(), text = {
            Text(
                when {
                    checking -> "Сверяем выходы с библиотекой…"
                    valid ->
                        "Применим настройки «${review.setup.name}» и заново запустим подключение. " +
                            "Текущие соединения могут прерваться. Логин и пароль работающего прокси сохранятся."
                    else -> "Сеанс уже изменился. Вернитесь к настройкам и проверьте состояние Boost."
                },
            )
        }, confirmButton = {
            InstrumentCommand({
                close()
                if (valid) review.submit()
            }, Modifier.testTag("boost-reconnect-confirm"), enabled = valid) { Text("Переподключить") }
        }, dismissButton = { InstrumentAuxKey(close) { Text("Назад") } }
    )
}

@Composable
private fun DiscoveryConsent(settings: FolderBoost, more: Boolean, cancel: () -> Unit, onChange: (FolderBoost) -> Unit) {
    val expands = more || settings.discoversDomains
    InstrumentDialog(
        onDismissRequest = cancel,
        title = { Text(if (more) "Проверять другие домены?" else "Смена выходного IP") },
        scroll = rememberScrollState(), text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (expands) {
                    Text(
                        "При повторных сбоях HTTPS Boost проверит обнаруженный домен через выходы папки. Эти выходы увидят имя домена."
                    )
                }
                if (settings.services.isNotEmpty()) Text("Заданные сервисы Boost проверяет регулярно через выходы папки.")
                Text("Сервис может заметить смену публичного IP или региона и запросить повторный вход.")
                Text(
                    "Результаты HTTPS-проверок и домены хранятся на устройстве. Их можно удалить в статистике.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
        }, confirmButton = {
            InstrumentCommand({
                onChange(settings.copy(enabled = true, discoverOtherDomains = expands))
                cancel()
            }, Modifier.testTag("boost_scope_confirm")) { Text(if (more) "Разрешить" else "Включить Boost") }
        }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("boost_scope_cancel")) { Text("Отмена") } }
    )
}

@Composable
private fun BoostDiscoverySettings(
    setup: BoostSetup,
    onChange: (FolderBoost) -> Unit,
    explain: () -> Unit,
    onCountries: () -> Unit,
) {
    val settings = setup.settings
    InstrumentPlate(fasteners = true) {
        if (settings.services.isEmpty()) {
            Text("Домены определяются автоматически", style = MaterialTheme.typography.titleSmall)
            Text(
                "При повторных сбоях HTTPS Boost проверит, отвечает ли домен через резерв.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        } else {
            BoostToggle("Определять остальные домены", settings.discoversDomains, "folder-boost-discovery") {
                if (settings.discoverOtherDomains) {
                    onChange(settings.copy(discoverOtherDomains = false))
                } else {
                    explain()
                }
            }
        }
        BoostToggle("Сначала та же страна", settings.preferSameCountry, "folder-boost-country") {
            onChange(settings.copy(preferSameCountry = !settings.preferSameCountry))
        }
        if (settings.preferSameCountry) {
            val assigned = setup.members.count { it.first in setup.draft.countries }
            Text(
                if (assigned == 0) {
                    "Страны не указаны. Boost может выбрать любой подходящий резерв."
                } else {
                    "Если в той же стране нет подходящего выхода, Boost проверит другие страны."
                },
                style = MaterialTheme.typography.bodySmall
            )
            InstrumentAuxKey(onCountries, enabled = setup.members.isNotEmpty()) {
                Text(if (assigned == 0) "Указать страны выходов" else "Страны выходов · $assigned")
            }
        }
    }
}

private enum class ReportStart { SUMMARY, AUTOMATIC }

/** Keep the reviewed service, not just its ID. A folder update may reuse the ID. */
private class ServiceEdit(val original: BoostService?) {
    val service = original ?: BoostService(UUID.randomUUID().toString(), "", emptyList(), "")

    fun current(settings: FolderBoost): Boolean =
        settings.services.filter { it.id == service.id } == listOfNotNull(original)
}

@Composable
private fun BoostServices(setup: BoostSetup, state: BoostActivity?, browse: () -> Unit, edit: (BoostService?) -> Unit) {
    val settings = setup.settings
    val detected = state?.discovered.orEmpty()
    val compact = detected.size > 3
    val entries = if (compact) settings.services else settings.services + detected
    entries.forEachIndexed { index, service ->
        val automatic = service in detected
        val path = state?.services?.get(service.id)?.takeIf {
            automatic || state.installed?.services?.any { installed -> installed == service } == true
        }
        val interaction = if (automatic) {
            Modifier
        } else {
            Modifier
                .testTag("boost_service_$index").clickable(role = Role.Button) { edit(service) }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 45.dp).then(interaction).padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(service.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (automatic) "Обнаружен автоматически" else service.domains.joinToString(" · "),
                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                )
            }
            val phase = path?.phase?.takeIf { state.network != null || it == BoostPhase.PAUSED }
            if (phase != null) {
                Column(Modifier.weight(.60f)) {
                    Text(
                        if (path.waiting) "Ждём проверки" else boostPhaseText(phase), style = MaterialTheme.typography.labelSmall,
                        color = when (phase) {
                            BoostPhase.BLOCKED, BoostPhase.SWITCH_ERROR -> LightGuide.problem
                            BoostPhase.DEGRADED, BoostPhase.NO_RESERVE -> LightGuide.warning
                            else -> LightGuide.accent
                        }
                    )
                    path.profileId?.let(setup.names::get)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    val old = path.previousCountry
                    val next = path.country
                    if (phase == BoostPhase.RESERVE && old != null && next != null && old != next) {
                        Text("$old → $next", color = LightGuide.warning, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    if (compact) {
        InstrumentAuxKey(browse, Modifier.fillMaxWidth().testTag("boost_detected_services")) {
            Column(Modifier.fillMaxWidth()) {
                Text("Найдено автоматически · ${detected.size}", style = MaterialTheme.typography.titleSmall)
                Text("Найти домен, выход и статистику", style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            }
        }
    }
    InstrumentAuxKey(
        { edit(null) },
        Modifier.fillMaxWidth().testTag("folder-boost-add"), enabled = settings.services.size < FolderBoost.MAX_SERVICES
    ) {
        Text("Добавить сервис вручную")
    }
}

@Composable
internal fun BoostFolderDialog(
    folder: BoostSetup,
    runtime: BoostRuntime?,
    session: BoostSession,
    changes: BoostChanges,
    onChange: (FolderBoost) -> Unit,
    onCountries: () -> Unit,
    onBack: () -> Unit,
) {
    val state = session.current(folder.folderId, runtime?.activity?.collectAsState()?.value)
    val setup = folder.inspected(session, state)
    val settings = setup.settings
    val folderId = setup.folderId
    val scroll = rememberScrollState()
    var inventoryOpen by remember(folderId) { mutableStateOf(false) }
    var scopeReview by remember(folderId, setup.saved) { mutableStateOf<Boolean?>(null) }
    var restart by remember(folderId) { mutableStateOf<BoostReview?>(null) }
    var stats by remember(folderId) { mutableStateOf<ReportStart?>(null) }
    var editor by remember(folderId) { mutableStateOf<ServiceEdit?>(null) }
    val latestSettings by rememberUpdatedState(settings)
    val latestChange by rememberUpdatedState(onChange)
    if (inventoryOpen && settings.enabled && session.savedExits != null && setup.members.isNotEmpty()) {
        BoostInventoryDialog(setup) { inventoryOpen = false }
        return
    }
    val apply = changes.reconnect?.takeIf { setup.canRestart(session, state) }
    restart?.let { review ->
        val valid = apply != null && review.current(setup, session)
        BoostReconnectPrompt(review, valid, setup.readingSelection(session, state)) { restart = null }
        return
    }
    scopeReview?.let { more ->
        DiscoveryConsent(settings, more, { scopeReview = null }, onChange)
        return
    }
    editor?.let { edit ->
        val current = edit.current(settings)
        fun accept(next: FolderBoost) {
            if (editor !== edit || !current || latestSettings != settings) return
            editor = null
            latestChange(next)
        }
        BoostServiceDialog(
            edit.service, settings, changed = !current,
            onBack = { if (editor === edit) editor = null },
            onSave = { updated ->
                val services = if (edit.original == null) {
                    settings.services + updated
                } else {
                    settings.services.map { if (it.id == updated.id) updated else it }
                }
                accept(settings.copy(services = services))
            },
            onRemove = { accept(settings.withoutService(edit.service.id)) }
        )
        return
    }
    val choose = changes.choose?.takeIf { setup.canChoose(session) }
    val action = when {
        choose != null -> BoostAction(false, choose)
        apply != null -> BoostAction(true) { restart = BoostReview(setup, session, apply) }
        else -> null
    }
    val fromLibrary = changes.openSettings != null
    if (stats != null || fromLibrary) {
        BoostReport(
            setup, session, state, runtime,
            onBack = { if (fromLibrary) onBack() else stats = null },
            onSettings = changes.openSettings, action = action, startWithDomains = stats == ReportStart.AUTOMATIC
        )
        return
    }
    InstrumentDialog(onDismissRequest = onBack, title = { Text("Boost · ${setup.name}") }, scroll = scroll, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BoostToggle("Смена выхода по сервисам", settings.enabled, "folder-boost-toggle") {
                if (settings.enabled) onChange(settings.copy(enabled = false)) else scopeReview = false
            }
            if (settings.enabled ||
                setup.saved.boost.enabled ||
                state?.resetFailed == true ||
                state?.installed != null &&
                state.pauseReason == null
            ) {
                Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp)) {
                    BoostStatus(setup, session, state, detailed = false, action = action)
                }
            }
            InstrumentAuxKey({ stats = ReportStart.SUMMARY }, Modifier.fillMaxWidth().testTag("folder-boost-statistics")) {
                Text("Статистика Boost")
            }
            if (settings.enabled) {
                BoostInventoryKey(setup.inventory) { inventoryOpen = true }
                BoostDiscoverySettings(setup, onChange, { scopeReview = true }, onCountries)
            }
            BoostServices(setup, state, { stats = ReportStart.AUTOMATIC }) { editor = ServiceEdit(it) }
            setup.problem?.let { Text(it, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = {
        InstrumentCommand(changes.save, Modifier.testTag("folder-boost-save"), enabled = setup.problem == null) { Text("Сохранить") }
    }, dismissButton = { InstrumentAuxKey(onBack) { Text("Назад") } })
}

@Composable
private fun BoostStatus(
    setup: BoostSetup,
    session: BoostSession,
    state: BoostActivity?,
    detailed: Boolean,
    action: BoostAction? = null,
) {
    val folderId = setup.folderId
    val memberIds = setup.names.keys
    val draft = setup.draft
    val saved = setup.saved
    val network = state?.network
    val traffic = state?.traffic
    val coverage = state?.coverage
    val starting = draft.boost.enabled && !saved.boost.enabled
    val ready = setup.inventory?.eligible ?: memberIds.size
    val (title, detail) = when {
        state?.resetFailed == true -> "Не удалось снять прежнее правило" to state.pauseReason.orEmpty()
        !saved.boost.enabled && state?.installed != null && state.pauseReason == null ->
            "Выключаем Boost" to "Ждём подтверждения сброса маршрутов."
        !draft.boost.enabled && !saved.boost.enabled -> "Boost выключен" to ""
        state?.pauseReason != null -> "Boost приостановлен" to state.pauseReason.orEmpty()
        state?.installed != null && network == null -> waitingForNetwork()
        state?.installed != null && network != null -> state.runningReading(network)
        !session.expert && draft.boost.enabled && ready < 2 ->
            "Недостаточно выходов" to "Нужны два конфига с самостоятельными прокси-выходами."
        action?.restart == false -> "Папка не выбрана источником" to if (session.transition() == null) {
            "Смену подключения нужно будет подтвердить отдельно."
        } else {
            "После выбора нажмите «Подключить» на пульте."
        }
        else -> session.launchReading(setup.name, folderId, memberIds.size)
    }
    val signal = boostSignal(folderId, memberIds, saved, session, state)
    val color = if (starting && state?.resetFailed != true) LightGuide.warning else signal.tone
    val current = state?.takeIf { it.network != null && it.pauseReason == null && !it.resetFailed && saved.boost.enabled }
    val notice = current?.serviceSummary?.description
    val advice = setup.inventory?.takeIf {
        !session.expert && (it.primaryChanged || draft.boost.enabled && state?.resetFailed != true)
    }?.advice()
    Column(Modifier.fillMaxWidth().testTag("folder-boost-status"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentLamp(color)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = color)
        }
        if (notice != null) {
            Text(notice.replaceFirstChar { it.uppercaseChar() }, color = color, style = MaterialTheme.typography.bodySmall)
        }
        if (starting && action == null) {
            Text(
                if (detailed) "Вернитесь в настройки Boost и нажмите «Сохранить»." else "Сначала нажмите «Сохранить».",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (detail.isNotEmpty() && (detail != BoostSource.EXITS_CHANGED || advice == null)) {
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        if (advice != null) Text(advice, color = LightGuide.warning, style = MaterialTheme.typography.bodySmall)
        if (action != null) {
            LightGuideKey(action.label(setup.dirty), action.accept, Modifier.fillMaxWidth().testTag(action.tag))
        }
        if (coverage?.feed == BoostFeedState.RESTORING) {
            Text(
                "Ядро не передаёт список соединений. Пробуем получить его снова без переподключения.",
                style = MaterialTheme.typography.bodySmall
            )
        } else if (detailed && coverage?.interrupted == true) {
            Text(
                "В наблюдении был перерыв. Учтены только подтверждённые замеры.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
        if (detailed && current != null) PendingChecks(current)
        if (detailed && traffic != null) {
            Text(
                "Считаем соединения через выходы папки, если известен домен (TCP, порт 443). " +
                    "При подключении и смене сети отсчёт начинается заново.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
            if (coverage?.feed == BoostFeedState.LIVE && coverage.exclusions.isNotEmpty()) {
                RecentExclusions(coverage, folderId, network?.id, detail)
            }
            if (coverage?.saturated == true) {
                Text(
                    "Большой поток соединений. Часть замеров пропущена.",
                    color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                )
            } else if (coverage?.earlierOverflow == true) {
                Text(
                    "Ранее из-за нагрузки часть соединений не попала в счётчик.",
                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (!draft.boost.enabled && saved.boost.enabled) {
            Text("Чтобы выключить Boost, сохраните настройки папки.", style = MaterialTheme.typography.bodySmall)
        } else if (state?.installed?.matches(draft, memberIds) == false &&
            state.pauseReason == null &&
            draft.boost.enabled &&
            setup.inventory?.additional.isNullOrEmpty() &&
            setup.inventory?.changed.isNullOrEmpty()
        ) {
            Text(
                "Сейчас действуют прежние настройки. Изменения применятся при переподключении.",
                color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun PendingChecks(state: BoostActivity) {
    if (state.skippedChecks > 0) {
        Text(
            "Из-за полной очереди пропущено автопроверок · ${state.skippedChecks}.",
            color = LightGuide.warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("boost_skipped")
        )
    }
    if (state.expiredChecks > 0) {
        Text(
            "Снято с очереди · ${state.expiredChecks}. Срок ожидания автопроверки — 90 с.",
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("boost_expired")
        )
    }
}

private fun waitingForNetwork() = "Ждём исходную сеть" to "Проверки приостановлены."

private fun BoostActivity.runningReading(network: BoostNetwork): Pair<String, String> {
    val total = traffic
    return when (coverage?.feed) {
        BoostFeedState.SUBSCRIBING -> "Boost · ждём данные" to "Подключаем счётчик соединений."
        BoostFeedState.RESTORING -> "Восстанавливаем наблюдение" to if (total != null && total.evaluated > 0) {
            "До перерыва · с ответом ${total.replied} из ${total.evaluated}"
        } else {
            ""
        }
        BoostFeedState.LIVE, null -> "Boost запущен · ${network.label}" to when {
            total == null -> "Проверяем заданные сервисы."
            total.evaluated == 0L -> emptyTrafficReason(coverage)
            else -> "С ответом · ${total.replied}   Без ответа · ${total.unanswered}"
        }
    }
}

private fun BoostSession.launchReading(name: String, folderId: String, memberCount: Int): Pair<String, String> = when {
    status == VpnStatus.WAITING_NETWORK && selectedFolderId == folderId && !expert -> waitingForNetwork()
    memberCount < 2 -> "Недостаточно выходов" to "Нужны два конфига с самостоятельными прокси-выходами."
    expert -> "Для Boost нужен обычный режим" to if (selectedFolderId == folderId) {
        "Остановите схему в Эксперте. Затем подключитесь с папкой «$name»."
    } else {
        "Остановите схему в Эксперте. Затем выберите папку «$name» источником и подключитесь."
    }
    selectedFolderId != folderId ->
        "Папка не выбрана источником" to
            "На главном экране выберите папку «$name» целиком и подключитесь."
    status == VpnStatus.OFF || status == VpnStatus.FAILED ->
        "Нет подключения" to "Для запуска Boost подключитесь с папкой «$name»."
    status == VpnStatus.STARTING || status == VpnStatus.RECONNECTING -> "Ждём запуска Boost" to status.text
    status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED ->
        status.text to "Для запуска Boost потребуется новое подключение."
    else -> "В этом сеансе Boost не запущен" to "Папка «$name» уже выбрана. Для запуска нужно переподключиться."
}

private fun emptyTrafficReason(coverage: BoostCoverage?): String = when {
    coverage == null -> "Пока нет подходящих соединений."
    coverage.waiting > 0 -> "Ждём ответа от новых соединений."
    coverage.noDomain > 0 -> "Есть трафик на порту 443, но домен неизвестен."
    coverage.otherPath > 0 -> "Соединения идут по другим правилам или через заданные сервисы."
    else -> BoostExclusion.entries.firstOrNull { it in coverage.exclusions }?.explain()
        ?: "Пока нет подходящих соединений."
}

private fun BoostExclusion.explain(): String = when (this) {
    BoostExclusion.UDP_443 -> "Есть UDP на порту 443. В счётчик Boost входят только соединения TCP."
    BoostExclusion.OTHER_PORT -> "Есть соединения на других портах. Boost учитывает порт 443."
    BoostExclusion.UNKNOWN_EXIT -> "Не удалось однозначно определить выход для части соединений."
    BoostExclusion.INCOMPLETE -> "Ядро не указало порт или транспорт для части соединений."
    BoostExclusion.SHORT_LIVED -> "Соединение закрылось до того, как удалось подтвердить 4 секунды без ответа."
    BoostExclusion.NO_REQUEST -> "Есть соединения без передачи данных."
}

@Composable
private fun RecentExclusions(coverage: BoostCoverage, folderId: String, network: String?, shown: String) {
    val extra = BoostExclusion.entries.filter { it in coverage.exclusions }.map { it.explain() }.filterNot { it == shown }
    if (extra.isEmpty()) return
    var open by remember(folderId, network) { mutableStateOf(false) }
    InstrumentAuxKey({ open = !open }, Modifier.fillMaxWidth().testTag("boost_coverage_details")) {
        Text(if (open) "Свернуть" else "Что не вошло в счётчик · 90 с")
    }
    if (open) {
        Text("За последние 90 секунд", style = MaterialTheme.typography.labelLarge)
        extra.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            "Из-за этих соединений Boost не запускает проверку и не меняет выход.",
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun BoostToggle(text: String, checked: Boolean, tag: String, toggle: () -> Unit) {
    InstrumentToggleRow(checked, { toggle() }, Modifier.fillMaxWidth().testTag(tag)) {
        Text(text, Modifier.weight(1f))
    }
}

@Composable
internal fun BoostReport(
    setup: BoostSetup,
    session: BoostSession,
    state: BoostActivity?,
    runtime: BoostRuntime?,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
    action: BoostAction? = null,
    startWithDomains: Boolean = false,
) {
    val folderId = setup.folderId
    val members = setup.members
    val services = setup.saved.boost.services + state?.discovered.orEmpty()
    val saved = runtime?.journal?.observations?.collectAsState()?.value.orEmpty()
    val aggregate = runtime?.history?.record?.collectAsState()?.value ?: BoostHistory()
    val opening = runtime?.journal?.loading?.collectAsState()?.value == true
    val storageError = runtime?.journal?.storageError?.collectAsState()?.value == true
    val scope = rememberCoroutineScope()
    var tick by remember(runtime) { mutableLongStateOf(runtime?.nowMs() ?: System.currentTimeMillis()) }
    LaunchedEffect(runtime) {
        while (true) {
            tick = runtime?.nowMs() ?: System.currentTimeMillis()
            delay(30_000)
        }
    }
    val snapshot = remember(runtime, tick, saved) { runtime?.nowMs() ?: System.currentTimeMillis() }
    val now = remember(runtime, tick, aggregate) { runtime?.nowMs() ?: System.currentTimeMillis() }
    val history = remember(aggregate, folderId, now) { aggregate.recent(folderId, now) }
    val sources = remember(folderId, history) { BoostTrafficSources.from(folderId, history.periods, history.minutes) }
    val index = remember(folderId, services, saved, snapshot, sources) {
        BoostProbeIndex(folderId, services, saved, snapshot, sources)
    }
    val networks = index.networks
    var chosenNetwork by remember(folderId) { mutableStateOf<BoostNetwork?>(null) }
    var pinnedService by remember(folderId) { mutableStateOf<String?>(null) }
    var automaticTarget by remember(folderId) { mutableStateOf<String?>(null) }
    val observed = networks.firstOrNull { it.id == chosenNetwork?.id }
    val network = observed ?: chosenNetwork
    val active = state?.takeIf { setup.saved.boost.enabled }
    val live = remember(index, active, network?.id) { index.livePaths(active, network?.id) }
    val manual = pinnedService
    val service = if (manual != null) {
        index.targets.firstOrNull { it.key == manual }
    } else {
        index.selected(automaticTarget, network?.id)
    }
    // Keep an automatically selected target in place while new samples arrive.
    LaunchedEffect(folderId, manual, service?.key, network?.id) {
        if (manual == null && service != null && service.attempts(network?.id) > 0) automaticTarget = service.key
    }
    // The observer can deliver its final reset after Stop. Use the same session as the
    // status lamp so stale fingerprints cannot credit a replacement cassette.
    val installed = state?.takeIf { it.folderId == folderId && it.pauseReason == null }?.installed?.fingerprints
    val current = installed?.takeIf { it.isNotEmpty() } ?: savedBoostReadings(session.savedExits, index, members)
    val table = remember(index, network, members, service, current) {
        index.table(service, network?.id, members, current)
    }
    var clearing by remember(folderId) { mutableStateOf(false) }
    var clearError by remember(folderId) { mutableStateOf(false) }
    var choosing by remember(folderId) { mutableStateOf(if (startWithDomains) "automatic" else null) }
    val scroll = rememberScrollState()
    var reveal by remember(folderId) { mutableStateOf(false) }
    var openingRange by remember(folderId) { mutableStateOf(BoostRange.HOUR) }
    val inspection = runtime?.inspection
    val window = inspection?.available?.collectAsState()?.value?.takeIf {
        it.folderId == folderId &&
            active?.folderId == folderId &&
            active.traffic != null &&
            it.network == active.network &&
            (network == null || network.id == it.network.id)
    }
    var showRecent by remember(window, session.launch) { mutableStateOf(false) }
    if (showRecent && window != null) {
        val labels = remember(index, members, current) { index.labels(members, current) }
        BoostRecentDialog(inspection, window, labels) { showRecent = false }
        return
    }
    if (choosing == "exits") {
        BoostExitDetails(table.rows) { choosing = null }
        return
    }
    if (choosing == "traffic") {
        val labels = remember(index, members, current) { index.labels(members, current) }
        BoostTrafficDialog(folderId, labels, history, now, index.trafficNetworks, openingRange, network) { choosing = null }
        return
    }
    if (choosing == "clear" && runtime != null) {
        var attempt by remember { mutableStateOf(0) }
        val decision = rememberDialogDecision(folderId to attempt)
        val cancel = { if (!clearing && decision.close()) choosing = null }
        InstrumentDialog(
            onDismissRequest = cancel,
            title = { Text("Очистить историю Boost?") }, scroll = rememberScrollState(), text = {
                Text(
                    if (clearError) {
                        "Не удалось очистить историю папки «${setup.name}». Проверьте доступ к локальному хранилищу."
                    } else {
                        "Очистим график, список недавних доменов и историю проверок папки «${setup.name}» во всех сетях. " +
                            "Новая история начнётся со следующих соединений и проверок. Текущие счётчики и выбранные выходы сохранятся."
                    },
                )
            }, confirmButton = {
                key(decision) {
                    InstrumentCommand({
                        if (clearing || !decision.close()) return@InstrumentCommand
                        clearing = true
                        scope.launch {
                            clearError = !runtime.forgetHistory(folderId)
                            clearing = false
                            if (clearError) {
                                attempt++
                            } else {
                                chosenNetwork = null
                                pinnedService = null
                                automaticTarget = null
                                choosing = null
                            }
                        }
                    }, Modifier.testTag("boost_clear_confirm"), enabled = !clearing) { Text(if (clearing) "Очищаем…" else "Очистить") }
                }
            }, dismissButton = { InstrumentAuxKey(cancel, enabled = !clearing) { Text("Назад") } }
        )
        return
    }
    if (choosing == "network") {
        ChoiceSheet(
            "Исходная сеть", listOf("" to "Все сети") + networks.map { it.id to it.label },
            { choosing = null }, chosen = network?.id.orEmpty()
        ) { key ->
            chosenNetwork = networks.firstOrNull { it.id == key }
            choosing = null
        }
        return
    }
    if (choosing == "service" || choosing == "automatic") {
        val automatic = choosing == "automatic"
        val catalogue = BoostCatalogue(index, setup, current, active, automatic)
        BoostServicesDialog(catalogue, network, service?.key.takeUnless { automatic }, {
            if (automatic) onBack() else choosing = null
        }) { key, source ->
            pinnedService = key
            reveal = true
            chosenNetwork = source
            choosing = null
        }
        return
    }
    val clear: @Composable () -> Unit = {
        if (runtime != null && (history.hasHistory || index.hasSamples)) {
            InstrumentAuxKey({
                clearError = false
                choosing = "clear"
            }, Modifier.fillMaxWidth().testTag("boost-clear")) {
                Text("Очистить историю папки")
            }
        }
    }
    InstrumentDialog(
        onDismissRequest = onBack, title = { Text("Статистика Boost") }, scroll = scroll, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Папка · ${setup.name}", color = LightGuide.muted, style = MaterialTheme.typography.labelLarge)
                BoostStatus(setup, session, state, detailed = true, action = action)
                if (history.hasHistory) {
                    BoostTrafficKey(folderId, network, index.trafficNetworks.size > 1, history, now) { range ->
                        openingRange = range
                        choosing = "traffic"
                    }
                }
                if (window != null) {
                    key(window) {
                        val disclosure = rememberDialogDecision()
                        InstrumentAuxKey(
                            disclosure.once { showRecent = true }, Modifier.fillMaxWidth().testTag("boost_recent_open")
                        ) { Text("Показать домены за 90 с") }
                    }
                }
                Text("HTTPS-проверки · последние 24 часа", color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
                if (opening) {
                    Text("Открываем историю проверок…", color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
                    return@Column
                }
                if (storageError) {
                    Text(
                        "Часть истории доступна только в текущем сеансе. Проверьте доступ к локальному хранилищу.",
                        color = LightGuide.warning
                    )
                }
                if (service == null && manual != null && index.targets.isNotEmpty()) {
                    InstrumentPlate {
                        Text("Выбранного сервиса больше нет в истории за сутки.", color = LightGuide.warning)
                        InstrumentAuxKey({ choosing = "service" }, Modifier.fillMaxWidth().testTag("boost_report_service")) {
                            Text("Выбрать другой сервис")
                        }
                    }
                    clear()
                    return@Column
                }
                if (service == null) {
                    InstrumentPlate {
                        Text("Проверок пока нет", style = MaterialTheme.typography.titleSmall)
                        if (remember(history) { history.periods.any { it.counts.replied > 0 } }) {
                            Text("Обычные ответы видны на графике.", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "Если за 90 с два подключения к домену ждут ответа по 4 с или дольше, Boost проверит его по HTTPS.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Для регулярных проверок добавьте сервис вручную.", color = LightGuide.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    clear()
                    return@Column
                }
                val position = if (reveal) {
                    Modifier.onGloballyPositioned { layout ->
                        val top = layout.positionInParent().y.toInt()
                        reveal = false
                        scope.launch { scroll.scrollTo(top) }
                    }
                } else {
                    Modifier
                }
                InstrumentAuxKey({ choosing = "service" }, Modifier.fillMaxWidth().testTag("boost_report_service").then(position)) {
                    Column(Modifier.fillMaxWidth()) {
                        if (index.targets.size > 1) {
                            Text(
                                "Сервисы и выходы · ${index.targets.size}",
                                style = MaterialTheme.typography.labelSmall, color = LightGuide.muted
                            )
                        }
                        Text(service.label)
                        CurrentBoostPath(live[service.key], setup.names)
                    }
                }
                if (service.previous) {
                    Text(
                        "История прежнего адреса. Его больше нет в списке заданных сервисов.",
                        color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                    )
                }
                InstrumentAuxKey(
                    { choosing = "network" },
                    Modifier.fillMaxWidth().testTag("boost_report_network"),
                    enabled = networks.isNotEmpty() || network != null
                ) {
                    Text(network?.label ?: "Все сети")
                }
                if (network != null && observed == null) {
                    Text(
                        "За сутки в этой сети нет проверок. Можно выбрать другую сеть.",
                        style = MaterialTheme.typography.bodyMedium, color = LightGuide.warning
                    )
                    clear()
                    return@Column
                }
                InstrumentPlate {
                    BoostReadingsTable(table)
                    if (table.hiddenEmpty > 0) {
                        Text(
                            "Без замеров · ${table.hiddenEmpty}",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    }
                }
                if (table.rows.size > 12 || table.rows.any { it.counts.attempts > it.counts.replies }) {
                    InstrumentKey(
                        { choosing = "exits" },
                        Modifier.fillMaxWidth().testTag("boost_report_exits")
                    ) {
                        Text("Все выходы с замерами · ${table.rows.count { it.counts.attempts > 0 }}")
                    }
                }
                table.mostReplies?.let { row ->
                    Text(
                        "Выше доля ответов у «${row.label}» · ${row.counts.replies} из ${row.counts.attempts}.",
                        modifier = Modifier.testTag("boost_report_comparison"), color = LightGuide.accent,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text("Сравнили выходы с пятью и более проверками в одной сети.", style = MaterialTheme.typography.bodySmall)
                }
                if (table.splitNetworks) {
                    Text(
                        "Выберите одну сеть, чтобы сравнить выходы в одинаковых условиях.",
                        color = LightGuide.accent, style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    "Ответы / проверки. Отклик — медиана успешных замеров.", color = LightGuide.muted,
                    style = MaterialTheme.typography.bodySmall
                )
                if (saved.size >= BoostJournal.MAX_ENTRIES) {
                    Text(
                        "Хранятся последние ${BoostJournal.MAX_ENTRIES} проверок всех папок. Период может быть короче суток.",
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
                    )
                }
                if (table.latest.isNotEmpty()) ProbeDetails(table.latest)
                clear()
            }
        }, confirmButton = { InstrumentAuxKey(onBack) { Text(if (onSettings == null) "Назад" else "Закрыть") } },
        dismissButton = if (onSettings == null) {
            null
        } else {
            (
                {
                    InstrumentAuxKey(onSettings, Modifier.testTag("boost_report_settings")) { Text("Настроить") }
                }
                )
        }
    )
}

@Composable
private fun ProbeDetails(filtered: List<BoostProbeDetail>) {
    var expanded by remember { mutableStateOf(false) }
    InstrumentAuxKey({ expanded = !expanded }, Modifier.fillMaxWidth().testTag("boost-recent")) {
        Text(if (expanded) "Свернуть проверки" else "Последние проверки · ${minOf(12, filtered.size)}")
    }
    if (expanded) {
        val format = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
        filtered.forEach { sample ->
            val result = sample.resultText()
            Text(
                "${format.format(Date(sample.atMs))} · ${sample.label} · $result",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(sample.network, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal fun boostPhaseText(phase: BoostPhase): String = when (phase) {
    BoostPhase.OBSERVING -> "Наблюдаем"
    BoostPhase.CHECKING -> "Проверяем"
    BoostPhase.ONLINE -> "На линии"
    BoostPhase.RESERVE -> "Резерв"
    BoostPhase.DEGRADED -> "Проверяем сбой"
    BoostPhase.BLOCKED -> "Выходы недоступны"
    BoostPhase.NO_RESERVE -> "Нет проверенного резерва"
    BoostPhase.SWITCH_ERROR -> "Смена не подтверждена"
    BoostPhase.PAUSED -> "Выключен"
}
