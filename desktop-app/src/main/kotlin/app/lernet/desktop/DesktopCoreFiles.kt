package app.lernet.desktop

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.engine.compile.OutboundPatch
import app.lernet.engine.text.UserText
import java.nio.file.Path
import kotlinx.coroutines.flow.update

/** Prepare and inspect the same local runtime for a launch, a manual test or an automatic switch. */
internal class DesktopCoreFiles(
    private val store: DesktopStore,
    private val tunnel: WindowsBoxProcess,
    private val runtime: WindowsRuntime,
    private val checks: WindowsLinkChecks,
    private val shelf: DesktopShelf,
) {
    private val mutable = shelf.mutable
    private val coreInstallLock = Any()

    fun forInspection(): Path = BundledCore.installForInspection(store.workDirectory())

    fun forLaunch(): Path = synchronized(coreInstallLock) { runtime.coreExecutable(store.workDirectory()) }

    fun diagnose(profile: StoredProfile, saved: StoredState) =
        checks.diagnosticCheck?.invoke(profile, saved) ?: checkOutbound(profile, saved)

    private fun checkOutbound(profile: StoredProfile, saved: StoredState): OutboundProbeResult {
        observeEndpointRoute(profile)
        val result = runCatching {
            val executable = synchronized(coreInstallLock) { BundledCore.install(store.workDirectory()) }
            OutboundProbe.check(profile, saved, executable, store.workDirectory())
        }.getOrElse { OutboundProbeResult(message = UserText.of(it, "Не удалось проверить связь через VPN")) }
        if (result.latencyMs == null) {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                    "outcome" to "fail", "stage" to result.stage,
                )
            )
            tunnel.logDiagnostic("Конфиг «${profile.name}»: ${result.message}")
            result.diagnostics.forEach(tunnel::logDiagnostic)
        } else {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                    "outcome" to "ok", "stage" to result.stage,
                )
            )
        }
        return result
    }

    fun observeEndpointRoute(profile: StoredProfile?) {
        val endpoint = runCatching { profile?.selectedOutbound?.singBoxJson?.let { OutboundPatch.read(it).server } }.getOrNull().orEmpty()
        val route = EndpointRouteObservation.read(endpoint)
        if (route.detail.isNotBlank()) tunnel.logDiagnostic("event=hop_check " + route.detail, keepAddress = true)
        mutable.update { current ->
            if (current.saved.selectedProfileId == profile?.id) current.copy(networkWarning = route.warning) else current
        }
    }
}
