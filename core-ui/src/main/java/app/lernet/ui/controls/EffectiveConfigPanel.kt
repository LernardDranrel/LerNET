package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.FieldSource
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.OverrideReason
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.TruthFieldId

internal val TruthFieldId.title get() = when (this) {
    TruthFieldId.RUN_MODE -> "Режим"
    TruthFieldId.USER_RULES -> "Правил схемы"
    TruthFieldId.OTHERWISE -> "Иначе"
    TruthFieldId.SERVER -> "Сервер"
    TruthFieldId.PORT -> "Порт"
    TruthFieldId.TRANSPORT -> "Транспорт"
    TruthFieldId.SNI -> "Имя TLS (SNI)"
    TruthFieldId.FINGERPRINT -> "Отпечаток TLS"
    TruthFieldId.REALITY -> "Reality"
    TruthFieldId.DNS -> "DNS"
    TruthFieldId.TRANSPORT_MODE -> "Режим транспорта"
    TruthFieldId.XMUX -> "Соединения XHTTP"
    TruthFieldId.TUN_STACK -> "Стек TUN"
    TruthFieldId.TUN_MTU -> "MTU туннеля"
    TruthFieldId.LOG_LEVEL -> "Уровень журнала"
    TruthFieldId.ROUTE_PREFIX -> "Начальные правила"
}

private fun FieldView.display(value: String): String = when {
    value.isBlank() -> "—"
    id == TruthFieldId.REALITY && value == OwnedOutbound.REALITY_PRESENT -> "Включён"
    id == TruthFieldId.REALITY && value == OwnedOutbound.REALITY_ABSENT -> "Выключен"
    id == TruthFieldId.DNS -> value.replace(" detour=direct", " · напрямую")
    else -> value
}

private val FieldView.origin get() = when (source) {
    FieldSource.PROFILE -> "Профиль"
    FieldSource.GLOBAL -> "Настройки клиента"
    FieldSource.SYSTEM -> "Правило ядра"
}

private val FieldView.detail get() = when (reason) {
    OverrideReason.DNS_DROPPED_PROXIED -> "Политика прямого DNS исключила резолвер через туннель."
    OverrideReason.DNS_DROPPED_DIRECT_DETOUR -> "Прямой DNS использует маршрут исходной сети."
    OverrideReason.XMUX_STAMPED -> "Число соединений XHTTP подставлено из общих настроек."
    OverrideReason.LOG_RAISED -> "Для журнала соединений ядру нужен уровень info."
    null -> when (id) {
        TruthFieldId.RUN_MODE -> "Режим, в котором собрана кассета для проверки."
        TruthFieldId.USER_RULES -> "Правила с условиями для этой платформы. Служебные правила LerNET и «Иначе» считаются отдельно."
        TruthFieldId.OTHERWISE -> "Так пойдёт трафик, который не подошёл ни под одно из предыдущих правил."
        else -> origin
    }
}

/** Bound the amount of text required to scan the summary. A tap reveals the full, selectable value. */
private fun reading(value: String): String {
    if (value.length <= 136 && value.count { it == '\n' } < 4) return value
    return value.lineSequence().take(3).joinToString("\n").take(104).trimEnd() + "…"
}

@Composable
fun EffectiveConfigPanel(fields: List<FieldView>) {
    if (fields.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf<TruthFieldId?>(null) }
    InstrumentPlate(Modifier.testTag("effective_parameters")) {
        GroupLegend("Что получит ядро")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            val wide = maxWidth >= 500.dp * scale
            val compact = maxWidth < 212.dp * scale
            Column {
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        listOf("Параметр", "Задано", "В конфигурации").forEach {
                            Text(it, Modifier.weight(1f), color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                fields.forEachIndexed { index, field ->
                    HorizontalDivider(color = LightGuide.rim)
                    val open = expanded == field.id
                    val original = field.display(field.profileValue.ifBlank { field.globalValue.orEmpty() })
                    val effective = field.display(field.effectiveValue)
                    Column(
                        Modifier.fillMaxWidth().then(
                            if (index % 2 == 0) Modifier.background(LightGuide.well.copy(alpha = .48f)) else Modifier
                        ).clickable(
                            role = Role.Button, onClickLabel = if (open) "Свернуть" else "Показать полностью и узнать источник",
                        ) { expanded = if (open) null else field.id }
                            .semantics { stateDescription = if (open) "Подробно" else "Свёрнуто" }
                            .testTag("effective_" + field.id.name).heightIn(min = 44.dp).padding(vertical = 9.dp)
                    ) {
                        EffectiveReading(field, original, effective, open, wide, compact)
                        if (open) {
                            SelectionContainer {
                                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (original != "—") Text("Задано · " + original, color = LightGuide.muted)
                                    Text("В конфигурации · " + effective, color = LightGuide.ink)
                                    Text(field.detail, color = LightGuide.accent, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EffectiveReading(
    field: FieldView,
    original: String,
    effective: String,
    open: Boolean,
    wide: Boolean,
    compact: Boolean,
) {
    val ink = if (field.overridden) LightGuide.warning else LightGuide.phosphor
    val style = MaterialTheme.typography
    val sign: @Composable () -> Unit = {
        Text(if (open) "−" else "+", Modifier.clearAndSetSemantics {}, color = LightGuide.accent, style = style.labelLarge)
    }
    if (compact) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            sign()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(field.id.title, style = style.labelLarge)
                Text(reading(effective), color = ink, style = style.bodySmall)
            }
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(
            Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sign()
            Text(field.id.title, style = style.labelLarge)
        }
        if (wide) {
            Text(reading(original), Modifier.weight(1f), color = LightGuide.muted, style = style.bodySmall)
        }
        Text(reading(effective), Modifier.weight(1f), color = ink, style = style.bodySmall)
    }
}
