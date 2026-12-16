package app.lernet.vpn

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import app.lernet.engine.redact.LerNetLog

internal typealias PhysicalLink = UnderlayCallbackState.Facts<Network, NetworkCapabilities, LinkProperties>

/** A passive, process-wide callback. Never request that a second radio come up. */
internal class PhysicalLinks(onCellularChanged: () -> Unit) {
    private val catalog = LinkCatalog<Network, NetworkCapabilities, LinkProperties>(
        cellular = { caps ->
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        },
        onCellularChanged,
    )
    private var started = false

    /** All writes run on the monitor handler. Synchronous JNI readers get an immutable snapshot. */
    private val events = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = catalog.available(network)
        override fun onLost(network: Network) = catalog.lost(network)
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            catalog.capabilities(network, NetworkCapabilities(caps))
        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = catalog.link(network, link)
    }

    fun start(manager: ConnectivityManager, handler: Handler) {
        if (started) return
        started = true
        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .build()
        fun register() {
            try {
                manager.registerNetworkCallback(request, events, handler)
            } catch (error: RuntimeException) {
                LerNetLog.w("LerNet.NetMon", "physical interface callback unavailable", error)
                handler.postDelayed(::register, 30_000L)
            }
        }
        register()
    }

    fun isOnlyCellular(network: Network) = catalog.onlyCellular == network

    fun interfaces(bound: PhysicalLink?): List<PhysicalLink> = catalog.links(bound)
}

/** A best-network callback alone cannot tell whether a second data SIM is online. */
internal class LinkCatalog<N : Any, C : Any, L : Any>(
    private val cellular: (C) -> Boolean,
    private val onCellularChanged: () -> Unit,
) {
    private class Entry<C, L>(var capabilities: C? = null, var link: L? = null)
    private val seen = linkedMapOf<N, Entry<C, L>>()

    @Volatile private var complete = emptyList<UnderlayCallbackState.Facts<N, C, L>>()

    @Volatile var onlyCellular: N? = null
        private set

    fun available(network: N) {
        if (network in seen) return
        seen[network] = Entry()
        publish()
    }

    fun capabilities(network: N, value: C) {
        val entry = seen[network] ?: return
        entry.capabilities = value
        publish()
    }

    fun link(network: N, value: L) {
        val entry = seen[network] ?: return
        entry.link = value
        publish()
    }

    fun lost(network: N) {
        if (seen.remove(network) != null) publish()
    }

    /** The selected link can arrive before the passive listener and is authoritative for its own handle. */
    fun links(bound: UnderlayCallbackState.Facts<N, C, L>?): List<UnderlayCallbackState.Facts<N, C, L>> {
        val known = complete
        return if (bound == null) known else listOf(bound) + known.filterNot { it.network == bound.network }
    }

    private fun publish() {
        complete = seen.mapNotNull { (network, entry) ->
            val caps = entry.capabilities ?: return@mapNotNull null
            val link = entry.link ?: return@mapNotNull null
            UnderlayCallbackState.Facts(network, caps, link)
        }
        // If a second link has just arrived, don't infer a SIM until its type is known.
        val next = if (seen.values.any { it.capabilities == null }) {
            null
        } else {
            seen.filterValues { it.capabilities?.let(cellular) == true }.keys.singleOrNull()
        }
        if (onlyCellular != next) {
            onlyCellular = next
            onCellularChanged()
        }
    }
}
