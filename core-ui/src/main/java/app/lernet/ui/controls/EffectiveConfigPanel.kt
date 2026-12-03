package app.lernet.ui.controls

import androidx.compose.foundation.background

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.FieldSource
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.OverrideReason
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.TruthFieldId

private val TruthFieldId.title get() = when (this) {
    TruthFieldId.SERVER -> "Сервер"
    TruthFieldId.PORT -> "Порт"
    TruthFieldId.SNI -> "Имя TLS (SNI)"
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
    null -> origin
}

@Composable
fun EffectiveConfigPanel(fields: List<FieldView>) {
    if (fields.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf<TruthFieldId?>(null) }
    InstrumentPlate(Modifier.testTag("effective_parameters")) {
        GroupLegend("Что получит ядро")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 500.dp
            Column {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    listOf("Параметр", "Задано", "В конфигурации").forEach {
                        Text(it, Modifier.weight(1f), color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
                fields.forEachIndexed { index, field ->
                    HorizontalDivider(color = LightGuide.rim)
                    val open = expanded == field.id
                    val original = field.display(field.profileValue.ifBlank { field.globalValue.orEmpty() })
                    val effective = field.display(field.effectiveValue)
                    Column(Modifier.fillMaxWidth().then(if(index%2==0) Modifier.background(LightGuide.well.copy(alpha=.48f)) else Modifier).clickable(role = Role.Button) { expanded = if (open) null else field.id }
                        .semantics { stateDescription = if (open) "Подробно" else "Свёрнуто" }
                        .testTag("effective_" + field.id.name).padding(vertical = 7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text(field.id.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (wide) Text(original, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                            Text(effective, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (field.overridden) LightGuide.warning else LightGuide.phosphor,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (open) SelectionContainer {
                            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Задано · " + original, color = LightGuide.muted)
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
