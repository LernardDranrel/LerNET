package app.lernet.vpn

import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia
import app.lernet.engine.site.RequestEndpoint
import io.nekohasekai.libbox.Connection
import io.nekohasekai.libbox.StringIterator

object LiveConnMapper {
    fun from(connection: Connection): LiveConn {
        // displayDestination() substitutes the domain for an IP. Keep the two facts separately.
        val destRaw = connection.destination.orEmpty().ifBlank { connection.displayDestination().orEmpty() }
        val parsed = RequestEndpoint.fromCore(destRaw)
        val process = runCatching { connection.processInfo }.getOrNull()
        val packages = process?.let { names(it.packageNames()) }.orEmpty()
        val pid = runCatching { process?.processID }.getOrNull()?.takeIf { it > 0L }
        val uid = uidOf(runCatching { process?.userID }.getOrNull(), pid)
        val outbound = connection.outbound.orEmpty().ifBlank { connection.fromOutbound.orEmpty() }
        val type = connection.outboundType.orEmpty()
        val uplink = connection.uplinkTotal.takeIf { it > 0 } ?: connection.uplink
        val downlink = connection.downlinkTotal.takeIf { it > 0 } ?: connection.downlink
        val status = LiveConnStatus.of(connection.closedAt > 0L, uplink, downlink)
        return LiveConn(
            id = connection.id.orEmpty().ifBlank { destRaw },
            app = ownerHint(packages, process?.processPath),
            uid = uid,
            destHost = parsed.host,
            destPort = parsed.port,
            domain = connection.domain?.takeIf { it.isNotBlank() },
            outbound = outbound,
            via = LiveVia.of(outbound, type),
            uplink = uplink,
            downlink = downlink,
            rule = connection.rule?.takeIf { it.isNotBlank() },
            status = status,
            protocol = connection.protocol?.takeIf { it.isNotBlank() },
            pid = pid,
            createdAt = connection.createdAt,
            transport = connection.network?.takeIf { it.isNotBlank() },
            ipVersion = connection.ipVersion.takeIf { it == 4 || it == 6 },
            routeChain = runCatching { names(connection.chain()) }.getOrDefault(emptyList()),
            inbound = connection.inbound.orEmpty(),
            closedAt = connection.closedAt.takeIf { it > 0L },
        )
    }

    private fun uidOf(rawUid: Int?, pid: Long?): Int? = when {
        rawUid == null -> null
        rawUid > 0 -> rawUid
        rawUid == 0 && pid != null -> 0
        else -> null
    }

    /** Android returns every package of a UID. The order cannot identify the app that sent the request. */
    internal fun ownerHint(packages: List<String>, process: String?): String =
        packages.distinct().singleOrNull()?.takeIf { it.isNotBlank() } ?: process.orEmpty().ifBlank { "?" }

    private fun names(iterator: StringIterator?): List<String> {
        if (iterator == null) return emptyList()
        val out = mutableListOf<String>()
        while (iterator.hasNext()) {
            val name = iterator.next()
            if (!name.isNullOrBlank()) out += name
        }
        return out
    }
}
