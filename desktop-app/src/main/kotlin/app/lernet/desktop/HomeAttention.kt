package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.RunMode
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.ConfigListWords
import app.lernet.engine.text.CoreFailureWords
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.FailoverNotice
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.ModeChangeDialog

@Composable
internal fun DesktopHome.Attention(link: ConsoleLink?, stop: () -> Unit) {
    val attention = attentionCards(link, stop)
    var attentionOpen by remember { mutableStateOf(false) }
    if (attention.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().testTag("home_attention"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (link != null) Box(link.target) { attention.first()() } else attention.first()()
            if (attention.size > 1) {
                if (attentionOpen) attention.drop(1).forEach { it() }
                InstrumentAuxKey(onClick = { attentionOpen = !attentionOpen }, modifier = Modifier.testTag("home_attention_more")) {
                    Text(if (attentionOpen) HomeWords.ATTENTION_LESS else HomeWords.attentionMore(attention.size - 1))
                }
            }
        }
    }
}

private fun DesktopHome.attentionCards(link: ConsoleLink?, stop: () -> Unit) =
    buildList<@Composable () -> Unit> {
        // Same order as the phone: the error card first, then the hold report with its buttons inside.
        if (link is ConsoleLink.Problem) {
            add { HomeFailedCard(evidence.connectionError, tunnel.message, controller, navigation.onOpenRules, library.onOpenLibrary) }
        }
        evidence.tried?.takeIf { expertControl == null }?.let { report ->
            add {
                val guard by controller.guardState.collectAsState()
                FailoverReportCard(report, trafficBoundary(mode, guard)) {
                    HoldActions(proxyMode, library.onOpenLibrary, stop)
                }
            }
        }
        changed?.let { notice ->
            add {
                FailoverNotice(notice.fromName, notice.toName, notice.groupName, vpn == VpnStatus.ONLINE) {
                    session.dismissReplacement(notice)
                }
            }
        }
        if (hasSkippedConditions(saved, selected)) add { HomeSkippedConditions(saved, selected) }
        if (changeMode != null) {
            add { PendingModeChange(controller, mode, changeMode) }
        } else if (expertControl == null && proxyMode) {
            add {
                if ((selected.modeOverride ?: saved.mode) == RunMode.FULL_VPN.name && !WindowsElevation.isElevated) {
                    HomeNote(
                        "Для VPN нужны права администратора. Сейчас доступен только прокси. Запросить права можно в настройках подключения."
                    )
                } else {
                    HomeNote(HomeWords.PROXY_NOTE)
                }
            }
        }
    }

@Composable
internal fun PendingModeChange(controller: DesktopController, mode: RunMode, request: WindowsModeApply?) {
    if (request == null) return
    var confirm by remember(request.generation, request.saved) { mutableStateOf<WindowsModeApply?>(null) }
    confirm?.let { offer ->
        ModeChangeDialog(offer.mode == RunMode.PROXY, { confirm = null }) {
            if (confirm === offer) {
                confirm = null
                controller.modes.applyMode(offer)
            }
        }
    }
    Panel(Modifier.testTag("home_mode_pending")) {
        Text(
            if (mode == RunMode.PROXY) {
                "Сейчас работает прокси. При следующем подключении включится VPN."
            } else {
                "Сейчас работает VPN. При следующем подключении включится прокси."
            }
        )
        InstrumentAuxKey({ confirm = request }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_apply_mode")) {
            Text("Применить сейчас")
        }
    }
}

