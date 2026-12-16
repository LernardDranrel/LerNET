package app.lernet.desktop

import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.site.RequestEndpoint
import java.net.InetAddress
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class LiveConnection(
    val id: String,
    val host: String,
    val destination: String,
    val process: String,
    val rule: String,
    val chains: List<String>,
    val upload: Long,
    val download: Long,
    val started: String,
    val network: String,
    val active: Boolean = true,
    val lastSeenAt: Long = 0,
    val inbound: String = "",
    val port: Int = 0,
    val startedAt: Long = 0,
    /** Captured at polling time. A later selection may reuse this tag for a different profile. */
    val primaryViaVpn: Boolean = false,
    /** A lost snapshot or shutdown cannot prove a particular flow ended silently. */
    val observationEnded: Boolean = false,
    val observedExit: String? = null,
)

data class CoreDiagnostics(
    val uploadTotal: Long = 0,
    val downloadTotal: Long = 0,
    val connections: List<LiveConnection> = emptyList(),
    val error: String = "",
)

/** The core exposes its Clash API only on localhost with a per-launch bearer token. */
class LocalCoreApi(
    val port: Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort },
    private val secret: String = UUID.randomUUID().toString(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = HttpClient.newBuilder().proxy(ProxySelector.of(null)).connectTimeout(Duration.ofSeconds(2)).build()

    fun inject(config: String, includeControl: Boolean = true): String {
        val root = json.parseToJsonElement(config).jsonObject
        val route = (root["route"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        val hasTun = (root["inbounds"] as? JsonArray).orEmpty().any {
            (it as? JsonObject)?.string("type") == "tun"
        }
        if (hasTun) route["find_process"] = JsonPrimitive(true)
        // A preview can be copied to the clipboard. The live controller token never belongs there.
        if (!includeControl) return JsonObject(root + ("route" to JsonObject(route))).toString()
        val experimental = (root["experimental"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        experimental["clash_api"] = buildJsonObject {
            put("external_controller", "127.0.0.1:$port")
            put("secret", secret)
        }
        return JsonObject(
            root.toMutableMap().apply {
                put("route", JsonObject(route))
                put("experimental", JsonObject(experimental))
            }
        ).toString()
    }

    fun poll(): CoreDiagnostics {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/connections"))
            .timeout(Duration.ofSeconds(3))
            .header("Authorization", "Bearer $secret")
            .GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200) { "API ядра: HTTP ${response.statusCode()}" }
        val root = json.parseToJsonElement(response.body()).jsonObject
        // A missing or malformed collection is an interrupted poll. Treating it as a valid
        // empty list would falsely close every live request.
        val entries = root["connections"]
        check(entries is JsonArray || entries == JsonNull) { "Не получен список соединений" }
        val connections = (entries as? JsonArray).orEmpty().map { element ->
            val row = element.jsonObject
            check(row.string("id").isNotBlank()) { "В ответе ядра пропущен идентификатор соединения" }
            val metadata = checkNotNull(row["metadata"]).jsonObject
            val started = row.string("start")
            val port = metadata.string("destinationPort").toIntOrNull()?.takeIf { it in 1..65535 } ?: 0
            LiveConnection(
                id = row.string("id"),
                host = metadata.string("host"),
                destination = RequestEndpoint.format(metadata.string("destinationIP"), port),
                process = metadata.string("processPath").ifBlank { metadata.string("process") },
                rule = row.string("rule"),
                chains = (row["chains"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull },
                upload = row.counter("upload"),
                download = row.counter("download"),
                started = started,
                network = metadata.string("network"),
                inbound = metadata.string("type").substringAfterLast('/'),
                port = port,
                startedAt = runCatching { Instant.parse(started).toEpochMilli() }.getOrDefault(0),
            )
        }
        return CoreDiagnostics(root.counter("uploadTotal"), root.counter("downloadTotal"), connections)
    }

    fun delay(outboundTag: String, url: String, timeoutMs: Int = 30_000): Long {
        val response = delayResponse(outboundTag, url, timeoutMs)
        check(response.statusCode() == 200) {
            val body = response.body().trim()
            val detail = runCatching {
                val error = json.parseToJsonElement(body).jsonObject
                (error["message"] ?: error["error"])?.jsonPrimitive?.contentOrNull
            }.getOrNull().orEmpty().ifBlank { body }.replace('\r', ' ').replace('\n', ' ').take(160)
            val reason = if (response.statusCode() == 504) "истёк лимит $timeoutMs мс" else detail
            "Проверка VPN: HTTP ${response.statusCode()}" +
                reason.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty() +
                detail.takeIf { it.isNotBlank() && it != reason }?.let { " ($it)" }.orEmpty()
        }
        return json.parseToJsonElement(response.body()).jsonObject.long("delay")
            .takeIf { it > 0 } ?: error("Проверка VPN не вернула задержку")
    }

    fun probeBoost(tag: String, url: String, timeoutMs: Int): BoostProbe? = runCatching {
        val response = delayResponse(tag, url, timeoutMs)
        when (response.statusCode()) {
            200 -> json.parseToJsonElement(response.body()).jsonObject.long("delay")
                .takeIf { it > 0 }?.let { BoostProbe.reply(it.toInt()) }
            504 -> BoostProbe(BoostOutcome.TIMEOUT)
            503 -> BoostProbe.failure(
                runCatching {
                    json.parseToJsonElement(response.body()).jsonObject["message"]?.jsonPrimitive?.contentOrNull
                }.getOrNull().orEmpty()
            )
            else -> null
        }
    }.getOrNull()

    fun selectBoost(selector: String, tag: String): Boolean = runCatching {
        val body = buildJsonObject { put("name", tag) }.toString()
        val request = request("/proxies/${pathSegment(selector)}", Duration.ofSeconds(2))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body)).build()
        client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 204
    }.getOrDefault(false)

    private fun delayResponse(tag: String, url: String, timeoutMs: Int): HttpResponse<String> {
        val target = URLEncoder.encode(url, Charsets.UTF_8)
        val location = "/proxies/${pathSegment(tag)}/delay?url=$target&timeout=$timeoutMs"
        val request = request(location, Duration.ofMillis(timeoutMs.toLong() + 2_000)).GET().build()
        return client.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun request(path: String, timeout: Duration) = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
        .timeout(timeout).header("Authorization", "Bearer $secret")

    private fun pathSegment(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    private fun JsonObject.counter(key: String): Long = checkNotNull(this[key]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0L }) {
        "Некорректный счётчик ядра"
    }

    private fun JsonObject.string(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.long(key: String): Long = this[key]?.jsonPrimitive?.longOrNull ?: 0L
}
