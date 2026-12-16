package app.lernet.vpn

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.engine.net.UnderlyingNetworkPolicy
import app.lernet.engine.redact.LerNetLog
import app.lernet.routing.ConnectionNetworkInventory
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Publishes the **underlay** (wifi/cell) to libbox, never the VPN TUN.
 *
 * SFA: registerDefaultNetworkCallback returns the VPN since Android P DP1.
 * We use a NOT_VPN request on every supported API, with best-matching callbacks on API 31+
 * and additionally reject TRANSPORT_VPN and the registered TUN name.
 */
object DefaultNetworkMonitor {
    private const val TAG = "LerNet.NetMon"
    private val listener = AtomicReference<InterfaceUpdateListener?>(null)
    private var listenerOwner: Any? = null
    private val underlay = AtomicReference<PhysicalLink?>(null)
    private val physical by lazy {
        PhysicalLinks { synchronized(this) { publishIdentity() } }
    }
    private val tunName = AtomicReference<String?>(null)
    private val fingerprint = AtomicReference<String?>(null)
    private val underlayToken = AtomicReference("none")
    private val mutableChanges = MutableStateFlow(0L)
    private val mutableInventory = MutableStateFlow(ConnectionNetworkInventory())
    val inventory = mutableInventory.asStateFlow()
    private var identity: AndroidConnectionNetworks? = null
    private var observedLocationNet: Network? = null
    private var locationRequested = false
    private var physicalIndex = -1
    private var nativeFactsReady = false
    private var lastNativeWire: String? = null

    /** Emits only actual underlay changes; repeated capabilities callbacks do not invalidate probes. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    fun currentTunName(): String? = tunName.get()

    @Volatile
    private var connectivity: ConnectivityManager? = null

    @Volatile
    private var registered = false

    // Observe the physical network for the whole process, including failed native starts.
    // Removing a libbox listener must not blind the deferred reconnection policy.
    private var processObservation = false

    private var callback: ConnectivityManager.NetworkCallback? = null
    private val facts = UnderlayCallbackState<Network, NetworkCapabilities, LinkProperties>()
    private val retryRegistration = Runnable {
        synchronized(this) {
            if ((processObservation || listener.get() != null) && !registered) connectivity?.let(::register)
        }
    }

    private class UnderlayCallback : ConnectivityManager.NetworkCallback {
        constructor() : super()

        @RequiresApi(31)
        constructor(flags: Int) : super(flags)

        override fun onAvailable(network: Network) = synchronized(DefaultNetworkMonitor) {
            if (callback !== this) return@synchronized
            facts.available(network)
            underlayNote("available", DiagKind.EDGE)
            if (underlyingNetwork() != network) clearUnderlay()
        }

        override fun onLost(network: Network) = synchronized(DefaultNetworkMonitor) {
            if (callback === this && facts.lost(network)) {
                val token = underlayToken.getAndSet("none")
                underlayNote("lost", DiagKind.EDGE, token)
                clearUnderlay()
            }
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            synchronized(DefaultNetworkMonitor) {
                if (callback === this && facts.isSelected(network)) {
                    observedLocationNet = network
                    underlayNote("caps", DiagKind.STATE)
                    facts.capabilities(network, NetworkCapabilities(capabilities))?.let {
                        publish(it.network, it.capabilities, it.link)
                    }
                }
            }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) =
            synchronized(DefaultNetworkMonitor) {
                if (callback === this) {
                    facts.link(network, properties)?.let {
                        publish(it.network, it.capabilities, it.link)
                    }
                }
            }
    }

    private val request: NetworkRequest =
        NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

    private val callbackHandler by lazy {
        Handler(HandlerThread("lernet-net").apply { start() }.looper)
    }

    @Synchronized fun attach(app: Application) {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        physical.start(manager, callbackHandler)
        if (identity == null) {
            identity = AndroidConnectionNetworks(app, callbackHandler, physical::isOnlyCellular) {
                synchronized(this) { publishIdentity() }
            }.also {
                it.start(::refreshIdentityAccess)
            }
        }
        connectivity = manager
        processObservation = true
        if (!registered) register(manager)
    }

    fun refreshIdentityAccess() {
        callbackHandler.post {
            synchronized(this) {
                val reader = identity ?: return@synchronized
                reader.refreshTelephonyObserver()
                if (Build.VERSION.SDK_INT >= 31 && locationRequested != reader.canReadSsid() && registered) {
                    // Switch callback flags when precision becomes available or is withdrawn. Keep the
                    // selected physical link and libbox listener across this permission-only change.
                    val manager = connectivity ?: return@synchronized
                    val previous = callback
                    callback = null
                    observedLocationNet = null
                    previous?.let { runCatching { manager.unregisterNetworkCallback(it) } }
                    register(manager)
                }
                publishIdentity()
            }
        }
    }

    @Synchronized fun enableNativeFacts() {
        nativeFactsReady = true
        publishIdentity()
    }

    @Synchronized internal fun currentWifiInfo(network: Network?): WifiInfo? {
        val snapshot = facts.snapshot()?.takeIf { it.network == network && network == underlyingNetwork() } ?: return null
        return identity?.currentWifiInfo(snapshot.capabilities, observedLocationNet == network)
    }

    private fun publishIdentity() {
        val snapshot = facts.snapshot()?.takeIf { it.network == underlyingNetwork() && physicalIndex > 0 }
        val value = runCatching {
            identity?.read(
                snapshot?.network, snapshot?.capabilities, snapshot?.link?.interfaceName,
                snapshot != null && snapshot.network == observedLocationNet
            )
        }.getOrNull() ?: ConnectionNetworkInventory()
        mutableInventory.value = value
        if (!nativeFactsReady) return
        val wire = physicalNetworkWire(value.current, physicalIndex)
        if (wire != lastNativeWire) {
            Libbox.setLerNetPhysicalNetwork(wire)
            lastNativeWire = wire
        }
    }

    fun registerTunName(name: String?) {
        tunName.set(name?.takeIf { it.isNotBlank() })
        LerNetLog.i(TAG, "registered TUN name=${tunName.get()}")
    }

    fun underlyingNetwork(): Network? = underlay.get()?.network

    /** May be called reentrantly by the network engine on a different native thread. */
    internal fun physicalInterfaces(): List<PhysicalLink> = physical.interfaces(underlay.get())

