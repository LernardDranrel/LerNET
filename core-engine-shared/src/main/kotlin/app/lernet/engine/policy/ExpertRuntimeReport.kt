package app.lernet.engine.policy

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.text.UserText
import app.lernet.routing.policy.PolicyProgram
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Written only under the controller mutex. Observers receive immutable snapshots. */
internal class ExpertRuntimeReport(
    initial: ExpertRuntimeState,
    private val timing: ExpertRuntimeTiming,
    private val onDiagnostic: (String) -> Unit,
) {
    private val snapshots = MutableStateFlow(initial)
    val state: StateFlow<ExpertRuntimeState> = snapshots.asStateFlow()
    var value: ExpertRuntimeState
        get() = snapshots.value
        set(next) {
            snapshots.value = next
        }

    var generation = 0L
        private set
    private var reasonSequence = 0L

    fun nextGeneration(): Long = ++generation

    fun errorsWithPersistence(errors: List<String>): List<String> =
        (errors + listOfNotNull(value.draftPersistenceError)).distinct()

    fun reportFailure(prefix: String, failure: Exception) {
        val message = "$prefix: ${safeExpertMessage(failure)}"
        value = value.copy(errors = errorsWithPersistence(listOf(message)))
        reason(ExpertReasonLevel.ERROR, message)
    }

    fun reportInactiveProtections(program: PolicyProgram) {
        if (program.inactiveProtections.isNotEmpty()) {
            reason(
                ExpertReasonLevel.WARNING,
                "Защищённых веток для другой платформы: ${program.inactiveProtections.size}. " +
                    "Здесь они не участвуют в маршрутизации; их защита на этом устройстве не действует.",
            )
        }
    }

    fun note(event: DiagEvent, kind: DiagKind, vararg fields: Pair<String, String?>) {
        onDiagnostic(DiagnosticJournal.wire(event, kind, "session" to generation.toString(), *fields))
    }

    fun reason(level: ExpertReasonLevel, message: String) {
        val entry = ExpertReason(++reasonSequence, timing.wallClockMs(), level, SecretRedactor.redact(message))
        value = value.copy(reasons = (value.reasons + entry).takeLast(MAX_REASONS))
    }

    companion object {
        private const val MAX_REASONS = 200
    }
}

internal fun safeExpertMessage(failure: Throwable): String {
    val message = failure.message ?: failure.javaClass.simpleName
    return knownExpertNativeFailureExplanation(message)
        ?: UserText.of(failure, "Ядро не выполнило команду. Подробности — в журнале.")
}
