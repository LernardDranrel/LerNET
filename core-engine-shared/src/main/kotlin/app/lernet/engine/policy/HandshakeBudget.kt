package app.lernet.engine.policy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** One server and the name LerNET shows the filter in the TLS handshake (SNI): the unit the filter counts on. */
@Serializable
data class HandshakeKey(val host: String, val port: Int, val sni: String) {
    override fun toString(): String = "$host:$port/$sni"

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** From a sing-box outbound; SNI falls back to the server name. Null for an outbound without a server. */
        fun fromOutboundJson(raw: String?): HandshakeKey? {
            val obj = raw?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
            return fromOutbound(obj)
        }

        fun fromOutbound(obj: JsonObject): HandshakeKey? {
            val server = obj["server"] as? JsonPrimitive ?: return null
            val host = server.takeIf { it.isString }?.contentOrNull?.trim()?.lowercase().orEmpty()
            if (host.isEmpty()) return null
            val port = when (val value = obj["server_port"]) {
                null, JsonNull -> 443
                else -> (value as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..65535 } ?: return null
            }
            val tls = obj["tls"] as? JsonObject
            val sni = when (val name = tls?.get("server_name")) {
                null, JsonNull -> host
                else -> (name as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()
                    ?.ifEmpty { host } ?: return null
            }
            return HandshakeKey(host, port, sni)
        }
    }
}

/**
 * At most [limit] new TLS handshakes that LerNET itself starts per server+SNI in [windowMs].
 *
 * Reports from the field (2026-10) say the filter freezes a server+SNI for minutes after more than
 * three handshakes in a minute. LerNET's own new connections count here: core starts, tunnel checks
 * that open a new connection, checks of backups and folder candidates, «Проверить все». Connections
 * that apps open through the running core are not ours to schedule and are not counted.
 *
 * All callers use elapsed milliseconds. Correcting a device's calendar must not change this window.
 */
class HandshakeBudget(
    private val limit: Int = LIMIT,
    private val windowMs: Long = WINDOW_MS,
) {
    init {
        require(limit > 0 && windowMs > 0L)
    }

    private val spent = HashMap<HandshakeKey, ArrayDeque<Long>>()
    private var lastSweep: Long? = null

    /** Time until one more handshake fits; 0 when it fits now. */
    @Synchronized
    fun waitMs(key: HandshakeKey, nowMs: Long): Long {
        val times = trimmed(key, nowMs) ?: return 0L
        if (times.size < limit) return 0L
        // Explicit starts can take the count above the limit. The first expiry may still
        // leave a full window. Wait for the earliest of the last 'limit' starts instead.
        val elapsed = (nowMs - times[times.size - limit]).coerceAtLeast(0L)
        return (windowMs - elapsed).coerceAtLeast(1L)
    }

    /** Takes a slot when one is free; false means wait [waitMs] first. */
    @Synchronized
    fun tryTake(key: HandshakeKey, nowMs: Long): Boolean {
        if (waitMs(key, nowMs) > 0L) return false
        remember(key, nowMs)
        return true
    }

    /** Records a handshake that happens anyway (a core start the user asked for). */
    @Synchronized
    fun record(key: HandshakeKey, nowMs: Long) {
        trimmed(key, nowMs)
        remember(key, nowMs)
    }

    private fun remember(key: HandshakeKey, nowMs: Long) {
        val times = spent.getOrPut(key) { ArrayDeque() }
        // Competing callers can read the clock before taking the lock in reverse order.
        times.addLast(maxOf(nowMs, times.lastOrNull() ?: nowMs))
    }

    @Synchronized
    fun used(key: HandshakeKey, nowMs: Long): Int = trimmed(key, nowMs)?.size ?: 0

    private fun trimmed(key: HandshakeKey, nowMs: Long): ArrayDeque<Long>? {
        val sweep = lastSweep
        if (sweep == null || nowMs - sweep >= windowMs) {
            // Do not retain endpoints from old checks of an entire subscription forever.
            spent.entries.removeAll { nowMs - it.value.last() >= windowMs }
            lastSweep = nowMs
        }
        val times = spent[key] ?: return null
        while (times.isNotEmpty() && nowMs - times.first() >= windowMs) times.removeFirst()
        if (times.isEmpty()) {
            spent.remove(key)
            return null
        }
        return times
    }

    companion object {
        const val LIMIT = 3
        const val WINDOW_MS = 60_000L
    }
}