    @Synchronized
    fun setListener(next: InterfaceUpdateListener?, owner: Any?) {
        listenerOwner = owner.takeIf { next != null }
        listener.set(next)
        val manager = connectivity ?: return
        if (next != null && !registered) {
            register(manager)
        } else if (next != null) {
            facts.snapshot()?.let { publish(it.network, it.capabilities, it.link) }
        }
        if (next == null && !processObservation) {
            callbackHandler.removeCallbacks(retryRegistration)
            val previous = callback
            callback = null
            if (registered && previous != null) {
                runCatching { manager.unregisterNetworkCallback(previous) }
                    .onFailure { LerNetLog.w(TAG, "underlay unregister failed", it) }
            }
            registered = false
            facts.clear()
            clearUnderlay()
        }
    }

    @Synchronized fun removeListener(owner: Any) {
        // gomobile can supply a new Java proxy for the same Go listener on Close.
        // Platform ownership fences cleanup without relying on Java proxy identity.
        if (listenerOwner === owner) setListener(null, null)
    }

    private fun register(manager: ConnectivityManager) {
        callbackHandler.removeCallbacks(retryRegistration)
        locationRequested = identity?.canReadSsid() == true
        val next = if (Build.VERSION.SDK_INT >= 31 && locationRequested) {
            UnderlayCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO)
        } else {
            UnderlayCallback()
        }
        callback = next
        val result = runCatching {
            when {
                Build.VERSION.SDK_INT >= 31 ->
                    manager.registerBestMatchingNetworkCallback(request, next, callbackHandler)
                else -> manager.requestNetwork(request, next, callbackHandler)
            }
        }
        result.onFailure { error ->
            callback = null
            registered = false
            facts.clear()
            clearUnderlay()
            LerNetLog.e(TAG, "underlay callback register failed: ${error.message}", error)
            if (processObservation || listener.get() != null) callbackHandler.postDelayed(retryRegistration, 5_000)
        }
        result.onSuccess {
            registered = true
            LerNetLog.i(TAG, "underlay callback registered sdk=${Build.VERSION.SDK_INT}")
            bootstrap(manager)
        }
    }

    /** Called outside callback delivery. If a location permission changed during a handover,
     * the callback we retired may be the only one that would have reported the old network lost. */
    private fun bootstrap(manager: ConnectivityManager) {
        val retained = underlyingNetwork()
        val snapshot = try {
            val network = retained ?: manager.activeNetwork ?: return
            val caps = manager.getNetworkCapabilities(network)
            val link = manager.getLinkProperties(network)
            if (caps != null && link != null && isPhysicalInternet(caps)) PhysicalLink(network, caps, link) else null
        } catch (error: RuntimeException) {
            LerNetLog.w(TAG, "underlay bootstrap snapshot unavailable", error)
            null
        }
        facts.clear()
        if (snapshot == null) {
            if (retained != null) clearUnderlay()
            return
        }
        facts.available(snapshot.network)
        facts.capabilities(snapshot.network, snapshot.capabilities)
        facts.link(snapshot.network, snapshot.link)
        publish(snapshot.network, snapshot.capabilities, snapshot.link)
    }

    private fun isPhysicalInternet(caps: NetworkCapabilities): Boolean =
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)

    private fun clearUnderlay() {
        val hadLink = underlay.getAndSet(null) != null
        val hadFingerprint = fingerprint.getAndSet(null) != null
        if (hadLink || hadFingerprint) {
            mutableChanges.update { it + 1 }
        }
        physicalIndex = -1
        observedLocationNet = null
        publishIdentity()
        runCatching { listener.get()?.updateDefaultInterface("", -1, false, false) }
            .onFailure { LerNetLog.w(TAG, "native underlay loss delivery failed", it) }
    }

    private fun publish(network: Network, caps: NetworkCapabilities, link: LinkProperties) {
        val current = listener.get()
        val name = link.interfaceName
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        if (!UnderlyingNetworkPolicy.isUsableDefault(name, tunName.get(), vpn)) {
            clearUnderlay()
            LerNetLog.w(TAG, "skip default iface name=$name vpn=$vpn tun=${tunName.get()}")
            return
        }
        val index = runCatching { NetworkInterface.getByName(name)?.index ?: -1 }.getOrDefault(-1)
        val expensive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
        underlay.set(PhysicalLink(network, caps, link))
        physicalIndex = index
        publishIdentity()
        val nextFingerprint = buildString {
            append(network).append('|').append(name)
            append('|').append(link.linkAddresses.orEmpty().map { it.toString() }.sorted())
            append('|').append(link.dnsServers.orEmpty().mapNotNull { it.hostAddress }.sorted())
            append('|').append(link.routes.orEmpty().map { "${it.destination}:${it.gateway?.hostAddress}" }.sorted())
            append('|').append(if (Build.VERSION.SDK_INT >= 29) link.mtu else 0)
            if (Build.VERSION.SDK_INT >= 28) {
                append('|').append(link.isPrivateDnsActive).append('|').append(link.privateDnsServerName)
            }
        }
        if (fingerprint.getAndSet(nextFingerprint) != nextFingerprint) {
            mutableChanges.update { it + 1 }
            val token = "${transportToken(caps)}:$index:up"
            underlayToken.set(token)
            underlayNote("bound", DiagKind.EDGE, token)
            val privateDns = if (Build.VERSION.SDK_INT >= 28 && link.isPrivateDnsActive == true) {
                link.privateDnsServerName ?: "системный автоматический режим"
            } else {
                "выключен"
            }
            val dnsServers = link.dnsServers.orEmpty().mapNotNull { it.hostAddress }.joinToString()
            LerNetLog.i(TAG, "DNS исходной сети: $dnsServers; Private DNS: $privateDns")
        }
        LerNetLog.i(TAG, "default underlay name=$name index=$index net=$network")
        runCatching { current?.updateDefaultInterface(name, index, expensive, false) }
            .onFailure { LerNetLog.w(TAG, "native underlay delivery failed", it) }
    }

    private fun underlayNote(code: String, kind: DiagKind, state: String? = null) {
        LerNetLog.i(TAG, DiagnosticJournal.wire(DiagEvent.UNDERLAY_CALLBACK, kind, "code" to code, "state" to state))
    }
}

private fun transportToken(caps: NetworkCapabilities): String = when {
    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
    else -> "other"
}
