@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package app.lernet.vpn

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TelephonyNetworkSpecifier
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.provider.Settings
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.lernet.routing.ConnectionNetworkChoice
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import java.security.MessageDigest
import java.util.concurrent.Executor
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** An inaccessible switch must never count as permission to expose a cached SSID. */
internal fun locationForWifi(app: Context): Boolean? = try {
    if (Build.VERSION.SDK_INT >= 28) {
        app.getSystemService(LocationManager::class.java)?.isLocationEnabled
    } else {
        legacyLocationForWifi(app)
    }
} catch (_: RuntimeException) {
    null
}

internal fun legacyLocationForWifi(app: Context): Boolean? =
    Settings.Secure.getInt(app.contentResolver, Settings.Secure.LOCATION_MODE, -1)
        .takeIf { it >= 0 }?.let { it != Settings.Secure.LOCATION_MODE_OFF }

internal data class DataSim(val id: Int, val slot: Int?, val name: String)

/** Subscription IDs are device-local. A rule imported on another device must never select its unrelated SIM 1. */
internal fun subscriptionScope(androidId: String?): String? {
    val id = androidId?.lowercase()?.takeIf {
        it.length in 1..16 &&
            it.all { digit -> digit in '0'..'9' || digit in 'a'..'f' } &&
            it.any { digit -> digit != '0' } &&
            it != "9774d56d682e549c"
    } ?: return null
    return MessageDigest.getInstance("SHA-256").digest("LerNET physical subscription v1/$id".toByteArray())
        .joinToString("") { "%02x".format(it) }
}

internal fun observedMobile(
    sims: List<DataSim>,
    scope: String?,
    physicalSubId: Int?,
    activeDataId: Int?,
    unambiguous: Boolean,
): ConnectionNetworkFacts {
    val id = physicalSubId ?: activeDataId?.takeIf { unambiguous }
    val selected = sims.singleOrNull { it.id == id }
    return ConnectionNetworkFacts(
        transport = "cellular", simSlot = selected?.slot,
        subscription = if (scope != null && id != null) "$scope:$id" else "",
        subscriptionName = selected?.name.orEmpty(),
    )
}

internal fun physicalNetworkWire(facts: ConnectionNetworkFacts, index: Int): String = buildJsonObject {
    if (index > 0 && facts.transport.isNotEmpty()) {
        put("index", index)
        put("transport", facts.transport)
        if (facts.adapter.isNotEmpty()) put("adapter", facts.adapter)
        if (facts.ssid.isNotEmpty()) put("ssid", facts.ssid)
        facts.simSlot?.let { put("sim_slot", it) }
        if (facts.subscription.isNotEmpty()) put("subscription", facts.subscription)
    }
}.toString()

/** WifiInfo.getSSID wraps UTF-8 in quotes; unquoted hex is a different, binary network name. */
internal fun readableSsid(raw: String?): String {
    if (raw == null || raw == WifiManager.UNKNOWN_SSID || raw.length < 2) return ""
    if (raw.first() != '"' || raw.last() != '"') return ""
    return raw.substring(1, raw.lastIndex)
}

