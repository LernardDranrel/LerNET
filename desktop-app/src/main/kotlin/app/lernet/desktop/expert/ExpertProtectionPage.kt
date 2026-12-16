@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.text.ExpertWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentKey

@Composable
private fun WindowsGuardPanel(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    confirm: (ExpertIntent) -> Unit,
    details: () -> Unit,
) {
    val guard = state.protection
    val available = !guard.changing && !guard.checking
    val canChange = available && !state.changingSession && state.administrator
    ExpertPanel("Системная защита Windows") {
        GuardStatus(state)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentAuxKey(
                onClick = { onIntent(ExpertIntent.InspectSystemGuard) },
                enabled = available, modifier = Modifier.testTag("guard_inspect")
            ) { Text("Проверить состояние") }
            if (!guard.systemGuardEnforced && state.workspaceReady) {
                InstrumentCommand(
                    onClick = { confirm(ExpertIntent.EnableSystemGuard) },
                    enabled = canChange && !state.expertInUse, modifier = Modifier.testTag("guard_enable")
                ) {
                    Text("Настроить защиту")
                }
            }
            if (guard.canRecover) {
                val active = guard.systemGuardEnforced
                InstrumentKey(
                    onClick = { confirm(if (active) ExpertIntent.DisableSystemGuard else ExpertIntent.RecoverSystemGuard) },
                    enabled = canChange, modifier = Modifier.testTag("guard_restore")
                ) {
                    Text(if (active) "Отключить защиту" else "Восстановить обычный доступ")
                }
            }
        }
        InstrumentAuxKey(onClick = details, modifier = Modifier.testTag("guard_details")) {
            Text("Что защищено и какие есть ограничения")
        }
    }
}

@Composable
private fun GuardStatus(state: ExpertUiState) {
    val guard = state.protection
    val status = when {
        guard.changing -> "Меняем защиту…"
        guard.checking -> "Проверяем…"
        !guard.preferenceKnown -> "Не удалось прочитать настройку"
        guard.systemGuardEnforced -> "Включена"
        guard.observed == ProtectionState.OFF -> "Выключена"
        else -> "Нет подтверждения"
    }
    Text(
        listOfNotNull(status, guard.checkedAt).joinToString(" · "), fontWeight = FontWeight.SemiBold,
        color = if (guard.systemGuardEnforced) ExpertColors.text else ExpertColors.amber
    )
    Text(guard.explanation, color = ExpertColors.text)
    if (!state.administrator) {
        Text(
            "Можно проверить состояние. Чтобы изменить защиту, открой LerNET от имени администратора.",
            color = ExpertColors.muted,
        )
    } else if (!state.workspaceReady) {
        Text(
            "Даже при ошибке рабочей области можно проверить защиту и снять системные фильтры.",
            color = ExpertColors.muted,
        )
    } else if (!guard.systemGuardEnforced && state.expertInUse) {
        Text(
            "Перед настройкой защиты останови Эксперт.", color = ExpertColors.muted,
        )
    }
    guard.failure?.let { ExpertMessage("Проверь результат", it, error = true) }
}

@Composable
internal fun ExpertProtectionPage(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    confirm: (ExpertIntent) -> Unit,
) {
    var details by remember { mutableStateOf(false) }
    var dns by remember { mutableStateOf(false) }
    var health by remember { mutableStateOf(false) }
    ExpertScrollableColumn(modifier) {
        // Audit X7: one page «Защита и DNS» — DNS and the connection checks are rows here, not items in ⋮.
        val words = ExpertWords
        WindowsGuardPanel(state, onIntent, confirm) { details = true }
        if (!state.workspaceReady) return@ExpertScrollableColumn
        ExpertPanel("") {
            ExpertLinkRow(words.DNS_ROW, words.DNS_ROW_HINT, !state.busy) { dns = true }
            ExpertLinkRow(words.HEALTH_ROW, words.HEALTH_ROW_HINT, !state.busy) { health = true }
        }
        ExpertPanel(words.SAFETY_TITLE) {
            ProtectionRow(
                "Недоступен отдельный выход", state.protection.exitFailureEnforced,
                "Для трафика, совпавшего с защищённой веткой, прямой запасной путь запрещён."
            )
            ProtectionRow(
                "DNS ядра следует правилам", state.protection.dnsFollowsPolicy,
                "Это DNS, который обрабатывает ядро. Собственный DoH приложения — отдельное шифрованное соединение, " +
                    "для него нужны правила маршрутизации самого приложения или его адреса."
            )
            ProtectionRow("IPv4 и IPv6", state.protection.ipv6Covered, "Правила должны действовать для обоих семейств адресов.")
        }
    }
    if (dns) ExpertDnsSettings(state, onIntent) { dns = false }
    if (health) ExpertHealthSettings(state, onIntent) { health = false }
    if (details) {
        RouteEditorModal(
            "Границы системной защиты",
            { details = false },
            RouteCommit({ details = false }, canSave = true, saveText = "Понятно"),
            showCancel = false,
        ) {
            ExpertMessage(
                "Когда Windows меняет путь",
                "Правила схемы действуют на трафик, который идёт через туннель. Чужой VPN может добавить более приоритетный маршрут. " +
                    "Без системной защиты часть трафика может пройти мимо туннеля: маршруты проверяются раз в две секунды. " +
                    "Включи системную защиту всего устройства, если обход туннеля должен блокироваться сразу.",
                warning = !state.protection.systemGuardEnforced,
            )
            ExpertMessage(
                "Другой VPN и корпоративная сеть",
                "Защита всего устройства может заблокировать внешние соединения другого VPN-клиента. " +
                    "Тогда его корпоративный адаптер останется в списке, но доступ через него пропадёт. " +
                    "Совместный доступ через уже подключённый VPN проверяй без этой дополнительной защиты; " +
                    "защищённые ветки внутри туннеля продолжают запрещать прямой запасной путь.",
                warning = true,
            )
            ExpertMessage(
                "Локальные связи между программами",
                "Защита всего устройства блокирует и обычные соединения с localhost. " +
                    "Сохранён только собственный канал управления LerNET. Программы с локальным сервером " +
                    "или отдельным прокси могут потерять связь до отключения этой защиты.",
                warning = true,
            )
            DomainRecognitionQualification()
        }
    }
}

@Composable
private fun ProtectionRow(title: String, enforced: Boolean, explanation: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = ExpertColors.text, fontWeight = FontWeight.Medium)
            Text(explanation, color = ExpertColors.muted, fontSize = 13.sp)
        }
        ExpertTag(if (enforced) "Подтверждено" else "Не подтверждено", if (enforced) ExpertColors.green else ExpertColors.amber)
    }
    Spacer(Modifier.height(2.dp))
}

@Composable
private fun ExpertLinkRow(title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = ExpertColors.muted, fontSize = 13.sp)
        }
        Text("›", color = ExpertColors.muted, fontSize = 20.sp)
    }
}
