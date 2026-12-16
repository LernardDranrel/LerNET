package app.lernet.engine.net

import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.IpPrefix
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer

/** Public routing information, not proof of ownership of a physical router. */
data class HopNetworkDetails(
    val asn: Int?,
    val holder: String?,
    val prefix: String?,
    val ptr: String?,
    val registeredTo: String?,
    val source: String? = null,
) {
    val displayHolder: String? get() = if (source == null) holder else listOfNotNull(holder, source).joinToString(" · ")
}

/** Parses registry replies and caches them within one user-initiated lookup. */
class RipeStatHopDetails(
    private val fetch: (String, String) -> String?,
) {
    private val cache = ConcurrentHashMap<String, HopNetworkDetails>()

    @Volatile private var retryAfterMs: Long = 0

    fun lookup(ip: String): HopNetworkDetails? {
        if (IpScope.isSkipped(ip)) return null
        return cache[ip] ?: fetchDetails(ip)?.also { cache[ip] = it }
    }

    private fun fetchDetails(ip: String): HopNetworkDetails? {
        if (System.currentTimeMillis() < retryAfterMs) return null
        val networkReply = fetch("network-info", ip)
        if (networkReply == null) {
            retryAfterMs = System.currentTimeMillis() + 60_000
            return null
        }
        val network = parseNetwork(networkReply)
        val holder = network.first?.let { asn -> parseHolder(fetch("as-overview", "AS$asn")) }
        val ptr = parsePtr(fetch("reverse-dns-ip", ip))
        val registeredTo = parseWhois(fetch("whois", ip))
        val hasNetwork = network.first != null || network.second != null || holder != null
        if (!hasNetwork && ptr == null && registeredTo == null) return null
        return HopNetworkDetails(network.first, holder, network.second, ptr, registeredTo)
    }

    internal fun parseNetwork(raw: String?): Pair<Int?, String?> = runCatching {
        val data = data(raw) ?: return@runCatching null to null
        val asn = data["asns"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content?.toIntOrNull()?.takeIf { it > 0 }
        val prefix = data["prefix"]?.jsonPrimitive?.content?.takeIf { IpPrefix.parse(it) != null }
        asn to prefix
    }.getOrDefault(null to null)

    internal fun parseHolder(raw: String?): String? =
        runCatching { data(raw)?.get("holder")?.jsonPrimitive?.content?.trim() }
            .getOrNull()?.takeIf { it.usable(160) }

    internal fun parsePtr(raw: String?): String? =
        runCatching { data(raw)?.get("result")?.jsonPrimitive?.content?.trim()?.trimEnd('.') }
            .getOrNull()
            ?.takeIf { it.usable(253) && it.none(Char::isWhitespace) }

    internal fun parseWhois(raw: String?): String? = runCatching {
        val records = data(raw)?.get("records")?.jsonArray ?: return@runCatching null
        val fields = records.flatMap { record -> record.jsonArray.map { it.jsonObject } }
        val keys = listOf("org-name", "orgname", "owner", "organization", "descr", "netname")
        keys.firstNotNullOfOrNull { wanted ->
            fields.firstOrNull { it["key"]?.jsonPrimitive?.content?.lowercase() == wanted }
                ?.get("value")?.jsonPrimitive?.content?.trim()
                ?.takeIf { it.usable(160) }
        }
    }.getOrNull()

    private fun String.usable(limit: Int) = length in 1..limit &&
        this != "null" &&
        none { it.isISOControl() || it.category == CharCategory.FORMAT }

    private fun data(raw: String?): JsonObject? = try {
        raw?.let { Json.parseToJsonElement(it).jsonObject["data"]?.jsonObject }
    } catch (_: IllegalArgumentException) {
        null
    }
}

private val ripeClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
}

/** One explicit, cancellable reading of measured public hops. It is never run by the TCP or ICMP checks. */
class HopReferenceSession(
    private val path: AppTraffic.Binding,
    private val reader: ((String, String) -> String?)? = null,
) : AutoCloseable {
    private val cancelled = AtomicBoolean()
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    private val registry = RipeStatHopDetails { endpoint, resource ->
        checkActive()
        val result = if (reader == null) get(endpoint, resource) else reader.invoke(endpoint, resource)
        checkActive()
        result
    }

    private fun checkActive() {
        path.requireCurrent()
        if (cancelled.get()) throw CancellationException("Reference cancelled")
    }

    suspend fun collect(
        addresses: List<String>,
        onProgress: (completed: Int, results: Map<String, HopNetworkDetails>) -> Unit,
    ): Map<String, HopNetworkDetails> = coroutineScope {
        path.proxy()
        val targets = eligible(addresses)
        val guard = launch(start = CoroutineStart.UNDISPATCHED) {
            AppTraffic.bindings.first { it !== path }
            close()
        }
        try {
            val found = linkedMapOf<String, HopNetworkDetails>()
            var count = 0
            // At most three independent requests at a time. Never start the next group after Cancel.
            for (batch in targets.chunked(3)) {
                ensureActive()
                checkActive()
                val results = batch.map { ip ->
                    async(Dispatchers.IO) { ip to registry.lookup(ip) }
                }.awaitAll()
                checkActive()
                results.forEach { (ip, fields) -> if (fields != null) found[ip] = fields }
                count += results.size
                onProgress(count, found.toMap())
            }
            checkActive()
            found.toMap()
        } finally {
            guard.cancel()
            close()
        }
    }

    private fun get(endpoint: String, resource: String): String? {
        if (!resource.matches(Regex("[A-Za-z0-9:.]+"))) return null
        val request = Request.Builder()
            .url("https://stat.ripe.net/data/$endpoint/data.json?resource=$resource")
            .header("Accept", "application/json")
            .build()
        val call = path.client(ripeClient).newCall(request)
        calls += call
        return try {
            checkActive()
            call.execute().use { response ->
                if (response.code != 200) return null
                val source = response.body?.source() ?: return null
                val buffer = Buffer()
                while (buffer.size <= 65_536L && source.read(buffer, 65_537L - buffer.size) != -1L) Unit
                buffer.takeIf { it.size <= 65_536L }?.readUtf8()
            }
        } catch (_: IOException) {
            checkActive()
            null
        } finally {
            calls.remove(call)
        }
    }

    override fun close() {
        cancelled.set(true)
        calls.forEach { it.cancel() }
    }

    companion object {
        fun eligible(addresses: List<String>) = addresses.asSequence()
            .filter { !IpScope.isSkipped(it) }.distinct().take(30).toList()
    }
}
