package app.lernet.ui.diag

import androidx.compose.runtime.getValue
import app.lernet.R
import app.lernet.engine.live.LiveConn
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.text.JournalWords
import app.lernet.ui.controls.JournalRelation

/** Classify by the observed route. An unfinished request can still be receiving bytes. */
internal enum class JournalFilter(val label: Int) {
    ALL(R.string.journal_all),
    VPN(R.string.journal_vpn),
    DIRECT(R.string.journal_direct),
    SILENT(R.string.journal_silent),
}

internal fun relatedFields(row: LiveConn) = JournalRelation.fields(
    row.siteObservation()?.address?.host, row.rule, row.observedExit, uid = row.uid,
)

internal fun journalMatches(row: LiveConn, title: String, query: String, filter: JournalFilter): Boolean {
    val kind = filter.accepts(row)
    val q = query.trim()
    if (!kind || q.isEmpty()) return kind
    fun String?.containsQuery() = this?.contains(q, ignoreCase = true) == true
    if (title.containsQuery() || row.domain.containsQuery() || row.dest.containsQuery() || row.app.containsQuery()) return true
    val metadata = listOfNotNull(
        row.rule?.let(JournalWords::kernel),
        row.uid?.let { "uid $it" },
        row.pid?.let { "pid $it" },
        row.transport, row.protocol,
        row.ipVersion?.let { "IPv$it" },
        row.observedExit,
        JournalWords.kernel(row.outbound),
    )
    return metadata.any { it.containsQuery() } || row.routeChain.any { JournalWords.kernel(it).containsQuery() }
}

private fun JournalFilter.accepts(row: LiveConn): Boolean = when (this) {
    JournalFilter.ALL -> true
    JournalFilter.VPN -> row.journalRoute() == SiteRoute.VPN
    JournalFilter.DIRECT -> row.journalRoute() == SiteRoute.DIRECT
    JournalFilter.SILENT -> row.journalSilent()
}
