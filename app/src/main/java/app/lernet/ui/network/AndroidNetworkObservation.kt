package app.lernet.ui.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.net.Uri
import android.os.Build
import android.os.Process
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.NetworkObservationAnalysis
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationFindingGuide
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedRoute
import app.lernet.engine.net.observation.SourceState
import app.lernet.engine.site.RequestEndpoint
import app.lernet.vpn.readSnapshot
import java.net.NetworkInterface

/** An injectable read boundary: no requestNetwork, VPN permission or network probes. */
internal fun interface AndroidNetworkReader {
    fun read(): List<AndroidNetworkRecord>
}

/** Keep the action on the actual entry. Two routes can have the same prefix and gateway. */
internal data class AndroidRoute(val prefix: String, val gateway: String, val type: Int? = null) {
    val forwardingCandidate get() = when (type) {
        null, RouteInfo.RTN_UNICAST -> true
        else -> false
    }

    val action get() = when (type) {
        null -> "Android не передал тип маршрута"
        RouteInfo.RTN_UNICAST -> "Передача трафика"
        RouteInfo.RTN_UNREACHABLE -> "Недоступное назначение · трафик отклоняется"
        RouteInfo.RTN_THROW -> "Продолжить поиск в другой таблице"
        else -> "Неизвестный тип маршрута ($type)"
    }
}

internal data class AndroidNetworkRecord(
    val id: String,
    val name: String,
    val transports: List<String>,
    val active: Boolean,
    val internet: Boolean,
    val validated: Boolean,
    val vpn: Boolean,
    val ownerIsSelf: Boolean,
    val addresses: List<String>,
    val dns: List<String>,
    val routes: List<AndroidRoute>,
    val mtu: Int,
    val proxy: String,
    val privateDns: String,
    val propertiesAvailable: Boolean = true,
    val capabilitiesAvailable: Boolean = true,
    val interfaceIndex: Int = 0,
)

internal class ConnectivityNetworkReader(context: Context) : AndroidNetworkReader {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    override fun read(): List<AndroidNetworkRecord> = manager.readSnapshot { network, isActive ->
        val caps = manager.getNetworkCapabilities(network)
        val links = manager.getLinkProperties(network)
        val transports = buildList {
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("Wi-Fi")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("Мобильная сеть")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("Ethernet")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) == true) add("Bluetooth")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE) == true) add("Wi-Fi Aware")
            if (Build.VERSION.SDK_INT >= 27 && caps?.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN) == true) add("LoWPAN")
            if (Build.VERSION.SDK_INT >= 31 && caps?.hasTransport(NetworkCapabilities.TRANSPORT_USB) == true) add("USB")
            if (Build.VERSION.SDK_INT >= 34 && caps?.hasTransport(NetworkCapabilities.TRANSPORT_THREAD) == true) add("Thread")
            if (Build.VERSION.SDK_INT >= 35 && caps?.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE) == true) add("Спутниковая сеть")
        }
        AndroidNetworkRecord(
            id = network.networkHandle.toString(), name = links?.interfaceName ?: "Сеть ${network.networkHandle}",
            transports = transports, active = isActive,
            internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            ownerIsSelf = if (Build.VERSION.SDK_INT >= 30) caps?.ownerUid == Process.myUid() else false,
            addresses = links?.linkAddresses?.map { "${it.address.hostAddress}/${it.prefixLength}" }.orEmpty(),
            dns = links?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty(),
            routes = links?.routes?.map { route ->
                AndroidRoute(
                    route.destination.toString(), routeGateway(route.gateway?.hostAddress),
                    if (Build.VERSION.SDK_INT >= 33) route.type else null,
                )
            }?.distinct().orEmpty(),
            mtu = if (Build.VERSION.SDK_INT >= 29) links?.mtu ?: 0 else 0,
            proxy = links?.httpProxy?.let { proxy ->
                if (proxy.pacFileUrl != Uri.EMPTY) {
                    "PAC настроен · содержимое не загружается"
                } else {
                    RequestEndpoint.format(proxy.host.orEmpty(), proxy.port)
                }
            } ?: "Не указан для этой сети",
            privateDns = if (Build.VERSION.SDK_INT >= 28 && links?.isPrivateDnsActive == true) {
                links.privateDnsServerName ?: "Активен · автоматический режим"
            } else {
                "Android не сообщает, какой частный DNS активен"
            },
            propertiesAvailable = links != null, capabilitiesAvailable = caps != null,
            interfaceIndex = links?.interfaceName?.let { name ->
                runCatching { NetworkInterface.getByName(name)?.index }.getOrNull()
            } ?: 0,
        )
    } ?: error("Во время чтения изменилась сеть. Обновите снимок.")
}

