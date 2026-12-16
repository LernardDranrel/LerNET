package app.lernet.engine.policy

import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.text.ExpertWords

/** Accept underlay evidence only in the current network epoch of the acknowledged tunnel. */
internal class ExpertNetworkEvents(private val report: ExpertRuntimeReport) {
    private var lastNativeNetworkEpoch: Long? = null

    fun reset() {
        lastNativeNetworkEpoch = null
    }

    fun changed(epoch: Long): Boolean {
        if (epoch < 0 || lastNativeNetworkEpoch?.let { epoch <= it } == true) return false
        lastNativeNetworkEpoch = epoch
        report.value = report.value.copy(directNetwork = null)
        return true
    }

    fun status(event: ExpertBackendEvent.NetworkStatus) {
        val previous = report.value.networkReason
        val next = event.reason?.let(SecretRedactor::redact)
        report.value = report.value.copy(
            networkReason = next, networkRecovering = next != null && event.recovering,
            directNetwork = report.value.directNetwork.takeIf { next == null },
        )
        if (previous != next) {
            report.reason(
                if (next == null) ExpertReasonLevel.INFO else ExpertReasonLevel.WARNING,
                next ?: "Сеть восстановлена. Общий TUN и работающая схема сохранены.",
            )
        }
    }

    private fun outdated(old: ExpertDirectNetworkFacts, next: ExpertDirectNetworkFacts): Boolean =
        next.networkEpoch < old.networkEpoch ||
            next.networkEpoch == old.networkEpoch &&
            next.observedAtMs < old.observedAtMs

    fun observe(event: ExpertBackendEvent.DirectNetworkSnapshot) {
        val old = report.value.directNetwork
        if (report.value.networkReason != null || event.facts.networkEpoch < (lastNativeNetworkEpoch ?: 0)) return
        if (old != null && outdated(old, event.facts)) return
        report.value = report.value.copy(directNetwork = event.facts)
        if (old == null || old.copy(observedAtMs = event.facts.observedAtMs) != event.facts) {
            report.reason(
                ExpertReasonLevel.INFO,
                ExpertWords.directFamilies(event.facts) + "\n" +
                    ExpertWords.directEvidence(event.facts) +
                    "\nСеть · ${event.facts.networkEpoch} · версия схемы ${event.revision}",
            )
        }
    }

    fun recordRetiredCleanup(failures: List<ExpertRetiredCleanupFailure>) {
        val bounded = failures.asSequence().filter { it.revision >= 0 }.take(MAX_RETIRED_FAILURES).map { failure ->
            failure.copy(
                reasonCode = ExpertNativeStatusEvidence.cleanupReasonCode(failure.reasonCode),
                exitTags = failure.exitTags.take(MAX_RETIRED_EXIT_TAGS)
                    .map { SecretRedactor.redact(it.take(128)) }.distinct().sorted(),
            )
        }.distinct().toList()
        val previous = report.value.retiredCleanupFailures.toSet()
        bounded.filter { it !in previous }.forEach { failure ->
            val detail = when (failure.reasonCode) {
                "exit_stop_failed" -> "не подтверждена остановка прежнего выхода"
                "generation_stop_failed" -> "не подтверждено освобождение прежнего поколения правил"
                else -> "освобождение прежних ресурсов ещё не подтверждено"
            }
            report.reason(
                ExpertReasonLevel.ERROR,
                "Предыдущая версия правил ${failure.revision}: $detail. " +
                    "Текущие выходы проверяются отдельно. Повтори остановку Эксперта, чтобы освободить ресурсы.",
            )
        }
        report.value = report.value.copy(retiredCleanupFailures = bounded)
    }

    companion object {
        private const val MAX_RETIRED_FAILURES = 100
        private const val MAX_RETIRED_EXIT_TAGS = 32
    }
}
