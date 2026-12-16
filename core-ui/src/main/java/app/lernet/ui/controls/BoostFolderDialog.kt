package app.lernet.ui.controls

import androidx.compose.foundation.ScrollState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostServiceStatus
import java.util.UUID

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

/** Retain the complete service under review. A folder update may reuse the ID. */
private class ServiceEdit(val original: BoostService?) {
    val service = original ?: BoostService(UUID.randomUUID().toString(), "", emptyList(), "")

    fun current(settings: FolderBoost): Boolean =
        settings.services.filter { it.id == service.id } == listOfNotNull(original)
}

private class BoostMenu {
    var inventoryOpen by mutableStateOf(false)
    var restart by mutableStateOf<BoostReview?>(null)
    var stats by mutableStateOf<ReportStart?>(null)
    var editor by mutableStateOf<ServiceEdit?>(null)
}

@Composable
private fun BoostServices(setup: BoostSetup, state: BoostActivity?, browse: () -> Unit, edit: (BoostService?) -> Unit) {
    val settings = setup.settings
    val detected = state?.discovered.orEmpty()
    val compact = detected.size > 3
    val entries = if (compact) settings.services else settings.services + detected
    entries.forEachIndexed { index, service ->
        ServiceRow(setup, state, service, service in detected, index, edit)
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
private fun ServiceRow(
    setup: BoostSetup,
    state: BoostActivity?,
    service: BoostService,
    automatic: Boolean,
    index: Int,
    edit: (BoostService) -> Unit,
) {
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
            Column(Modifier.weight(.60f)) { path.ServiceStatus(phase, setup) }
        }
    }
}

@Composable
private fun BoostServiceStatus.ServiceStatus(phase: BoostPhase, setup: BoostSetup) {
    Text(
        if (waiting) "Ждём проверки" else boostPhaseText(phase), style = MaterialTheme.typography.labelSmall,
        color = when (phase) {
            BoostPhase.BLOCKED, BoostPhase.SWITCH_ERROR -> LightGuide.problem
            BoostPhase.DEGRADED, BoostPhase.NO_RESERVE -> LightGuide.warning
            else -> LightGuide.accent
        }
    )
    profileId?.let(setup.names::get)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    val old = previousCountry
    val next = country
    if (phase == BoostPhase.RESERVE && old != null && next != null && old != next) {
        Text("$old → $next", color = LightGuide.warning, style = MaterialTheme.typography.labelSmall)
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
    val menu = remember(folderId) { BoostMenu() }
    var scopeReview by remember(folderId, setup.saved) { mutableStateOf<Boolean?>(null) }
    val panel = BoostPanel(setup, session, state, runtime)
    val apply = changes.reconnect?.takeIf { setup.canRestart(session, state) }
    val review = menu.restart
    val consent = scopeReview
    val edit = menu.editor
    val action = menu.primaryAction(panel, changes, apply)
    when {
        menu.inventoryOpen && panel.canInspectInventory -> BoostInventoryDialog(setup) { menu.inventoryOpen = false }
        review != null -> {
            val valid = apply != null && review.current(setup, session)
            BoostReconnectPrompt(review, valid, setup.readingSelection(session, state)) { menu.restart = null }
        }
        consent != null -> DiscoveryConsent(settings, consent, { scopeReview = null }, onChange)
        edit != null -> menu.EditService(edit, settings, onChange)
        menu.stats != null || changes.openSettings != null -> BoostReport(
            panel,
            onBack = { if (changes.openSettings != null) onBack() else menu.stats = null },
            onSettings = changes.openSettings,
            action = action,
            startWithDomains = menu.stats == ReportStart.AUTOMATIC,
        )
        else -> menu.Settings(
            panel, scroll, action, changes.save, onChange, { scopeReview = it }, BoostLinks(onCountries, onBack)
        )
    }
}

private fun BoostMenu.primaryAction(panel: BoostPanel, changes: BoostChanges, apply: (() -> Unit)?): BoostAction? {
    val choose = changes.choose?.takeIf { panel.setup.canChoose(panel.session) }
    return when {
        choose != null -> BoostAction(false, choose)
        apply != null -> BoostAction(true) { restart = BoostReview(panel.setup, panel.session, apply) }
        else -> null
    }
}

@Composable
private fun BoostMenu.EditService(edit: ServiceEdit, settings: FolderBoost, onChange: (FolderBoost) -> Unit) {
    val latestSettings by rememberUpdatedState(settings)
    val latestChange by rememberUpdatedState(onChange)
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
}

private class BoostLinks(val countries: () -> Unit, val back: () -> Unit)

@Composable
private fun BoostMenu.Settings(
    panel: BoostPanel,
    scroll: ScrollState,
    action: BoostAction?,
    save: () -> Unit,
    onChange: (FolderBoost) -> Unit,
    review: (Boolean) -> Unit,
    links: BoostLinks,
) {
    val setup = panel.setup
    val settings = setup.settings
    InstrumentDialog(onDismissRequest = links.back, title = { Text("Boost · ${setup.name}") }, scroll = scroll, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BoostToggle("Смена выхода по сервисам", settings.enabled, "folder-boost-toggle") {
                if (settings.enabled) onChange(settings.copy(enabled = false)) else review(false)
            }
            if (panel.showStatus) {
                Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp)) {
                    panel.Status(detailed = false, action = action)
                }
            }
            InstrumentAuxKey({ stats = ReportStart.SUMMARY }, Modifier.fillMaxWidth().testTag("folder-boost-statistics")) {
                Text("Статистика Boost")
            }
            if (settings.enabled) {
                BoostInventoryKey(setup.inventory) { inventoryOpen = true }
                BoostDiscoverySettings(setup, onChange, { review(true) }, links.countries)
            }
            BoostServices(setup, panel.state, { stats = ReportStart.AUTOMATIC }) { editor = ServiceEdit(it) }
            setup.problem?.let { Text(it, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = {
        InstrumentCommand(save, Modifier.testTag("folder-boost-save"), enabled = setup.problem == null) { Text("Сохранить") }
    }, dismissButton = { InstrumentAuxKey(links.back) { Text("Назад") } })
}

@Composable
private fun BoostToggle(text: String, checked: Boolean, tag: String, toggle: () -> Unit) {
    InstrumentToggleRow(checked, { toggle() }, Modifier.fillMaxWidth().testTag(tag)) {
        Text(text, Modifier.weight(1f))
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