/** Never access the getter before its public API introduction in Android 11. */
internal fun isOwnNetwork(sdk: Int, ownUid: Int, ownerUid: () -> Int): Boolean = sdk >= 30 && ownerUid() == ownUid

private fun routeGateway(address: String?): String = address?.takeUnless { it == "0.0.0.0" || it == "::" || it == "0:0:0:0:0:0:0:0" }
    ?: "на интерфейсе"

internal class AndroidNetworkCollector(
    /** Wi-Fi and mobile details; first so that `AndroidNetworkCollector { records }` keeps meaning the network reader. */
    private val radioReader: AndroidRadioReader? = null,
    private val reader: AndroidNetworkReader,
) {
    fun collect(now: () -> Long = System::currentTimeMillis): NetworkSnapshot {
        val started = now()
        val result = runCatching { reader.read() }
        val records = result.getOrDefault(emptyList())
        val failure = result.exceptionOrNull()
        val state = when {
            failure is SecurityException -> SourceState.ACCESS_DENIED
            failure != null -> SourceState.ERROR
            records.isEmpty() -> SourceState.EMPTY
            else -> SourceState.AVAILABLE
        }
        val linksComplete = failure == null && records.all { it.propertiesAvailable }
        val capsComplete = failure == null && records.all { it.capabilitiesAvailable }
        val sources = listOfNotNull(
            ObservationSource(
                "adapters", "Сети и интерфейсы",
                "Сети, которые Android разрешает видеть LerNET. Это не полный список устройства.", state,
                records.map { r ->
                    EvidenceRow(
                        r.id, r.name,
                        linkedMapOf(
                            "Подключение" to r.transports.joinToString(" · ").ifBlank { "Тип не передан или пока не распознан" },
                            "Путь приложений" to if (r.active) "Сеть по умолчанию для LerNET" else "Дополнительная видимая сеть",
                            "Адреса устройства" to r.addresses.joinToString().ifBlank { "Не переданы системой" },
                            "MTU" to if (r.mtu > 0) "${r.mtu} байт" else "Не передан",
                            "Системная проверка интернета" to
                                if (!r.capabilitiesAvailable) {
                                    "Свойства недоступны"
                                } else if (r.validated) {
                                    "Android подтвердил доступ"
                                } else {
                                    "Android не подтвердил доступ"
                                },
                            "Доступ к данным" to if (r.propertiesAvailable &&
                                r.capabilitiesAvailable
                            ) {
                                "Свойства получены"
                            } else {
                                "Часть свойств недоступна"
                            },
                        )
                    )
                },
                detail = failure?.let {
                    if (it is SecurityException) {
                        "Android запретил чтение сведений сети"
                    } else {
                        "Не удалось прочитать согласованный снимок; обновите данные"
                    }
                }.orEmpty(),
                capturedAt = started, complete = linksComplete && capsComplete
            ),
            ObservationSource(
                "routes", "Маршруты", "Пути из LinkProperties. Android не раскрывает полную таблицу и метрики ОС.", state,
                records.flatMap { r ->
                    r.routes.distinct().map { route ->
                        val id = "${r.id}|${route.prefix}|${route.gateway}|${route.type ?: "unknown"}"
                        EvidenceRow(
                            id, route.prefix,
                            mapOf(
                                "Следующий узел" to route.gateway,
                                "Интерфейс" to r.name,
                                "Семейство" to if (':' in route.prefix) "IPv6" else "IPv4",
                                "Действие" to route.action,
                            )
                        )
                    }
                },
                capturedAt = started, complete = linksComplete
            ),
            ObservationSource(
                "dns", "DNS и прокси", "Настройки адресов сайтов для каждой видимой сети. PAC-файлы не загружаются.", state,
                records.map { r ->
                    EvidenceRow(
                        r.id, r.name,
                        linkedMapOf(
                            "DNS" to r.dns.joinToString().ifBlank { "Не переданы системой" },
                            "Частный DNS" to r.privateDns, "Прокси" to r.proxy
                        )
                    )
                },
                capturedAt = started, complete = linksComplete
            ),
            radioReader?.let { radio ->
                runCatching { AndroidRadioText.source(radio.read(), started) }.getOrElse {
                    ObservationSource(
                        "wlan", "Wi-Fi и мобильная сеть", "Сеть, через которую телефон выходит в интернет.",
                        if (it is SecurityException) SourceState.ACCESS_DENIED else SourceState.ERROR,
                        detail = "Android не отдал сведения о Wi-Fi и мобильной сети", capturedAt = started, complete = false
                    )
                }
            },
            ObservationSource(
                "vpn", "VPN", "Видимый VPN-адаптер не раскрывает настройки чужого приложения.",
                if (failure != null) {
                    state
                } else if (records.none { it.vpn }) {
                    SourceState.EMPTY
                } else {
                    SourceState.AVAILABLE
                },
                records.filter { it.vpn }.map { r ->
                    EvidenceRow(
                        r.id, r.name,
                        mapOf(
                            "Владелец" to if (r.ownerIsSelf) "LerNET · UID совпадает с приложением" else "Android не раскрыл владельца",
                            "Протокол" to "Не передан Android",
                            "Путь" to if (r.active) "По умолчанию для LerNET" else "Видимая дополнительная сеть"
                        )
                    )
                },
                capturedAt = started, complete = capsComplete
            ),
            ObservationSource(
                "platform-limits", "Границы наблюдения",
                "Обычное приложение Android видит свою область сети. Права root не требуются.", SourceState.UNSUPPORTED,
                detail = "Чужие процессы, фильтры ОС, полная таблица маршрутов и внутренние настройки другого VPN скрыты Android. " +
                    "Отсутствие VPN в этом снимке не доказывает, что на устройстве его нет.",
                capturedAt = started
            ),
        )
        val snapshot = NetworkSnapshot(
            platform = "Android",
            startedAt = started, finishedAt = now(), userContext = "UID ${Process.myUid()}",
            adapters = records.map { r ->
                ObservedAdapter(
                    r.id, r.interfaceIndex, r.name,
                    r.transports
                        .joinToString(),
                    true, r.vpn, r.addresses, r.dns, mtu = r.mtu.takeIf { it > 0 }
                )
            },
            routes = records.flatMap { r ->
                r.routes.distinct().filter { it.forwardingCandidate }.map { route ->
                    ObservedRoute(
                        route.prefix, route.gateway, r.id, r.interfaceIndex, 0,
                        store = "Android LinkProperties · метрика не раскрывается", metricsKnown = false,
                    )
                }
            },
            sources = sources,
        )
        return snapshot.copy(
            findings = NetworkObservationAnalysis.analyze(snapshot) + buildList {
                records.filter { it.active }
                    .forEach { r ->
                        add(
                            NetworkFinding(
                                "android-default", "Сейчас выбран ${r.transports.joinToString().ifBlank { r.name }}",
                                "Это сеть по умолчанию именно для LerNET на момент снимка. Отдельные приложения могут иметь другой путь.",
                                FindingKind.FACT, listOf("adapters"), listOf(r.name)
                            )
                        )
                    }
                records.filter {
                    it.active && it.capabilitiesAvailable && !it.validated
                }.forEach { r ->
                    add(
                        NetworkFinding(
                            "android-unvalidated", "Android не подтвердил интернет",
                            "Системная проверка для ${r.name} не подтвердила доступ. " +
                                "Это повод проверить соединение, а не доказательство мёртвого туннеля.",
                            FindingKind.INSUFFICIENT_DATA, listOf("adapters")
                        )
                    )
                }
            }.map { ObservationFindingGuide.explain(snapshot, it) }
        )
    }
}
