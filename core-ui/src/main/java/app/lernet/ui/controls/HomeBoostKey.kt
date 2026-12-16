package app.lernet.ui.controls

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostServiceSummary
import app.lernet.engine.policy.VpnStatus

private enum class Page { READINGS, SETTINGS }

internal data class BoostSignal(
    val label: String,
    val tone: Color,
    val opensReport: Boolean = false,
    val spoken: String = label,
)

/** Only the attached plan may light the lamp. The folder preference alone is a request. */
internal fun boostSignal(
    folderId: String,
    memberIds: Set<String>,
    settings: FolderConnection,
    session: BoostSession,
    activity: BoostActivity?,
): BoostSignal {
    val state = session.current(folderId, activity)
    val transition = session.transition()
    val installed = state?.installed
    return when {
        state?.resetFailed == true -> BoostSignal(
            "сбой сброса", LightGuide.problem, spoken = "Не удалось снять прежнее правило",
        )
        !settings.boost.enabled -> disabledSignal(state)
        memberIds.size < 2 -> BoostSignal("нужен резерв", LightGuide.warning)
        session.expert -> BoostSignal("не запущен", LightGuide.muted, spoken = "В Эксперте Boost не запущен")
        session.selectedFolderId != folderId -> BoostSignal("не выбрана", LightGuide.muted)
        // A configured folder keeps its history while stopped. Never light it with a previous session's counters.
        transition != null -> session.transitionSignal(transition)
        state?.pauseReason != null -> BoostSignal("пауза", LightGuide.warning)
        installed == null -> BoostSignal("не запущен", LightGuide.warning)
        !installed.matches(settings, memberIds) -> BoostSignal("есть правки", LightGuide.warning)
        state.network == null -> BoostSignal("ждём сеть", LightGuide.muted, opensReport = true)
        else -> runningSignal(state)
    }
}

private fun disabledSignal(state: BoostActivity?): BoostSignal =
    if (state?.installed != null && state.pauseReason == null) {
        BoostSignal("выключаем…", LightGuide.warning)
    } else {
        BoostSignal("выкл.", LightGuide.muted)
    }

private fun BoostSession.transitionSignal(transition: String) = BoostSignal(
    transition, LightGuide.muted,
    opensReport = when (status) {
        VpnStatus.OFF, VpnStatus.FAILED, VpnStatus.WAITING_NETWORK -> true
        else -> false
    },
)

private fun runningSignal(state: BoostActivity): BoostSignal {
    val group = state.serviceSummary
    val traffic = state.traffic
    return when (group.state) {
        BoostServiceSummary.State.SWITCH_ERROR -> BoostSignal("сбой смены", LightGuide.problem, true)
        BoostServiceSummary.State.BLOCKED -> BoostSignal("нет выхода", LightGuide.warning, true)
        BoostServiceSummary.State.NO_RESERVE -> BoostSignal("нет резерва", LightGuide.warning, true)
        BoostServiceSummary.State.CHECKING -> BoostSignal("проверка", LightGuide.accent, true)
        BoostServiceSummary.State.RESERVE -> BoostSignal("на резерве · ${group.reserves}", LightGuide.success, true)
        BoostServiceSummary.State.NORMAL -> when {
            state.coverage?.feed == BoostFeedState.SUBSCRIBING -> BoostSignal("ждём данные", LightGuide.muted, true)
            state.coverage?.feed == BoostFeedState.RESTORING -> BoostSignal(
                "нет данных", LightGuide.warning, true, "Восстанавливаем наблюдение",
            )
            traffic != null && traffic.evaluated > 0 -> {
                val text = "С ответом ${traffic.replied} из ${traffic.evaluated}"
                // Keep the seat and the change key still even as counters grow.
                val label = if (traffic.evaluated <= 99_999) "${traffic.replied}/${traffic.evaluated}" else "наблюдаем"
                BoostSignal(label, LightGuide.accent, true, text)
            }
            group.allOnline -> BoostSignal("есть ответ", LightGuide.success, true)
            else -> BoostSignal("наблюдаем", LightGuide.accent, true)
        }
    }
}

internal fun BoostSession.transition(): String? = when (status) {
    VpnStatus.OFF, VpnStatus.FAILED -> "при старте"
    VpnStatus.STARTING, VpnStatus.RECONNECTING -> "запуск…"
    VpnStatus.WAITING_NETWORK -> "ждём сеть"
    VpnStatus.STOPPING, VpnStatus.STOP_FAILED -> "остановка"
    VpnStatus.CHECKING, VpnStatus.ONLINE, VpnStatus.RETRYING, VpnStatus.NO_REPLY,
    VpnStatus.RESERVE_WAIT, VpnStatus.NO_CONFIG, VpnStatus.JAMMED, VpnStatus.ALL_SILENT -> null
}

internal fun BoostSession.current(folderId: String, activity: BoostActivity?): BoostActivity? =
    activity?.takeIf { !expert && selectedFolderId == folderId && it.folderId == folderId && transition() == null }

/** Keep the open sheet with its folder, outside the movable and resizable cassette bay. */
@Composable
fun homeBoostSlot(
    folder: FolderSource,
    folderId: String,
    session: BoostSession,
    runtime: BoostRuntime?,
    save: (swap: Boolean, policy: FolderConnection, reconnect: Boolean) -> Boolean,
): @Composable (Modifier) -> Unit {
    val name = folder.name
    val members = folder.members
    val connection = folder.initial
    var page by remember(folderId) { mutableStateOf<Page?>(null) }
    val ids = remember(members) { members.mapTo(mutableSetOf()) { it.first } }
    val observation = runtime?.activity?.collectAsState()
    when (page) {
        Page.READINGS -> {
            val attached = session.current(folderId, observation?.value)
            BoostReport(
                BoostPanel(BoostSetup(name, folderId, members, connection).inspected(session, attached), session, attached, runtime),
                onBack = { page = null }, onSettings = { page = Page.SETTINGS }, startWithDomains = false,
            )
        }
        Page.SETTINGS -> FolderConnectionDialog(
            folder,
            session = FolderSession(folderId = folderId, boostRuntime = runtime, boostSession = session),
            initialPage = FolderPage.BOOST,
            applyNow = { swap, policy -> if (save(swap, policy, true)) page = null },
            close = { page = null },
            save = { swap, policy -> if (save(swap, policy, false)) page = null },
        )
        null -> Unit
    }
    return { modifier ->
        val signal = boostSignal(folderId, ids, connection, session, observation?.value)
        InstrumentAuxKey(
            { page = if (signal.opensReport && runtime != null) Page.READINGS else Page.SETTINGS },
            modifier.heightIn(min = 40.dp).testTag("home_boost")
                .semantics { stateDescription = signal.spoken }
        ) {
            InstrumentLamp(signal.tone)
            Spacer(Modifier.width(6.dp))
            Text("Boost · ${signal.label}", style = MaterialTheme.typography.labelMedium)
        }
    }
}
