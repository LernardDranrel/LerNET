package app.lernet.ui.expert

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.text.UserText
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Parsed values alone lose an invalid or half-entered port. Keep the text in the calculation identity as well. */
internal data class SimulationRequest(
    val policy: NetworkPolicy,
    val source: PolicyStage,
    val program: PolicyProgram?,
    val inventory: TransferBundle,
    val input: PolicySimulationInput,
    val port: String,
    val sourcePort: String,
) {
    override fun toString() = "SimulationRequest($source, revision=${policy.revision})"
}

/** A result belongs to one exact revision and example. Switching history rows also invalidates an in-flight result. */
internal class SimulationCalculation(private val memory: ExpertFormMemory) {
    var preview by memory.preview
        private set
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    private var generation = 0L

    fun reset() {
        generation++
        preview = null
        failure = null
    }

    fun bind(request: SimulationRequest) {
        if (memory.simulationInputs != request) reset()
        memory.simulationInputs = request
    }

    fun calculate(
        scope: CoroutineScope,
        versions: PolicyPathVersions,
        request: SimulationRequest,
        current: () -> Boolean,
    ) {
        if (busy) return
        val started = generation
        busy = true
        failure = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) { versions.calculate(request.source, request.input) }
                if (current() && generation == started) {
                    preview = request.policy to result
                } else if (!current()) {
                    failure = "Схема изменилась во время расчёта. Проверь путь ещё раз."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == started && current()) failure = UserText.of(error, "Не удалось разобрать путь")
            } finally {
                busy = false
            }
        }
    }
}
