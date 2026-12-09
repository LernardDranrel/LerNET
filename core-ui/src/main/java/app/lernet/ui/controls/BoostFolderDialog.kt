package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostCounts
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostRuntime
import java.util.UUID

@Composable
internal fun BoostFolderDialog(
    name: String,
    folderId: String,
    members: List<Pair<String, String>>,
    connection: FolderConnection,
    runtime: BoostRuntime?,
    onChange: (FolderBoost) -> Unit,
    onCountries: () -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    val settings = connection.boost
    var confirm by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<BoostService?>(null) }
    val state = runtime?.activity?.collectAsState()?.value?.takeIf { it.folderId == folderId }
    val names = members.toMap()
    if (confirm) {
        ExpertFormDialog(onDismissRequest = { confirm = false }, title = { Text("Смена выходного IP") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (settings.discoversDomains)
                    "После повторных сбоев соединений Boost проверяет обнаруженные HTTPS-домены через выходы папки."
                else "Boost отправляет HTTPS-проверки на указанные вами адреса через выходы папки.")
                Text("При смене выхода сервис может заметить другой публичный IP или регион и запросить повторный вход либо проверку безопасности.")
            }
        }, confirmButton = {
            InstrumentCommand({ onChange(settings.copy(enabled = true)); confirm = false }) { Text("Включить Boost") }
        }, dismissButton = { InstrumentAuxKey({ confirm = false }) { Text("Отмена") } })
        return
    }
    editor?.let { current ->
        BoostServiceDialog(current, settings.services, onBack = { editor = null }, onSave = { updated ->
            val stored = settings.services.any { it.id == updated.id }
            val services = if (stored) settings.services.map { if (it.id == updated.id) updated else it } else settings.services + updated
            onChange(settings.copy(services = services))
            editor = null
        }, onRemove = {
            onChange(settings.copy(services = settings.services.filterNot { it.id == current.id }))
            editor = null
        })
        return
    }
    if (stats) {
        BoostReport(folderId, members, settings.services + state?.discovered.orEmpty(), runtime, onBack = { stats = false })
        return
    }
    val problem = settings.validationError()
    ExpertFormDialog(onDismissRequest = onBack, title = { Text("Boost · $name") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            InstrumentPlate(fasteners = true) {
                BoostToggle("Смена выхода по сервисам", settings.enabled, "folder-boost-toggle") {
                    if (settings.enabled) onChange(settings.copy(enabled = false)) else confirm = true
                }
                if (settings.enabled) {
                    if (settings.services.isEmpty()) {
                        Text("Домены определяются автоматически", style = MaterialTheme.typography.titleSmall)
                        Text("При повторных сбоях HTTPS Boost проверит, отвечает ли домен через резерв.",
                            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        BoostToggle("Определять остальные домены", settings.discoversDomains, "folder-boost-discovery") {
                            onChange(settings.copy(discoverOtherDomains = !settings.discoverOtherDomains))
                        }
                    }
                    BoostToggle("Сначала та же страна", settings.preferSameCountry, "folder-boost-country") {
                        onChange(settings.copy(preferSameCountry = !settings.preferSameCountry))
                    }
                    Text("При отсутствии подходящего выхода доступен резерв другой страны.", style = MaterialTheme.typography.bodySmall)
                    if (settings.preferSameCountry) InstrumentAuxKey(onCountries, enabled = members.isNotEmpty()) {
                        Text("Страны выходов · ${connection.countries.size}")
                    }
                }
            }
            if (settings.enabled) {
                val instruction = when {
                    members.size < 2 -> "Для Boost нужны два конфига с самостоятельными прокси-выходами."
                    state?.pauseReason != null -> state.pauseReason.orEmpty()
                    state == null -> "Выберите папку источником в режиме VPN и подключитесь."
                    state.network == null -> "Ждём исходную сеть. Проверки приостановлены."
                    else -> state.network?.label.orEmpty()
                }
                Text(instruction, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                Text("Изменения списка сервисов и параметров резерва действуют со следующего подключения.", color = LightGuide.muted,
                    style = MaterialTheme.typography.bodySmall)
            }
            val detected = state?.discovered.orEmpty()
            if (settings.enabled && settings.discoversDomains && state?.network != null && detected.isEmpty()) {
                Text("Наблюдаем за соединениями папки", color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
            }
            (settings.services + detected).forEach { service ->
                val automatic = service in detected
                val path = state?.services?.get(service.id)
                val interaction = if (automatic) Modifier else Modifier.clickable { editor = service }
                Row(Modifier.fillMaxWidth().heightIn(min = 45.dp).then(interaction).padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(service.name, style = MaterialTheme.typography.titleSmall)
                        Text(if (automatic) "Обнаружен автоматически" else service.domains.joinToString(" · "),
                            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    val phase = path?.phase?.takeIf { state.network != null || it == BoostPhase.PAUSED }
                    if (phase != null) Column(Modifier.weight(.60f)) {
                        Text(boostPhaseText(phase), style = MaterialTheme.typography.labelSmall,
                            color = when (phase) {
                                BoostPhase.BLOCKED, BoostPhase.SWITCH_ERROR -> LightGuide.problem
                                BoostPhase.DEGRADED, BoostPhase.NO_RESERVE -> LightGuide.warning
                                else -> LightGuide.accent
                            })
                        path.profileId?.let(names::get)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        val old = path.previousCountry
                        val next = path.country
                        if (phase == BoostPhase.RESERVE && old != null && next != null && old != next)
                            Text("$old → $next", color = LightGuide.warning, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            InstrumentAuxKey({ editor = BoostService(UUID.randomUUID().toString(), "", emptyList(), "") },
                Modifier.fillMaxWidth().testTag("folder-boost-add"), enabled = settings.services.size < FolderBoost.MAX_SERVICES) {
                Text("Добавить сервис вручную")
            }
            InstrumentAuxKey({ stats = true }, Modifier.fillMaxWidth().testTag("folder-boost-statistics")) { Text("Статистика Boost") }
            if (problem != null) Text(problem, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        InstrumentCommand(onSave, Modifier.testTag("folder-boost-save"), enabled = problem == null) { Text("Сохранить") }
    }, dismissButton = { InstrumentAuxKey(onBack) { Text("Назад") } })
}

@Composable
private fun BoostToggle(text: String, checked: Boolean, tag: String, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag(tag).clickable(role = Role.Switch, onClick = toggle)
        .semantics { toggleableState = ToggleableState(checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        InstrumentSwitch(checked, onCheckedChange = null)
    }
}

@Composable
private fun BoostServiceDialog(
    service: BoostService, saved: List<BoostService>, onBack: () -> Unit,
    onSave: (BoostService) -> Unit, onRemove: () -> Unit,
) {
    var name by remember(service.id) { mutableStateOf(service.name) }
    var domains by remember(service.id) { mutableStateOf(service.domains.joinToString("\n")) }
    var address by remember(service.id) { mutableStateOf(service.probeUrl) }
    val draft = BoostService.draft(service.id, name, domains, address)
    val duplicate = draft?.domains.orEmpty().any { domain -> saved.any { it.id != service.id && domain in it.domains } }
    ExpertFormDialog(onDismissRequest = onBack, title = { Text(if (service.name.isEmpty()) "Новый сервис" else service.name) }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            InstrumentField(name, { name = it }, Modifier.fillMaxWidth().testTag("boost-service-name"), singleLine = true,
                label = { Text("Название") })
            InstrumentField(domains, { domains = it }, Modifier.fillMaxWidth().testTag("boost-service-domains"), minLines = 2, maxLines = 6,
                label = { Text("Домены и их поддомены") }, placeholder = { Text("video.example") },
                supportingText = { Text("По одному домену в строке или через запятую.") }, isError = duplicate)
            InstrumentField(address, { address = it }, Modifier.fillMaxWidth().testTag("boost-service-url"), singleLine = true,
                label = { Text("HTTPS-адрес проверки") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                supportingText = { Text("По умолчанию — HTTPS на первом домене. Адрес должен принадлежать этому сервису.") })
            if (duplicate) Text("Домен уже используется другим сервисом.", color = LightGuide.problem)
            else if (name.isNotBlank() && domains.isNotBlank() && draft == null)
                Text("Проверьте домены и HTTPS-адрес. Здесь не нужны логин или параметры запроса.", color = LightGuide.problem)
            if (saved.any { it.id == service.id }) InstrumentAuxKey(onRemove) { Text("Удалить из папки") }
        }
    }, confirmButton = { InstrumentCommand({ draft?.let(onSave) }, enabled = draft != null && !duplicate) { Text("Готово") } },
        dismissButton = { InstrumentAuxKey(onBack) { Text("Отмена") } })
}

@Composable
private fun BoostReport(
    folderId: String, members: List<Pair<String, String>>, services: List<BoostService>, runtime: BoostRuntime?, onBack: () -> Unit,
) {
    val saved = runtime?.journal?.observations?.collectAsState()?.value.orEmpty()
    val storageError = runtime?.journal?.storageError?.collectAsState()?.value == true
    val history = remember(saved, folderId) { BoostJournal.recent(saved, System.currentTimeMillis()).filter { it.folderId == folderId } }
    val choices = (services + history.asReversed().mapNotNull { sample ->
        sample.automaticDomain?.let { BoostService(sample.serviceId, it, listOf(it), sample.probeUrl) }
    }).distinctBy { it.id }
    val networks = history.asReversed().map { it.network }.distinctBy { it.id }
    var networkId by remember { mutableStateOf("") }
    var serviceId by remember { mutableStateOf(choices.firstOrNull()?.id.orEmpty()) }
    var choosing by remember { mutableStateOf<String?>(null) }
    if (choosing == "network") {
        ChoiceSheet("Исходная сеть", listOf("" to "Все сети") + networks.map { it.id to it.label }, { choosing = null }) {
            networkId = it
            choosing = null
        }
        return
    }
    if (choosing == "service") {
        ChoiceSheet("Сервис", choices.map { it.id to it.name }, { choosing = null }) {
            serviceId = it
            choosing = null
        }
        return
    }
    val service = choices.firstOrNull { it.id == serviceId } ?: choices.firstOrNull()
    val readings = history.filter { service != null && it.serviceId == service.id && it.probeUrl == service.probeUrl &&
        (networkId.isEmpty() || it.network.id == networkId) }.groupBy { it.profileId }
    ExpertFormDialog(onDismissRequest = onBack, title = { Text("Статистика Boost") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            InstrumentAuxKey({ choosing = "service" }, Modifier.fillMaxWidth(), enabled = service != null) { Text(service?.name ?: "Пока нет доменов с замерами") }
            InstrumentAuxKey({ choosing = "network" }, Modifier.fillMaxWidth()) { Text(networks.firstOrNull { it.id == networkId }?.label ?: "Все сети") }
            Text("HTTPS · последние 24 часа", color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
            InstrumentPlate {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Конфиг", Modifier.weight(1.5f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                    Text("Ответы", Modifier.weight(1.05f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                    Text("Сбои", Modifier.weight(.9f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                    Text("Отклик", Modifier.weight(1.15f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                }
                members.forEach { (id, name) ->
                    val count = BoostCounts.of(readings[id].orEmpty())
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.5f)) {
                            Text(name, style = MaterialTheme.typography.bodySmall)
                            when (count.attempts) {
                                0 -> Text("Нет замеров", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                                in 1..4 -> Text("Мало данных", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text(if (count.attempts == 0) "—" else "${count.replies} / ${count.attempts}", Modifier.weight(1.05f), style = MaterialTheme.typography.bodySmall,
                            color = if (count.attempts > 0 && count.replies == 0) LightGuide.problem else LightGuide.accent)
                        Text(if (count.attempts == 0) "—" else "${count.timeouts} / ${count.attempts - count.replies - count.timeouts}",
                            Modifier.weight(.9f), style = MaterialTheme.typography.bodySmall)
                        Text(count.medianMs?.let { "$it мс" } ?: "—", Modifier.weight(1.15f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (storageError) Text("Часть истории доступна только в текущем сеансе. Проверьте доступ к локальному хранилищу.", color = LightGuide.warning)
            Text("Ответы / проверки. Сбои: таймауты / другие ошибки. Отклик — медиана замеров.", color = LightGuide.muted,
                style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { InstrumentAuxKey(onBack) { Text("Назад") } })
}

private fun boostPhaseText(phase: BoostPhase): String = when (phase) {
    BoostPhase.OBSERVING -> "Наблюдаем"
    BoostPhase.CHECKING -> "Проверяем"
    BoostPhase.ONLINE -> "На линии"
    BoostPhase.RESERVE -> "Резерв"
    BoostPhase.DEGRADED -> "Проверяем сбой"
    BoostPhase.BLOCKED -> "Выходы недоступны"
    BoostPhase.NO_RESERVE -> "Резерв не ответил"
    BoostPhase.SWITCH_ERROR -> "Смена не подтверждена"
    BoostPhase.PAUSED -> "Выключен"
}
