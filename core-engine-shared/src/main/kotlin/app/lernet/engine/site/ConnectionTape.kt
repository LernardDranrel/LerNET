package app.lernet.engine.site

import java.time.LocalDateTime
import java.time.ZoneId

/** Terminal tags emitted by the compiler. User labels may themselves contain "direct" or "block". */
private val blockedBoost = Regex("""boost-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}-block""")

fun observedRoute(tags: List<String>, outbound: String = "", known: SiteRoute = SiteRoute.UNKNOWN): SiteRoute {
    val names = (tags + outbound).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    return when {
        names.any { it == "block" || it == "reject" || blockedBoost.matches(it) } -> SiteRoute.BLOCK
        "direct" in names -> SiteRoute.DIRECT
        known != SiteRoute.UNKNOWN -> known
        names.any { it == "proxy" || it.startsWith("pipe-") || it.startsWith("boost-") } -> SiteRoute.VPN
        else -> SiteRoute.UNKNOWN
    }
}

enum class TransferMark { RECEIVED, OPEN, SILENT, BLOCKED, EMPTY, UNOBSERVED }

fun transferMark(route: SiteRoute, open: Boolean?, sent: Long, received: Long): TransferMark = when {
    route == SiteRoute.BLOCK -> TransferMark.BLOCKED
    received > 0L -> TransferMark.RECEIVED
    open == true -> TransferMark.OPEN
    open == null -> TransferMark.UNOBSERVED
    sent > 0L && received == 0L -> TransferMark.SILENT
    else -> TransferMark.EMPTY
}

val SiteObservation.mark: TransferMark get() = transferMark(route, open, upload, download)

/**
 * A frozen copy of visible journal observations. Horizontal positions are connections in order
 * of creation, not equal time slots. No payloads, lookups or additional disk history.
 */
class ConnectionTape private constructor(val entries: List<SiteObservation>, val demo: Boolean) {
    val silent = entries.indices.filter { entries[it].mark == TransferMark.SILENT }
    val startIndex = silent.lastOrNull() ?: entries.lastIndex

    fun nextSilent(from: Int): Int? = silent.firstOrNull { it > from } ?: silent.firstOrNull()

    private fun SiteObservation.sameEndpoint(other: SiteObservation) =
        address == other.address && port == other.port && transport.equals(other.transport, ignoreCase = true)

    /** Count closed, unanswered connections up to this one, or just before the first receipt.
     * Simultaneous or undated connections at the same endpoint cannot establish a streak. */
    fun silentRun(index: Int): Int {
        val selected = entries[index]
        if (selected.mark != TransferMark.SILENT && selected.mark != TransferMark.RECEIVED) return 0
        if (selected.startedAtMs == null || selected.port == null || selected.transport.isNullOrBlank()) return 0
        val peers = entries.filter { it.sameEndpoint(selected) }
        val at = peers.indexOf(selected)
        if (peers.first().startedAtMs == null || peers.getOrNull(at + 1)?.startedAtMs == selected.startedAtMs) return 0
        return countBackwards(peers, at)
    }

    private fun countBackwards(peers: List<SiteObservation>, at: Int): Int {
        var count = 0
        for (i in at downTo 0) {
            val item = peers[i]
            if (i > 0 && item.startedAtMs == peers[i - 1].startedAtMs) return 0
            if (item.mark == TransferMark.SILENT) {
                count++
            } else if (i != at) {
                break
            }
        }
        return count
    }

    /** Return the nearest earlier and later comparable observations, never a guess about causality. */
    fun neighbours(index: Int): Pair<Int?, Int?> {
        val current = entries[index]
        val stamp = current.startedAtMs ?: return null to null
        fun comparable(i: Int): Boolean {
            val item = entries[i]
            return item.sameEndpoint(current) && item.startedAtMs != null
        }
        val before = (index - 1 downTo 0).firstOrNull { comparable(it) && entries[it].startedAtMs!! < stamp }
        val after = (index + 1..entries.lastIndex).firstOrNull { comparable(it) && entries[it].startedAtMs!! > stamp }
        return before to after
    }

    /** Focus the exact same host and keep the selected connection under the playhead. */
    fun forHost(index: Int): ConnectionTape {
        val address = entries[index].address
        return ConnectionTape(entries.filter { it.address == address }, demo)
    }

    companion object {
        /** Input is newest first, like the request journal. Unknown timestamps get no invented clock. */
        fun capture(newestFirst: List<SiteObservation>): ConnectionTape? {
            if (newestFirst.isEmpty()) return null
            val frames = newestFirst.distinctBy { it.id }.asReversed().sortedBy { it.startedAtMs ?: Long.MIN_VALUE }
            return ConnectionTape(frames, false)
        }

        /** Reserved example names. The demo has no network command or connection to user data. */
        fun demonstration(): ConnectionTape {
            val base = LocalDateTime.of(2026, 12, 1, 18, 42, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val frames = List(48) { i -> demoFrame(i, base + i * 1000L) }
            return ConnectionTape(frames, true)
        }

        private fun demoFrame(i: Int, startedAtMs: Long): SiteObservation {
            val radio = i in listOf(4, 12, 20, 23, 26, 29, 34, 41, 46)
            val route = when {
                radio -> SiteRoute.VPN
                i in listOf(7, 39) -> SiteRoute.BLOCK
                i % 4 == 1 -> SiteRoute.DIRECT
                else -> SiteRoute.VPN
            }
            val host = demoHost(i, radio, route)
            val exit = when (route) {
                SiteRoute.DIRECT -> "Напрямую"
                SiteRoute.BLOCK -> "Запрет"
                else -> if (radio && i >= 34) "Хельсинки" else "Стокгольм"
            }
            val rule = when (route) {
                SiteRoute.DIRECT -> "Офис"
                SiteRoute.BLOCK -> "Реклама"
                else -> if (radio) "Музыка" else "Иначе"
            }
            return SiteObservation(
                "demo-$i", requireNotNull(SiteAddress.parse(host)), route, exit, rule,
                startedAtMs, if (route == SiteRoute.BLOCK) 0 else 178L + (i * 193 % 1600),
                demoDownload(i, route, radio),
                open = i >= 46, port = 443, transport = "TCP"
            )
        }

        private fun demoHost(i: Int, radio: Boolean, route: SiteRoute): String = when {
            radio -> "radio.example"
            route == SiteRoute.BLOCK -> "ads.example"
            route == SiteRoute.DIRECT -> "office.example"
            i % 3 == 0 -> "mail.example"
            else -> "cloud.example"
        }

        private fun demoDownload(i: Int, route: SiteRoute, radio: Boolean): Long = when {
            i in listOf(23, 26, 29, 47) || route == SiteRoute.BLOCK -> 0L
            radio -> 187_412L + i * 265
            else -> listOf(4800L, 521L, 122_430L, 8132L, 339L, 69_810L, 380L)[i % 7]
        }
    }
}
