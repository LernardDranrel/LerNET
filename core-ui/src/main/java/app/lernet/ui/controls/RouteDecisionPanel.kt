package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyPreviewCandidate
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyRuleCheck
import app.lernet.routing.policy.VpnEntryDecision

/** The same compiled step number as the decision trace, including skipped rules. */
fun possibleRouteLabel(option: PolicyPreviewCandidate, target: String, title: (String) -> String?): String {
    val rule = option.rule
    val path = rule.nodeIds.mapNotNull(title).filter(String::isNotBlank).joinToString(" › ")
        .ifBlank { if (rule.nodeIds.isEmpty()) "По умолчанию" else "Без названия" }
    return "Шаг ${option.ruleIndex + 1} · $path → $target"
}

/** Displays only compared field names. Neither the host list nor the application's identity becomes a UI log. */
@Composable
fun RouteDecisionButton(preview: PolicyRoutePreview, title: (String) -> String? = { null }) {
    val trace = preview.trace ?: return
    var show by remember(preview) { mutableStateOf(false) }
    InstrumentAuxKey({ show = true }, Modifier.fillMaxWidth().testTag("route_decision_open")) {
        Text("Как выбран путь · " + trace.checked + " из " + trace.total)
    }
    if (show) RouteDecisionDialog(preview, title) { show = false }
}

