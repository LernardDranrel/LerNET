package app.lernet.engine.net.observation

/** The same selection applies to the current and baseline snapshots, including derived evidence. */
data class ReportContents(
    val findings: Boolean = true,
    val routes: Boolean = true,
    val connections: Boolean = false,
    val comparison: Boolean = true,
    val recording: Boolean = false,
    val log: Boolean = false,
) {
    /** Logs can refer to both connections and system routes, so neither exclusion can be bypassed. */
    val includeLog: Boolean get() = connections && routes && log

    fun withRoutes(enabled: Boolean) = copy(routes = enabled, log = log && enabled)

    fun withConnections(enabled: Boolean) = copy(connections = enabled, log = log && enabled, recording = recording && enabled)

    private fun includesSource(id: String) = when (id) {
        "routes", "persistent-routes" -> routes
        "trace-events" -> connections && recording
        // Allowlist for a compact file. New inventory providers require an explicit choice.
        "adapters", "addresses", "interfaces", "dns", "dns-policy", "dns-suffix", "network-profiles",
        "adapter-counters", "compartments", "wlan", "wifi", "radio", "vpn", "platform-limits" -> true
        else -> connections
    }

    fun select(snapshot: NetworkSnapshot): NetworkSnapshot = snapshot.copy(
        userContext = snapshot.userContext.takeIf { connections }.orEmpty(),
        routes = if (routes) snapshot.routes else emptyList(),
        listeners = if (connections) snapshot.listeners else emptyList(),
        sources = snapshot.sources.filter { includesSource(it.id) },
        findings = if (findings) snapshot.findings.filter { it.sourceIds.all(::includesSource) } else emptyList(),
        changes = if (comparison) snapshot.changes.filter { includesSource(it.sourceId) } else emptyList(),
        baseline = if (comparison) snapshot.baseline?.copy(baseline = null)?.let(::select) else null,
        diagnosticLog = if (includeLog) snapshot.diagnosticLog else emptyList(),
        diagnosticLogCapturedAt = snapshot.diagnosticLogCapturedAt.takeIf { includeLog },
    )
}
