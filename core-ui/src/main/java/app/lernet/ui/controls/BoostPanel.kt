package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostCoverage
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.policy.VpnStatus

/** Keep the draft, installed plan and live collector separate when explaining the current state. */
internal class BoostPanel(
    val setup: BoostSetup,
    val session: BoostSession,
    val state: BoostActivity?,
    val runtime: BoostRuntime?,
) {
    val folderId = setup.folderId
    val memberIds = setup.names.keys
    val draft = setup.draft
    val saved = setup.saved
    val starting = draft.boost.enabled && !saved.boost.enabled
    val current = state?.takeIf { it.network != null && it.pauseReason == null && !it.resetFailed && saved.boost.enabled }
    val canInspectInventory get() = setup.settings.enabled && session.savedExits != null && setup.members.isNotEmpty()
    val showStatus = draft.boost.enabled || saved.boost.enabled || needsReset()

    private fun needsReset() = state?.resetFailed == true || (state?.installed != null && state.pauseReason == null)

    val advice get() = setup.inventory?.takeIf {
        !session.expert && (it.primaryChanged || draft.boost.enabled && state?.resetFailed != true)
    }?.advice()

    fun pendingSettings(): Boolean {
        if (!draft.boost.enabled || state?.pauseReason != null || state?.installed?.matches(draft, memberIds) != false) return false
        return setup.inventory?.additional.isNullOrEmpty() && setup.inventory?.changed.isNullOrEmpty()
    }

    fun headline(action: BoostAction?): Pair<String, String> {
        val network = state?.network
        return when {
            state?.resetFailed == true -> "Не удалось снять прежнее правило" to state.pauseReason.orEmpty()
            !saved.boost.enabled && state?.installed != null && state.pauseReason == null ->
                "Выключаем Boost" to "Ждём подтверждения сброса маршрутов."
            !draft.boost.enabled && !saved.boost.enabled -> "Boost выключен" to ""
            state?.pauseReason != null -> "Boost приостановлен" to state.pauseReason.orEmpty()
            state?.installed != null && network == null -> waitingForNetwork()
            state?.installed != null && network != null -> state.runningReading(network)
            else -> startReading(action)
        }
    }

    private fun startReading(action: BoostAction?): Pair<String, String> {
        val ready = setup.inventory?.eligible ?: memberIds.size
        return when {
            !session.expert && draft.boost.enabled && ready < 2 ->
                "Недостаточно выходов" to "Нужны два конфига с самостоятельными прокси-выходами."
            action?.restart == false -> "Папка не выбрана источником" to if (session.transition() == null) {
                "Смену подключения нужно будет подтвердить отдельно."
            } else {
                "После выбора нажмите «Подключить» на пульте."
            }
            else -> session.launchReading(setup.name, folderId, memberIds.size)
        }
    }
}

@Composable
internal fun BoostPanel.Status(detailed: Boolean, action: BoostAction?) {
    val (title, detail) = headline(action)
    val signal = boostSignal(folderId, memberIds, saved, session, state)
    val color = if (starting && state?.resetFailed != true) LightGuide.warning else signal.tone
    val notice = current?.serviceSummary?.description
    val advice = this.advice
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
        CoverageNotes(state?.coverage, detailed)
        if (detailed) {
            current?.let { PendingChecks(it) }
            if (state?.traffic != null) TrafficNotes(folderId, state.network?.id, state.coverage, detail)
        }
        PendingPreferences()
    }
}

@Composable
private fun CoverageNotes(coverage: BoostCoverage?, detailed: Boolean) {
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
}

@Composable
private fun TrafficNotes(folderId: String, network: String?, coverage: BoostCoverage?, detail: String) {
    Text(
        "Считаем соединения через выходы папки, если известен домен (TCP, порт 443). " +
            "При подключении и смене сети отсчёт начинается заново.",
        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
    )
    if (coverage?.feed == BoostFeedState.LIVE && coverage.exclusions.isNotEmpty()) {
        RecentExclusions(coverage, folderId, network, detail)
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

@Composable
private fun BoostPanel.PendingPreferences() {
    if (!draft.boost.enabled && saved.boost.enabled) {
        Text("Чтобы выключить Boost, сохраните настройки папки.", style = MaterialTheme.typography.bodySmall)
    } else if (pendingSettings()) {
        Text(
            "Сейчас действуют прежние настройки. Изменения применятся при переподключении.",
            color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
        )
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
