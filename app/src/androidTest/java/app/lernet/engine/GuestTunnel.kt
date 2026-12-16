package app.lernet.engine

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.system.ErrnoException
import android.system.OsConstants
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import app.lernet.MainActivity
import app.lernet.vpn.VpnRuntime
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.Socket
import java.net.SocketException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue

/** Guest-only lease, never route any package except the isolated preview. */
internal fun prepareGuestVpn(): ConnectivityManager {
    assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
    assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedTun") == "LerNetReview33")
    check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val manager = context.getSystemService(ConnectivityManager::class.java)
    check(vpnNetwork(manager) == null && VpnRuntime.current() == null)
    VpnService.prepare(context)?.let {
        val activity = InstrumentationRegistry.getInstrumentation().startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // Android's VPN confirmation checks the package requesting a result.
        @Suppress("DEPRECATION")
        activity.runOnUiThread { activity.startActivityForResult(it, 9753) }
        runBlocking { withTimeout(120_000L) { while (VpnService.prepare(context) != null) delay(500) } }
    }
    return manager
}

@Suppress("DEPRECATION")
internal fun vpnNetwork(manager: ConnectivityManager): Network? = manager.allNetworks.firstOrNull {
    manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
}

/**
 * On API 33 getAllNetworks can publish the new VPN before netd accepts a bind from
 * this UID. Wait for the lease itself, without sending a packet or retrying any
 * test request. Fail if it changes, is still unavailable, or rejects any other way.
 */
internal suspend fun awaitGuestSocketRoute(manager: ConnectivityManager): Network {
    val network = withTimeout(8_000) {
        while (vpnNetwork(manager) == null) delay(50)
        requireNotNull(vpnNetwork(manager))
    }
    val deadline = SystemClock.elapsedRealtime() + 8_000L
    while (true) {
        check(vpnNetwork(manager) == network) { "Guest VPN changed before socket binding" }
        try {
            Socket().use { network.bindSocket(it) }
            return network
        } catch (failure: SocketException) {
            val cause = failure.cause as? ErrnoException
            if (cause?.errno != OsConstants.EPERM ||
                SystemClock.elapsedRealtime() >= deadline
            ) {
                throw failure
            }
            delay(50)
        }
    }
}

/**
 * Check the VPN address, both default routes and the DNS subnet after the real exchanges.
 * Do not delay the first request with inspection. That is where a disappearing address matters.
 */
internal fun checkGuestTunnel(manager: ConnectivityManager, network: Network) {
    val link = requireNotNull(manager.getLinkProperties(network))
    val routes = link.routes.map { it.destination }
    val local = link.linkAddresses.single { it.address is Inet4Address }
    check(local.address.hostAddress == "172.19.0.1" && local.prefixLength == 32) {
        "Expected a stable IPv4 host address, got $local"
    }
    check(routes.any { it.address.hostAddress == "172.19.0.0" && it.prefixLength == 30 }) {
        "The connected DNS subnet is missing from $routes"
    }
    check(link.linkAddresses.any { it.address is Inet6Address && it.prefixLength == 126 })
    check(routes.any { it.address is Inet4Address && it.prefixLength == 0 })
    check(routes.any { it.address is Inet6Address && it.prefixLength == 0 })
    check(link.dnsServers.any { it.hostAddress == "172.19.0.2" }) { "Missing IPv4 resolver" }
}

internal fun isolateTun(json: String): String {
    val config = Json.parseToJsonElement(json).jsonObject
    val listeners = config.getValue("inbounds").jsonArray.map { it.jsonObject }
    val tun = listeners.single { it.getValue("type").jsonPrimitive.content == "tun" }
    val restricted = listeners.map { inbound ->
        if (inbound === tun) {
            JsonObject(tun + ("include_package" to JsonArray(listOf(JsonPrimitive(BuildConfig.APPLICATION_ID)))))
        } else {
            check(inbound.getValue("type").jsonPrimitive.content == "mixed")
            check(inbound.getValue("listen").jsonPrimitive.content == "127.0.0.1")
            check(inbound.getValue("users").jsonArray.isNotEmpty())
            inbound
        }
    }
    val closed = config.getValue("outbounds").jsonArray.map { out ->
        if (out.jsonObject["type"]?.jsonPrimitive?.content != "direct") {
            out
        } else {
            buildJsonObject {
                put("type", "block")
                put("tag", out.jsonObject.getValue("tag"))
            }
        }
    }
    return JsonObject(
        config + mapOf(
            "inbounds" to JsonArray(restricted), "outbounds" to JsonArray(closed),
        )
    ).toString()
}
