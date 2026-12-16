package app.lernet.ui.controls

import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RoutePatterns
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.RouteTestSeries

class PcbProbeSource(
    val networks: List<ConnectionNetworkSelector>,
    val platform: RoutePlatform? = null,
    val knownOwners: List<String> = emptyList(),
    val catalog: PcbProbeCatalog? = null,
) {
    val exceptions = catalog?.vpn?.takeIf { it.platform == platform }?.applications.orEmpty()
    val revision get() = catalog?.revision

    fun ownerError(owner: String): String? = when {
        owner.isBlank() || owner in exceptions -> null
        platform == RoutePlatform.WINDOWS && !RoutePatterns.processFileName(owner) && !RoutePatterns.processPath(owner) ->
            "Укажите имя файла или полный путь без кавычек, например C:\\Work\\Mail.exe"
        platform == RoutePlatform.ANDROID &&
            (
                owner.trim().startsWith('!') ||
                    RoutePatterns.token(ConditionKind.APP, owner.trim()) != owner.trim()
                ) ->
            "Укажите имя пакета, например com.example.mail"
        else -> null
    }
}

internal data class ProbeParameters(
    val destination: String,
    val country: String,
    val selector: ConnectionNetworkSelector?,
    val transport: String,
    val owner: String,
) {
    val description get() = listOf(transport.uppercase(), owner.trim(), country, selector?.caption().orEmpty())
        .filter(String::isNotBlank).joinToString(" · ")

    fun parse(platform: RoutePlatform?): RouteTestSeries.Draft {
        val facts = selector?.let { ConnectionNetworkFacts(it.transport, it.ssid, it.adapter, it.profile, it.simSlot, it.subscription) }
        return RouteTestSeries.parse(
            destination,
            PolicySimulationInput(
                geoCountry = country.takeIf { it.length == 2 },
                network = transport.takeIf(String::isNotBlank),
                packageName = owner.trim().takeIf { platform == RoutePlatform.ANDROID && it.isNotBlank() },
                connection = facts ?: ConnectionNetworkFacts(), connectionObserved = facts != null
            )
                .withWindowsProcess(owner.takeIf { platform == RoutePlatform.WINDOWS })
        )
    }
}
