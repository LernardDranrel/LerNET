package app.lernet.engine.net.observation

/** The same selection applies to the current and baseline snapshots, including derived evidence. */
data class ReportContents(
    val findings: Boolean = true,
    val routes: Boolean = true,
    val connections: Boolean = false,
) {
    private fun includesSource(id: String) = when (id) {
        "routes", "persistent-routes" -> routes
        "connections", "listeners", "udp-endpoints", "events", "trace-events" -> connections
        else -> true
    }

    fun select(snapshot: NetworkSnapshot): NetworkSnapshot = snapshot.copy(
        routes = if (routes) snapshot.routes else emptyList(),
        listeners = if (connections) snapshot.listeners else emptyList(),
        sources = snapshot.sources.filter { includesSource(it.id) },
        findings = if (findings) snapshot.findings.filter { it.sourceIds.all(::includesSource) } else emptyList(),
        changes = snapshot.changes.filter { includesSource(it.sourceId) },
        baseline = snapshot.baseline?.let(::select),
        diagnosticLog = if (connections && routes) snapshot.diagnosticLog else emptyList(),
        diagnosticLogCapturedAt = snapshot.diagnosticLogCapturedAt.takeIf { connections && routes },
    )
}