/** Reads facts for the already-selected NOT_VPN network. It never requests a different data network. */
internal class AndroidConnectionNetworks(
    private val app: Application,
    private val handler: Handler,
    private val soleDataNetwork: (Network) -> Boolean,
    private val onIdentityChanged: () -> Unit,
) {
    private val subscriptionManager = app.getSystemService(SubscriptionManager::class.java)
    private val telephony = app.getSystemService(TelephonyManager::class.java)
    private val hasTelephony = app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) ||
        app.packageManager.hasSystemFeature("android.hardware.telephony.subscription")
    private val scope by lazy {
        // Never export a raw identifier. Bind a confirmed SIM rule to this device,
        // even across reinstalls. Changing this derivation would invalidate existing rules.
        subscriptionScope(runCatching { Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull())
    }
    private val executor = Executor { work -> handler.post(work) }

    @Volatile private var stopTelephonyObserver: (() -> Unit)? = null
    private var phoneObservation = 0L

    @Volatile private var lastActiveId: Int? = null
    private var knownSims: List<DataSim>? = null

    fun start(onLocationSettingChanged: () -> Unit) {
        val locationMode = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = onLocationSettingChanged()
        }
        ContextCompat.registerReceiver(
            app,
            locationMode,
            IntentFilter(LocationManager.MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        handler.post(::refreshTelephonyObserver)
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED
    fun canReadSsid() = granted(Manifest.permission.ACCESS_FINE_LOCATION) && locationForWifi(app) == true

    /** Called on the monitor handler; registration delivers future changes even if the data interface stays up. */
    @SuppressLint("MissingPermission")
    fun refreshTelephonyObserver() {
        if (!hasTelephony || !granted(Manifest.permission.READ_PHONE_STATE)) {
            if (stopTelephonyObserver != null) phoneObservation++
            stopTelephonyObserver?.invoke()
            stopTelephonyObserver = null
            lastActiveId = null
            invalidateSims()
            return
        }
        if (stopTelephonyObserver != null || subscriptionManager == null) return
        val generation = ++phoneObservation
        val subscriptions = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                if (generation == phoneObservation) {
                    invalidateSims()
                    onIdentityChanged()
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                subscriptionManager.addOnSubscriptionsChangedListener(executor, subscriptions)
            } else {
                subscriptionManager.addOnSubscriptionsChangedListener(subscriptions)
            }
        }.getOrElse { return }
        val stopData = runCatching {
            when {
                telephony == null || Build.VERSION.SDK_INT < 29 -> null
                Build.VERSION.SDK_INT >= 31 -> watchActiveData31(telephony, executor) { activeDataChanged(generation, it) }
                else -> {
                    val listener = object : PhoneStateListener() {
                        override fun onActiveDataSubscriptionIdChanged(subId: Int) = activeDataChanged(generation, subId)
                    }
                    telephony.listen(listener, PhoneStateListener.LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE)
                    val stop: () -> Unit = { telephony.listen(listener, PhoneStateListener.LISTEN_NONE) }
                    stop
                }
            }
        }.getOrNull()
        stopTelephonyObserver = {
            runCatching { stopData?.invoke() }
            runCatching { subscriptionManager.removeOnSubscriptionsChangedListener(subscriptions) }
        }
    }

    private fun activeDataChanged(generation: Long, id: Int) {
        if (generation != phoneObservation) return
        lastActiveId = validId(id)
        onIdentityChanged()
    }

    @Synchronized private fun invalidateSims() {
        knownSims = null
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    private fun activeSims(): List<DataSim> = knownSims ?: runCatching {
        val cards = subscriptionManager?.activeSubscriptionInfoList.orEmpty().map { entry ->
            val slot = entry.simSlotIndex.takeIf { it >= 0 }?.plus(1)
            val simType = if (Build.VERSION.SDK_INT >= 28 && entry.isEmbedded) "eSIM" else "SIM"
            val name = entry.displayName?.toString()?.takeIf { it.isNotBlank() && !it.equals(simType, ignoreCase = true) }
            val label = name?.let { "$it · $simType" } ?: "$simType №${entry.subscriptionId}"
            DataSim(entry.subscriptionId, slot, label)
        }
        val nameCounts = cards.groupingBy { it.name }.eachCount()
        cards.map { if (nameCounts[it.name] == 1) it else it.copy(name = "${it.name} №${it.id}") }
    }.onSuccess { if (stopTelephonyObserver != null) knownSims = it }.getOrDefault(emptyList())

    fun read(network: Network?, caps: NetworkCapabilities?, iface: String?, locationInfoFresh: Boolean): ConnectionNetworkInventory {
        val phoneAllowed = hasTelephony && granted(Manifest.permission.READ_PHONE_STATE)
        val sims = if (phoneAllowed) activeSims() else emptyList()
        val current = identify(network, caps, iface, locationInfoFresh, if (phoneAllowed) sims else null)
        val hints = accessHints(phoneAllowed)
        return ConnectionNetworkInventory(
            current = current,
            adapters = if (current.transport == "ethernet") {
                listOf(
                    ConnectionNetworkChoice(current.adapter, current.adapterName)
                )
            } else {
                emptyList()
            },
            subscriptions = if (sims.isEmpty()) {
                emptyList()
            } else {
                scope?.let { prefix ->
                    sims.map { ConnectionNetworkChoice("$prefix:${it.id}", it.name) }
                }.orEmpty()
            },
            accessHints = hints,
            identityHint = when {
                current.transport.isEmpty() -> "Сейчас Android не сообщает активную физическую сеть."
                current.transport == "wifi" && current.ssid.isEmpty() && "wifi" !in hints -> "Android скрывает имя текущей сети Wi-Fi."
                current.transport == "cellular" && current.subscription.isEmpty() && phoneAllowed ->
                    "Android не передала код SIM для привязки правила к карте."
                else -> ""
            },
        )
    }

    private fun identify(
        network: Network?,
        caps: NetworkCapabilities?,
        iface: String?,
        locationInfoFresh: Boolean,
        sims: List<DataSim>?,
    ): ConnectionNetworkFacts {
        if (network == null || iface.isNullOrBlank() || caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return ConnectionNetworkFacts()
        }
        return when (physicalTransports.singleOrNull { caps.hasTransport(it) }) {
            NetworkCapabilities.TRANSPORT_WIFI ->
                ConnectionNetworkFacts(transport = "wifi", ssid = readableSsid(currentWifiInfo(caps, locationInfoFresh)?.ssid))
            NetworkCapabilities.TRANSPORT_ETHERNET ->
                ConnectionNetworkFacts(transport = "ethernet", adapter = iface, adapterName = iface)
            NetworkCapabilities.TRANSPORT_CELLULAR -> if (sims == null) {
                ConnectionNetworkFacts(transport = "cellular")
            } else {
                mobileNetwork(network, caps, sims)
            }
            else -> ConnectionNetworkFacts()
        }
    }

    @SuppressLint("MissingPermission")
    private fun mobileNetwork(network: Network, caps: NetworkCapabilities, sims: List<DataSim>): ConnectionNetworkFacts {
        val scopedId = if (Build.VERSION.SDK_INT >= 30) {
            validId((caps.networkSpecifier as? TelephonyNetworkSpecifier)?.subscriptionId)
        } else {
            null
        }
        val activeId = if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                validId(SubscriptionManager.getActiveDataSubscriptionId())
            }.getOrNull()
        } else {
            lastActiveId
        }
        return observedMobile(sims, scope, scopedId, activeId, scopedId != null || soleDataNetwork(network))
    }

    private fun accessHints(phoneAllowed: Boolean): Map<String, String> = buildMap {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            put(
                "wifi",
                "Для чтения имени Wi-Fi Android запрашивает доступ к точному местоположению."
            )
        } else {
            when (locationForWifi(app)) {
                false -> put("wifi", "Чтобы Android передала имя Wi-Fi, включите геолокацию устройства.")
                null -> put("wifi", "Android не сообщает, включена ли геолокация. Имя сети скрыто.")
                true -> Unit
            }
        }
        if (hasTelephony && !phoneAllowed) put("cellular", "Для выбора SIM или eSIM Android запрашивает доступ к состоянию телефона.")
    }

    @SuppressLint("MissingPermission")
    fun currentWifiInfo(caps: NetworkCapabilities, locationInfoFresh: Boolean): WifiInfo? {
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || !canReadSsid()) return null
        if (Build.VERSION.SDK_INT >= 29 && locationInfoFresh) (caps.transportInfo as? WifiInfo)?.let { return it }
        // On Android 12+ concurrent WLAN connections make global connectionInfo ambiguous.
        return if (Build.VERSION.SDK_INT < 31) {
            runCatching {
                app.getSystemService(WifiManager::class.java)?.connectionInfo
            }.getOrNull()
        } else {
            null
        }
    }

    private fun validId(id: Int?): Int? = id?.takeIf { it in 0 until Int.MAX_VALUE }

    private companion object {
        val physicalTransports = intArrayOf(
            NetworkCapabilities.TRANSPORT_WIFI,
            NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET
        )
    }
}

@RequiresApi(31)
@SuppressLint("MissingPermission")
private fun watchActiveData31(manager: TelephonyManager, executor: Executor, changed: (Int) -> Unit): () -> Unit {
    val callback = object : TelephonyCallback(), TelephonyCallback.ActiveDataSubscriptionIdListener {
        override fun onActiveDataSubscriptionIdChanged(subId: Int) = changed(subId)
    }
    manager.registerTelephonyCallback(executor, callback)
    return { manager.unregisterTelephonyCallback(callback) }
}