/** The phone's error card: what failed, «Подробнее» with the technical line, «Повторить», «Другой конфиг», the journal. */
@Composable
private fun HomeFailedCard(
    error: ConnectionError?,
    technical: String,
    controller: DesktopController,
    onOpenRules: (String) -> Unit,
    onOpenLibrary: ((FocusRequester) -> Unit)?
) {
    val safeTechnical = remember(technical) { SecretRedactor.redact(technical) }
    val title = (error?.message ?: safeTechnical.takeIf { it.isNotBlank() && it !in plainStates })
        ?.let { UserText.clean(it, CoreFailureWords.title(it)) }?.takeIf { it.isNotBlank() } ?: HomeWords.FAILED
    val detail = safeTechnical.takeIf { it.isNotBlank() && it != title && it !in plainStates }
    val copy = LocalUserCopy.current
    var expanded by remember(error, technical) { mutableStateOf(false) }
    val onCard = ButtonDefaults.textButtonColors(contentColor = desktopColors.onErrorContainer)
    Surface(
        color = desktopColors.errorContainer, contentColor = desktopColors.onErrorContainer, shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("connection_error_card")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (detail != null) {
                InstrumentAuxKey(
                    colors = onCard,
                    onClick = { expanded = !expanded }
                ) { Text(if (expanded) HomeWords.HIDE_DETAILS else HomeWords.DETAILS) }
                if (expanded) {
                    Text(detail, fontSize = 12.sp)
                    InstrumentAuxKey(colors = onCard, onClick = {
                        controller.showMessage(if (copy(detail)) "Подробности скопированы" else "Буфер обмена недоступен")
                    }) { Text("Скопировать") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InstrumentCommand(
                    onClick = {
                        controller.dismissConnectionError()
                        controller.connect()
                    }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = desktopColors.error, contentColor = desktopColors.onError)
                ) {
                    Text(HomeWords.RETRY)
                }
                if (onOpenLibrary != null) {
                    val focus = remember { FocusRequester() }
                    InstrumentKey(
                        onClick = { onOpenLibrary(focus) },
                        modifier = Modifier.weight(1f).focusRequester(focus)
                    ) { Text(HomeWords.OTHER_CONFIG) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.routeOwnerId?.let { owner ->
                    InstrumentAuxKey(
                        colors = onCard,
                        onClick = {
                            controller.dismissConnectionError()
                            onOpenRules(owner)
                        }
                    ) { Text("Открыть правила") }
                }
                InstrumentAuxKey(colors = onCard, onClick = {
                    chooseJournalTarget(controller)
                }) { Text("Сохранить журнал") }
            }
        }
    }
}

/** A plain note in the attention zone (the phone's ProxyModeNote). */
@Composable
private fun HomeNote(text: String) {
    Surface(color = panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text, color = muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(14.dp))
    }
}

/** "Связь" shows the measured path of the member currently mounted in the slot. */

/** Words that only name the state; the home already shows the state under the button. */
internal val plainStates = setOf("Отключено", "Подключено", "Подключаемся…", "Готово к подключению")

/** One extra line under the state on the home, only when it says something the state itself does not. */
internal fun homeDetail(ui: DesktopUiState, tunnel: TunnelSnapshot, holding: Boolean): String? = when {
    holding -> null
    // As on the phone: «Подключаемся…» is enough; «Готовим/Запускаем VPN» only restated it.
    tunnel.status == TunnelStatus.STARTING -> null
    ui.changingConnection || tunnel.status == TunnelStatus.RECONNECTING ->
        ui.message.takeIf { ui.action == null && it.isNotBlank() && it !in plainStates } ?: tunnel.message.takeIf { it !in plainStates }
    tunnel.status == TunnelStatus.RUNNING && ui.reachability != TunnelReachability.VERIFIED -> ui.healthMessage
    tunnel.status == TunnelStatus.FAILED -> tunnel.message
    else -> null
}?.let { UserText.clean(it, "") }?.takeIf { it.isNotBlank() }

internal fun configCount(n: Int): String = ConfigListWords.configCount(n)

internal fun routeOwner(profile: StoredProfile): String = profile.groupId?.let { "grp_$it" } ?: profile.id

/** Mockup 10: while LerNET holds the tunnel the person can pick a config from another folder or switch VPN off. */
@Composable
private fun HoldActions(proxy: Boolean, onOpenLibrary: ((FocusRequester) -> Unit)?, stop: () -> Unit) {
    if (onOpenLibrary != null) {
        val focus = remember { FocusRequester() }
        InstrumentKey(onClick = { onOpenLibrary(focus) }, modifier = Modifier.fillMaxWidth().focusRequester(focus)) {
            Text(HomeWords.OTHER_FOLDER)
        }
    }
    InstrumentKey(onClick = stop, modifier = Modifier.fillMaxWidth()) {
        Text(if (proxy) HomeWords.TURN_OFF_PROXY else HomeWords.TURN_OFF)
    }
    if (!proxy) Text(HomeWords.TURN_OFF_NOTE, color = muted, fontSize = 12.sp, lineHeight = 16.sp)
}

private fun hasSkippedConditions(saved: StoredState, selected: StoredProfile): Boolean {
    val owner = routeOwner(selected)
    val rules = saved.rules.filter { it.profileId == owner }
    return DesktopRouteTree.platformInactiveIds(rules).isNotEmpty()
}

/** Mockup 10: a branch that depends on Android apps cannot match here; say so instead of silently skipping it. */
@Composable
private fun HomeSkippedConditions(saved: StoredState, selected: StoredProfile) {
    val owner = routeOwner(selected)
    val rules = saved.rules.filter { it.profileId == owner }
    val inactive = remember(rules) { DesktopRouteTree.platformInactiveIds(rules) }
    val top = rules.filter { it.id in inactive && it.parentId !in inactive }
    if (top.isEmpty()) return
    Panel(Modifier.testTag("skipped_conditions")) {
        Text("Пропущенные условия", fontWeight = FontWeight.SemiBold)
        top.take(5).forEach { rule ->
            Text(
                "«${rule.title.ifBlank { "Без названия" }}»: условие для Android-приложений в Windows не работает",
                fontSize = 12.sp, lineHeight = 16.sp
            )
        }
        if (top.size > 5) Text("и ещё ${top.size - 5}", color = muted, fontSize = 12.sp)
        Text(
            "Такие ветки пропускаются на этом компьютере вместе с вложенными правилами; на Android они работают.",
            color = muted, fontSize = 12.sp, lineHeight = 16.sp
        )
    }
}
