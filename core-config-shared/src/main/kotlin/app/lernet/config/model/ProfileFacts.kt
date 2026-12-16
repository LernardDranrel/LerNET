package app.lernet.config.model

import app.lernet.routing.policy.PolicyDestinationAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Only these displayable facts cross the boundary into the comparison table. */
class ProfileFacts private constructor(private val fields: Map<String, String>, val readable: Boolean) {
    data class Row(val name: String, val first: String, val second: String) {
        val different get() = first != second
    }

    fun against(other: ProfileFacts): List<Row> =
        fields.map { (name, value) -> Row(name, value, other.fields.getValue(name)) }

    /** Search is restricted to what the comparison panel is allowed to display. */
    internal fun terms(): List<String> = buildList {
        for (key in listOf("Сервер", "Порт", "Протокол", "Транспорт")) {
            fields[key]?.takeUnless { it in setOf("—", "Скрыт", "Нет данных", "По умолчанию", "Другой") }?.let(::add)
        }
        for (key in listOf("TLS", "Reality", "uTLS", "Мультиплексирование")) {
            if (fields[key] == "Вкл.") add(key)
        }
    }

    companion object {
        private val protocols = setOf(
            "vless", "vmess", "trojan", "shadowsocks", "wireguard", "hysteria",
            "hysteria2", "tuic", "anytls", "socks", "http", "ssh", "shadowtls", "naive", "direct", "block"
        )
        private val transports = setOf("ws", "http", "grpc", "quic", "httpupgrade", "xhttp", "splithttp", "h2", "tcp")

        fun of(
            outbound: NormalizedOutbound?,
            count: Int,
            mode: String?,
            dns: String,
            hasDnsBlock: Boolean,
            hasExtensions: Boolean,
            subscription: Boolean
        ): ProfileFacts {
            val root = outbound?.let { runCatching { Json.parseToJsonElement(it.singBoxJson) as? JsonObject }.getOrNull() }
            fun JsonObject?.value(key: String) = (this?.get(key) as? JsonPrimitive)?.contentOrNull
            fun JsonObject?.part(key: String) = this?.get(key) as? JsonObject
            fun JsonObject?.enabled() = OutboundTls.enabled(this)
            fun state(on: Boolean) = when {
                root == null -> "Нет данных"
                on -> "Вкл."
                else -> "Выкл."
            }
            fun presence(on: Boolean) = if (on) "Есть" else "Нет"
            val tls = root.part("tls")
            val transport = root.part("transport").value("type")?.lowercase()
            val type = (root.value("type") ?: outbound?.type)?.lowercase()
            val server = root.value("server")
            val port = root.value("server_port")
            val browser = tls.enabled() && OutboundTls.supportsFingerprint(type) && OutboundTls.goEngine(tls)
            val client = when {
                !browser -> state(false)
                OutboundTls.realityEnabled(tls) && OutboundTls.disabledUtls(tls) -> "Вкл. для Reality"
                tls?.get("utls") == null -> "По умолчанию"
                else -> state(tls.part("utls").enabled())
            }
            return ProfileFacts(
                linkedMapOf(
                    "Протокол" to when (type) {
                        null -> "Нет данных"
                        in protocols -> type.uppercase()
                        else -> "Другой"
                    },
                    "Сервер" to (if (server == null) "—" else PolicyDestinationAddress.normalize(server) ?: "Скрыт"),
                    "Порт" to (port?.toIntOrNull()?.takeIf { it in 1..65535 }?.toString() ?: "—"),
                    "Транспорт" to when {
                        root == null -> "Нет данных"
                        transport.isNullOrBlank() -> "По умолчанию"
                        transport in transports -> transport.uppercase()
                        else -> "Другой"
                    },
                    "TLS" to state(tls.enabled()),
                    "Reality" to state(tls.enabled() && tls.part("reality").enabled()),
                    "uTLS" to client,
                    "Мультиплексирование" to state(root.part("multiplex").enabled()),
                    "Режим конфига" to when (mode) {
                        "PROXY" -> "Прокси"
                        "FULL_VPN" -> "VPN"
                        else -> "Общий"
                    },
                    "Политика DNS" to when (dns) {
                        "UNDERLAY" -> "Сеть"
                        "TUNNEL" -> "Туннель"
                        "PROFILE" -> "Из конфига"
                        else -> "Общая"
                    },
                    "Блок DNS" to presence(hasDnsBlock),
                    "Расширения" to presence(hasExtensions),
                    "Выходов" to count.toString(),
                    "Источник" to if (subscription) "Подписка" else "Своя копия",
                ),
                root != null
            )
        }
    }
}
