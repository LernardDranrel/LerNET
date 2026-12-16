package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.ui.controls.ExpertLifecycleValues.milliseconds
import app.lernet.ui.controls.ExpertLifecycleValues.seconds

/** The submit key and the rendered values read the exact same draft, even mid-keystroke. */
class ExitTimingDraft(private val original: ExitLifecyclePolicy) {
    var cold by mutableStateOf(original.coldStart)
    var idle by mutableStateOf(seconds(original.idleTimeoutMs))
    var first by mutableStateOf(seconds(original.firstFlowTimeoutMs))
    var start by mutableStateOf(seconds(original.startupTimeoutMs))
    var pending by mutableStateOf(original.maxPendingFlows.toString())
    var expanded by mutableStateOf(false)

    val modified get() = cold != original.coldStart ||
        idle != seconds(original.idleTimeoutMs) ||
        first != seconds(original.firstFlowTimeoutMs) ||
        start != seconds(original.startupTimeoutMs) ||
        pending != original.maxPendingFlows.toString()

    fun value(): ExitLifecyclePolicy? {
        val sleep = if (cold) milliseconds(idle, 86_400_000) ?: return null else original.idleTimeoutMs
        val wait = milliseconds(first, 45_000) ?: return null
        val boot = milliseconds(start, 45_000) ?: return null
        val size = pending.toIntOrNull()?.takeIf { it in 1..1_000 } ?: return null
        return original.copy(
            coldStart = cold, idleTimeoutMs = sleep, firstFlowTimeoutMs = wait,
            startupTimeoutMs = boot, maxPendingFlows = size
        )
    }

    fun resetQueue() {
        val defaults = ExitLifecyclePolicy()
        first = seconds(defaults.firstFlowTimeoutMs)
        start = seconds(defaults.startupTimeoutMs)
        pending = defaults.maxPendingFlows.toString()
    }
}

@Composable
fun rememberExitTiming(initial: ExitLifecyclePolicy, owner: String = ""): ExitTimingDraft {
    val saver = remember(initial) {
        listSaver<ExitTimingDraft, String>(
            save = { listOf(it.cold.toString(), it.idle, it.first, it.start, it.pending, it.expanded.toString()) },
            restore = { saved ->
                ExitTimingDraft(initial).apply {
                    cold = saved[0].toBoolean()
                    idle = saved[1]
                    first = saved[2]
                    start = saved[3]
                    pending = saved[4]
                    expanded = saved[5].toBoolean()
                }
            },
        )
    }
    return rememberSaveable(owner, initial, saver = saver) { ExitTimingDraft(initial) }
}

@Composable
fun ExitTimingEditor(draft: ExitTimingDraft, enabled: Boolean = true) {
    Column(Modifier.fillMaxWidth().testTag("exit_timing"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        InstrumentCheckLine("Поднимать по запросу", draft.cold, enabled, Modifier.testTag("exit_cold")) { draft.cold = it }
        Text(
            if (draft.cold) {
                "Выход запустится с первым запросом. Живые соединения удерживают его от сна."
            } else {
                "Выход работает всё время, пока включена схема."
            },
            color = LightGuide.muted,
            style = MaterialTheme.typography.bodyMedium
        )
        if (draft.cold) {
            HealthValueField("Усыпить после тишины, с", draft.idle, 86_400, true, enabled) { draft.idle = it }
            val idle = milliseconds(draft.idle, 86_400_000)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("1 мин" to 60L, "30 мин" to 1_800L, "2 ч" to 7_200L).forEach { (text, duration) ->
                    InstrumentChoice(
                        idle == duration * 1_000, { draft.idle = duration.toString() }, { Text(text) },
                        modifier = Modifier.heightIn(min = 40.dp).testTag("exit_idle_$duration"), enabled = enabled
                    )
                }
            }
        }
        val value = draft.value()
        val invalidQueue = milliseconds(draft.first, 45_000) == null ||
            milliseconds(draft.start, 45_000) == null ||
            draft.pending.toIntOrNull()?.let { it in 1..1_000 } != true
        if (!draft.expanded && value != null) {
            Text(
                "Первый запрос · до ${seconds(value.firstFlowTimeoutMs).replace('.', ',')} с\n" +
                    "Запуск · до ${seconds(value.startupTimeoutMs).replace('.', ',')} с\n" +
                    "Очередь · до ${value.maxPendingFlows}",
                style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink,
                modifier = Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp).testTag("exit_limits_readout")
            )
        }
        InstrumentAuxKey(
            { draft.expanded = !draft.expanded },
            Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("exit_limits"), enabled = enabled
        ) {
            Text(
                if (draft.expanded) {
                    "Скрыть ограничения"
                } else if (invalidQueue) {
                    "Исправить ограничения"
                } else {
                    "Ожидание запуска и очередь"
                }
            )
        }
        if (draft.expanded) {
            Text(
                "Запуск выхода и ожидание запроса отсчитываются отдельно. При таймауте или полной очереди действует правило отказа.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
            HealthValueField("Ожидание первого запроса, с", draft.first, 45, true, enabled) { draft.first = it }
            HealthValueField("Время на запуск, с", draft.start, 45, true, enabled) { draft.start = it }
            HealthValueField("Запросов в очереди", draft.pending, 1_000, false, enabled) { draft.pending = it }
            InstrumentAuxKey(
                { draft.resetQueue() }, Modifier.fillMaxWidth().testTag("exit_queue_reset"),
                enabled = enabled
            ) { Text("Вернуть ограничения по умолчанию") }
        } else if (invalidQueue) {
            Text(
                "Проверьте время ожидания и размер очереди.", color = LightGuide.problem,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
