package app.lernet.ui.controls

import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyTarget

enum class PcbRuleFace(val plate: String, val label: String, val phosphor: Color) {
    NETWORK("network", "Сеть", Color(0xFFB7EBBD)),
    DOMAIN("domain", "Домен", Color(0xFFC5EFFF)),
    COUNTRY("country", "Страна", Color(0xFFF7D1E5)),
    LOGIC("otherwise", "Условия", Color(0xFFFFE0A6)),
    OTHERWISE("otherwise", "Иначе", Color(0xFFF6E2B6));

    companion object {
        fun forRule(conditions: RuleConditions, otherwise: Boolean, hasChildren: Boolean): PcbRuleFace = when {
            otherwise -> OTHERWISE
            hasChildren || conditions.blocks.size != 1 -> LOGIC
            else -> when (conditions.blocks.single().kind) {
                ConditionKind.CONNECTION_NETWORK -> NETWORK
                ConditionKind.DOMAIN -> DOMAIN
                ConditionKind.GEOIP -> COUNTRY
                else -> LOGIC
            }
        }
    }
}

enum class PcbSocket(val mark: String, val caption: String, val light: Color) {
    DIRECT("ПРЯМО", "Напрямую", Color(0xFFA9E7BD)),
    VPN("VPN", "Через VPN", Color(0xFFF5CF90)),
    BLOCK("БЛОК", "Блокировка", Color(0xFFFFBA9B)),
    CHANNEL("КАНАЛ", "Канал", Color(0xFFA7D8F1));

    companion object {
        fun forTarget(target: PolicyTarget): PcbSocket = when (target) {
            PolicyTarget.Direct -> DIRECT
            PolicyTarget.Block -> BLOCK
            is PolicyTarget.Channel -> CHANNEL
            else -> VPN
        }
    }
}

internal fun String.domainLines() = replace(".", ".\u200B")

data class PcbConditionRow(val label: String, val value: String, private val domainList: Boolean = false) {
    // Word boundaries belong only to the print. Search, accessibility and the route still use the original address.
    internal val printed = if (domainList) value.domainLines() else value
}
data class PcbRuleReadout(val face: PcbRuleFace, val logic: String, val rows: List<PcbConditionRow>)
data class PcbRulePanel(val title: String, val readout: PcbRuleReadout)

fun pcbRuleReadout(
    conditions: RuleConditions,
    otherwise: Boolean,
    children: List<String>,
): PcbRuleReadout {
    val face = PcbRuleFace.forRule(conditions, otherwise, children.isNotEmpty())
    return when {
        otherwise -> PcbRuleReadout(face, "ИНАЧЕ", listOf(PcbConditionRow("Вход", "Остальной трафик")))
        conditions.blocks.isEmpty() && children.isNotEmpty() -> PcbRuleReadout(
            face, "ИЛИ · любая подветка",
            children.mapIndexed { index, name -> PcbConditionRow((index + 1).toString(), name) }
        )
        conditions.blocks.isEmpty() -> PcbRuleReadout(face, "УСЛОВИЯ", listOf(PcbConditionRow("Правило", "Не задано")))
        else -> {
            val logic = when {
                conditions.blocks.size == 1 -> "УСЛОВИЕ"
                conditions.join == MatchJoin.AND -> "И · все условия"
                else -> "ИЛИ · любое условие"
            }
            PcbRuleReadout(
                face, logic,
                conditions.blocks.map { block ->
                    val label = block.kind.pcbLabel()
                    val values = block.displayValues()
                    val separator = if (values.size >= 4 && values.any { it.length > 14 }) "\n" else " · "
                    val value = values.joinToString(separator).ifBlank { "Не задано" }
                    PcbConditionRow(label, value, block.kind == ConditionKind.DOMAIN && separator == "\n")
                }
            )
        }
    }
}

private fun ConditionKind.pcbLabel() = when (this) {
    ConditionKind.DOMAIN -> "Домен"
    ConditionKind.GEOIP -> "Страна"
    ConditionKind.PRIVATE -> "Частная"
    ConditionKind.CIDR -> "Подсеть"
    ConditionKind.PORT -> "Порт"
    ConditionKind.NETWORK -> "Транспорт"
    ConditionKind.APP -> "Прилож."
    ConditionKind.PROCESS -> "Процесс"
    ConditionKind.CONNECTION_NETWORK -> "Сеть"
}