@Composable
internal fun RouteDecisionDialog(
    preview: PolicyRoutePreview,
    title: (String) -> String?,
    summary: String? = null,
    close: () -> Unit
) {
    val trace = preview.trace ?: return
    val selected = preview.selected?.ruleIndex
    InstrumentDialog(close, title = { Text("Как выбран путь") }, text = {
        DialogList(
            Modifier.fillMaxWidth().testTag("route_decision").heightIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                summary?.let { Text(it, color = LightGuide.accent, modifier = Modifier.testTag("route_decision_summary")) }
                preview.beforeBoard?.let { priority ->
                    Text(
                        when (priority) {
                            VpnEntryDecision.EXCLUDED_PACKAGE ->
                                "Android оставит трафик приложения вне VPN. Изменить это можно в разделе «Приложения через VPN»."
                            VpnEntryDecision.DNS ->
                                "Порт 53 и распознанные запросы DNS перехватываются до правил приложений и обрабатываются настройками DNS."
                            VpnEntryDecision.LOCAL_ADDRESS ->
                                "Локальный адрес идёт напрямую. Активное условие сети подключения в схеме отменяет это правило."
                            VpnEntryDecision.DIRECT_PROGRAM ->
                                "Программа выходит напрямую по имени файла. Проверьте раздел «Программы через VPN» и регистр букв."
                        },
                        color = LightGuide.warning, modifier = Modifier.testTag("route_decision_priority")
                    )
                    Text("Ниже — как сработала бы сама схема.", style = MaterialTheme.typography.titleSmall)
                }
                Text(
                    "Расчёт по схеме, без сетевых запросов. Проверено правил · " + trace.checked + " из " + trace.total,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (preview.missingFacts.isNotEmpty()) {
                    Text("Выход по схеме пока не определён. Более ранняя ветка может изменить путь.", color = LightGuide.warning)
                    Text("Нужны данные · " + preview.missingFacts.joinToString(), style = MaterialTheme.typography.bodySmall)
                }
                if (trace.inactive.isNotEmpty()) {
                    val named = trace.inactive.mapNotNull(title).filter(String::isNotBlank).take(4)
                    Text(
                        "На этом устройстве не участвуют · " + trace.inactive.size +
                            if (named.isNotEmpty()) "\n" + named.joinToString() else "",
                        Modifier.testTag("route_decision_inactive"), color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            itemsIndexed(trace.rules, key = { _, check -> check.ruleIndex }) { index, rule ->
                if (index == trace.rules.lastIndex && trace.omitted > 0) {
                    Text(
                        "В сводке пропущено · " + trace.omitted + ". Все эти правила учтены.", color = LightGuide.muted
                    )
                }
                RuleCheckLine(rule, title, rule.ruleIndex == selected)
            }
            if (trace.total > trace.checked) {
                item {
                    Text(
                        "Дальше проверять не нужно. Ниже по приоритету осталось правил · " + (trace.total - trace.checked),
                        Modifier.testTag("route_decision_stop"), style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
            }
        }
    }, confirmButton = { InstrumentCommand(close, Modifier.testTag("route_decision_close")) { Text("К результату") } })
}

@Composable
private fun RuleCheckLine(rule: PolicyRuleCheck, title: (String) -> String?, selected: Boolean) {
    val label = rule.displayLabel(title)
    val status = when {
        selected -> "Определяет путь"
        rule.result == PolicyMatchResult.UNKNOWN -> "Недостаточно данных"
        rule.result == PolicyMatchResult.NO_MATCH -> "Не совпало"
        else -> "Сработает, если не подойдёт предыдущая ветка"
    }
    var details by remember { mutableStateOf(false) }
    val fields = rule.fields.map { fieldName(it.field) }.distinct()
    val light = when {
        selected -> LightGuide.phosphor
        rule.result != PolicyMatchResult.NO_MATCH -> LightGuide.warning
        else -> LightGuide.muted
    }
    InstrumentPlate(
        Modifier.testTag("route_decision_rule_" + rule.ruleIndex)
            .clickable(enabled = fields.isNotEmpty(), role = Role.Button) { details = !details }
            .semantics { if (fields.isNotEmpty()) stateDescription = if (details) "Раскрыто" else "Свёрнуто" }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            InstrumentLamp(light)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (fields.isNotEmpty()) Text(if (details) "−" else "+", color = LightGuide.muted)
        }
        Text(status, style = MaterialTheme.typography.bodyMedium, color = light)
        if (!details) {
            if (fields.isNotEmpty()) Text(fields.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        } else {
            RuleComparisons(rule)
        }
    }
}

private val fieldLabels = mapOf(
    "domain" to "Домен",
    "domain_suffix" to "Суффикс домена",
    "domain_keyword" to "Часть домена",
    "ip_cidr" to "IP назначения",
    "source_ip_cidr" to "IP источника",
    "ip_is_private" to "Частный адрес",
    "source_ip_is_private" to "Частный источник",
    "package_name" to "Приложение",
    "process_name" to "Процесс",
    "process_path" to "Полный путь программы",
    "rule_set" to "Набор правил",
    "network" to "Транспорт",
    "protocol" to "Протокол",
    "port" to "Порт назначения",
    "port_range" to "Порт назначения",
    "source_port" to "Порт источника",
    "source_port_range" to "Порт источника",
    ConnectionNetworkSelector.FIELD to "Сеть подключения",
)

private fun fieldName(key: String) = fieldLabels[key] ?: "Другое условие"

@Composable
private fun RuleComparisons(rule: PolicyRuleCheck) {
    PrintedDivider()
    Text(
        "Отдельные проверки до отрицания и связок «И» и «ИЛИ»",
        color = LightGuide.muted,
        style = MaterialTheme.typography.bodySmall
    )
    rule.fields.forEach { field ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(fieldName(field.field), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(
                when (field.result) {
                    PolicyMatchResult.MATCH -> "Да"
                    PolicyMatchResult.NO_MATCH -> "Нет"
                    PolicyMatchResult.UNKNOWN -> "Нет данных"
                },
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    if (rule.omittedFields > 0) Text("Ещё сравнений · " + rule.omittedFields, color = LightGuide.muted)
}

private fun PolicyRuleCheck.displayLabel(title: (String) -> String?): String {
    val names = nodeIds.mapNotNull(title).filter(String::isNotBlank)
    return when {
        names.isNotEmpty() -> names.joinToString(" › ")
        fields.isEmpty() && nodeIds.isEmpty() -> "По умолчанию"
        else -> "Правило " + (ruleIndex + 1)
    }
}
