package app.lernet.ui.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.ProxyInfo
import android.net.RouteInfo
import android.net.Uri
import android.os.Build
import android.os.Process
import androidx.annotation.ChecksSdkIntAtLeast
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
        AndroidNetworkRecord(
            id = network.networkHandle.toString(), name = links?.interfaceName ?: "Сеть ${network.networkHandle}",
            transports = transports(caps), active = isActive,
            internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            ownerIsSelf = isOwnNetwork(Build.VERSION.SDK_INT, Process.myUid()) { caps?.ownerUid ?: -1 },
            addresses = links?.linkAddresses?.map { "${it.address.hostAddress}/${it.prefixLength}" }.orEmpty(),
            dns = links?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty(),
            routes = routes(links),
            mtu = if (Build.VERSION.SDK_INT >= 29) links?.mtu ?: 0 else 0,
            proxy = proxyDescription(links?.httpProxy),
            privateDns = privateDns(links),
            propertiesAvailable = links != null, capabilitiesAvailable = caps != null,
            interfaceIndex = links?.interfaceName?.let { name ->
                runCatching { NetworkInterface.getByName(name)?.index }.getOrNull()
            } ?: 0,
        )
    } ?: error("Во время чтения изменилась сеть. Обновите снимок.")

    private fun transports(caps: NetworkCapabilities?) = buildList {
        if (caps == null) return@buildList
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Мобильная сеть")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) add("Bluetooth")
        addNewTransports(caps)
    }

    private fun MutableList<String>.addNewTransports(caps: NetworkCapabilities) {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)) add("Wi-Fi Aware")
        if (Build.VERSION.SDK_INT >= 27 && caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)) add("LoWPAN")
        if (Build.VERSION.SDK_INT >= 31 && caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) add("USB")
        if (Build.VERSION.SDK_INT >= 34 && caps.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) add("Thread")
        if (Build.VERSION.SDK_INT >= 35 && caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)) add("Спутниковая сеть")
    }

    private fun proxyDescription(proxy: ProxyInfo?): String = when {
        proxy == null -> "Не указан для этой сети"
        proxy.pacFileUrl != Uri.EMPTY -> "PAC настроен · содержимое не загружается"
        else -> RequestEndpoint.format(proxy.host.orEmpty(), proxy.port)
    }

    private fun privateDns(links: LinkProperties?) =
        if (Build.VERSION.SDK_INT >= 28 && links?.isPrivateDnsActive == true) {
            links.privateDnsServerName ?: "Активен · автоматический режим"
        } else {
            "Android не сообщает, какой частный DNS активен"
        }

    private fun routes(links: LinkProperties?) = links?.routes?.map { route ->
        AndroidRoute(
            route.destination.toString(), routeGateway(route.gateway?.hostAddress),
            if (Build.VERSION.SDK_INT >= 33) route.type else null,
        )
    }?.distinct().orEmpty()
}

/** Never access the getter before its public API introduction in Android 11. */
@ChecksSdkIntAtLeast(api = 30, lambda = 2)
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
        val sections = AndroidNetworkSources(records, result.exceptionOrNull(), started)
        val sources = listOfNotNull(
            sections.adapters(), sections.routes(), sections.dns(), radioReader?.let { radio(it, started) },
            sections.vpn(), sections.limits(),
        )
        val snapshot = NetworkSnapshot(
            platform = "Android",
            startedAt = started, finishedAt = now(), userContext = "UID ${Process.myUid()}",
            adapters = records.map { r ->
                ObservedAdapter(
                    r.id, r.interfaceIndex, r.name, r.transports.joinToString(),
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
        val platform = findings(records).map { ObservationFindingGuide.explain(snapshot, it) }
        return snapshot.copy(findings = NetworkObservationAnalysis.analyze(snapshot) + platform)
    }

    private fun radio(reader: AndroidRadioReader, started: Long) =
        runCatching { AndroidRadioText.source(reader.read(), started) }.getOrElse {
            ObservationSource(
                "wlan", "Wi-Fi и мобильная сеть", "Сеть, через которую телефон выходит в интернет.",
                if (it is SecurityException) SourceState.ACCESS_DENIED else SourceState.ERROR,
                detail = "Android не отдал сведения о Wi-Fi и мобильной сети", capturedAt = started, complete = false
            )
        }

    private fun findings(records: List<AndroidNetworkRecord>) = buildList {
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
    }
}
