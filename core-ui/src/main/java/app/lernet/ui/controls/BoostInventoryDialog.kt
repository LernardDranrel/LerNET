package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostEligibility
import app.lernet.engine.boost.BoostInventory

/** Inspect only an open folder. A tick in a running session must not restart JSON parsing. */
@Composable
internal fun BoostSetup.inspected(session: BoostSession, state: BoostActivity?): BoostSetup {
    val library = session.savedExits ?: return this
    if (!readingSelection(session, state)) return this
    val current = state?.installed
    val ids = names.keys
    val report = key(library, ids, current) {
        produceState<BoostInventory?>(initialValue = null) {
            value = library.inventory(ids, current)
        }.value
    }
    return copy(inventory = report)
}

internal fun BoostInventory.advice(): String? = when {
    primaryChanged -> "Основной выход изменился. Остановите подключение и подключите папку заново."
    eligible < 2 && changed.isNotEmpty() -> "Резерв изменился. Выберите ещё одну кассету с самостоятельным прокси-выходом."
    eligible < 2 -> null
    changed.isNotEmpty() -> "Состав резерва изменился. Переподключите папку, чтобы использовать сохранённые выходы."
    additional.isNotEmpty() -> "В библиотеке появился новый резерв. Он станет доступен после переподключения."
    else -> null
}

@Composable
internal fun BoostInventoryKey(report: BoostInventory?, show: () -> Unit) {
    if (report == null) return
    InstrumentAuxKey(show, Modifier.fillMaxWidth().testTag("boost_inventory")) {
        Text("Подходят для Boost · ${report.eligible} из ${report.total}")
    }
}

private fun BoostInventory.reason(id: String): String = when (entries.getValue(id)) {
    BoostEligibility.READY -> when {
        id in changed -> "Выход изменён в библиотеке"
        id in additional -> "После переподключения"
        id == primaryId -> "Основной выход"
        id in active -> "В составе резерва"
        else -> "Подходит для Boost"
    }
    BoostEligibility.NO_SELECTION -> "Не выбран выход"
    BoostEligibility.TYPE -> "Этот тип выхода не подходит для Boost"
    BoostEligibility.DAMAGED -> "Не удалось прочитать параметры выхода"
    BoostEligibility.DETOUR -> "Зависит от другого выхода"
    BoostEligibility.INTERFACE -> "Привязан к сетевому интерфейсу"
    BoostEligibility.ADDRESS -> "Проверьте адрес, порт и имя сервера TLS"
}

@Composable
internal fun BoostInventoryDialog(setup: BoostSetup, onBack: () -> Unit) {
    val report = setup.inventory
    InstrumentDialog(
        onDismissRequest = onBack,
        title = { Text("Выходы Boost") },
        text = {
            if (report == null) {
                Text("Читаем параметры кассет…")
                return@InstrumentDialog
            }
            DialogList(Modifier.fillMaxWidth().testTag("boost_inventory_list"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("Папка · ${setup.name}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Проверили настройки кассет на устройстве. Доступность серверов здесь не проверяется.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall,
                    )
                }
                items(setup.members, key = { it.first }) { (id, name) ->
                    val ready = report.entries[id] == BoostEligibility.READY
                    val changed = id in report.changed || id in report.additional
                    val tone = if (!ready || changed) LightGuide.warning else LightGuide.accent
                    InstrumentPlate(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(name, style = MaterialTheme.typography.titleSmall)
                            Text(report.reason(id), style = MaterialTheme.typography.bodySmall, color = tone)
                        }
                    }
                }
            }
        },
        confirmButton = { LightGuideKey("Назад", onBack, Modifier.fillMaxWidth().testTag("boost_inventory_back")) },
    )
}
