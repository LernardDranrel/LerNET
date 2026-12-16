package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheckLine
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog

@Composable
internal fun WindowsExpertStartDialog(
    request: WindowsExpertRequest,
    snapshot: ExpertPreflightResult?,
    elevated: Boolean,
    current: Boolean,
    dismiss: () -> Unit,
    accept: (Boolean) -> Unit,
) {
    var keep by remember(request, elevated) { mutableStateOf(elevated && request.keepProfile != null) }
    val startPath = remember(request) { request.defaultPath() }
    InstrumentDialog(
        onDismissRequest = dismiss,
        title = {
            Text(
                when {
                    !current -> "Путь изменился"
                    !elevated -> "Запросить права администратора?"
                    else -> "Включить управление сетью?"
                }
            )
        },
        scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 500.dp),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!current) {
                    Text(WindowsExpertRequest.CHANGED)
                    return@Column
                }
                if (!elevated) {
                    Text(
                        "Windows откроет новую копию LerNET с правами администратора. " +
                            "В ней нужно ещё раз открыть Эксперт и подтвердить включение."
                    )
                    if (!request.source.idle) {
                        Text("Текущее подключение будет остановлено. До включения Эксперта трафик может идти напрямую.")
                    }
                } else {
                    Text("Соединения устройства пойдут по сохранённой схеме «${request.templateName}».")
                    if (request.draft != request.saved) Text("Изменения в черновике не вступят в силу.")
                    if (request.keepProfile != null) {
                        InstrumentCheckLine(
                            "Сохранить VPN «${request.profileName}» как основной путь", keep,
                            modifier = Modifier.testTag("expert_start_keep")
                        ) { keep = it }
                    }
                    Text(
                        if (keep) "В корне схемы сохранится этот конфиг с его правилами." else startPath,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!request.source.idle) {
                        Text(
                            if (request.source.launched != null) {
                                "LerNET остановит обычное подключение. Если запуск не удастся, попробует вернуть его."
                            } else {
                                "LerNET отменит подключение в обычном режиме."
                            }
                        )
                    }
                }
                if (snapshot == null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Text("Читаем текущие пути Windows…")
                    }
                } else {
                    Text(
                        if (snapshot.complete) {
                            "Сетевые настройки прочитаны"
                        } else {
                            "Часть сетевых сведений недоступна"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Снимок Windows не проверяет доступ в интернет. Отсутствие пути IPv6 допустимо.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    var details by remember(request, snapshot.checkedAtMs) { mutableStateOf(false) }
                    InstrumentAuxKey(onClick = { details = !details }, modifier = Modifier.testTag("expert_start_details")) {
                        Text(if (details) "Скрыть подробности ▴" else "Маршруты и ограничения ▾")
                    }
                    if (details) {
                        snapshot.facts.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        snapshot.warnings.forEach {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            InstrumentCommand(
                enabled = current && snapshot != null, onClick = { accept(keep) },
                modifier = Modifier.testTag("expert_start_go")
            ) {
                Text(
                    when {
                        !elevated -> "Запросить права"
                        keep -> "Сохранить VPN и включить"
                        else -> "Включить"
                    }
                )
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = dismiss, modifier = Modifier.testTag("expert_start_cancel")) {
                Text(if (current) "Отмена" else "Закрыть")
            }
        },
    )
}

internal fun WindowsExpertRequest.defaultPath(): String {
    val target = saved.device.defaultTarget
    val fallback = when (target) {
        is PolicyTarget.Profile -> target.fallback
        is PolicyTarget.Folder -> target.fallback
        else -> null
    }
    val path = when (target) {
        is PolicyTarget.Profile -> source.saved.profiles.firstOrNull { it.id == target.id }?.let { "конфиг «${it.name}»" }
        is PolicyTarget.Folder -> source.saved.groups.firstOrNull { it.id == target.id }?.let { "папка «${it.name}»" }
        is PolicyTarget.Channel -> saved.channels.firstOrNull { it.id == target.id }?.let { "канал «${it.name}»" }
        PolicyTarget.Direct -> "напрямую через обычную сеть, без VPN LerNET"
        PolicyTarget.Block -> "блокировка"
        PolicyTarget.CurrentExit -> null
    }
    if (path == null) return "Не удалось определить основной путь. Проверьте корень схемы."
    return "Основной путь — $path." +
        if (fallback == UnavailableFallback.DIRECT) " Если выход недоступен, разрешён прямой доступ." else ""
}
