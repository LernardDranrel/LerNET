package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import app.lernet.desktop.win32.IpHelper
import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.text.UserText
import com.sun.jna.Memory
import com.sun.jna.platform.win32.BaseTSD.SIZE_T
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient

internal data class TunnelHealthResult(
    val latencyMs: Long? = null,
    val error: String = "",
    val routeConflict: Boolean = false,
    val httpStatus: Int? = null,
) {
    fun updateSchedule(schedule: TunnelProbeSchedule, now: Long): TunnelProbeSchedule.Verdict {
        val verdict = schedule.onResult(now, latencyMs != null && !routeConflict)
        if (verdict == TunnelProbeSchedule.Verdict.FAILED) {
            // Even an idle Windows tunnel needs another check if the same core stays up.
            // A network change or the controller's recovery plan can reschedule it.
            schedule.planHold(now, RecheckJitter.nextMs())
        }
        return verdict
    }
}

internal object WindowsRouteInspector {
    private val api: IpHelper get() = IpHelper.INSTANCE

    /** Local route-table inspection only; it sends no packets and performs no DNS lookup. */
    fun checkExpert(interfaceIdentity: String): String? = runCatching {
        val index = interfaceIdentity.split(':').getOrNull(1)?.toIntOrNull()
        check(index != null && index > 0) { "Ядро не передало индекс общего туннеля" }
        val luid = interfaceLuid(index)
        val samples = mutableListOf(
            InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)),
            InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 1)),
            InetAddress.getByAddress(byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)),
        )
        val interfaces = NetworkInterface.getNetworkInterfaces().toList().filter { it.index != index && it.isUp && !it.isLoopback }
        val ownAddresses = interfaces.flatMap { it.inetAddresses.toList() }.map { it.address.toList() }.toSet()
        interfaces.flatMap { it.interfaceAddresses }.forEach { assignment ->
            val address = assignment.address
            val prefix = assignment.networkPrefixLength.toInt()
            if (!address.isLoopbackAddress && !address.isLinkLocalAddress && !address.isMulticastAddress) {
                connectedSample(address, prefix, ownAddresses)?.let(samples::add)
            }
        }
        inspectExpertRoutes(samples.distinctBy { it.hostAddress }, index, luid, ::bestInterface, ::interfaceLuid, ::interfaceAlias)
    }.getOrElse { UserText.withReason("Не удалось подтвердить перехват маршрутов Windows", it) }

    internal fun inspectExpertRoutes(
        destinations: List<InetAddress>,
        expectedIndex: Int,
        expectedLuid: Long,
        indexFor: (InetAddress) -> Int,
        luidFor: (Int) -> Long,
        aliasFor: (Int) -> String,
    ): String? = destinations.firstNotNullOfOrNull { address ->
        val actual = indexFor(address)
        if (actual == expectedIndex && luidFor(actual) == expectedLuid) {
            null
        } else {
            "Windows выбрала для ${address.hostAddress} интерфейс «${aliasFor(actual)}», а не туннель LerNET. " +
                "Возможен конфликт маршрутов с другим VPN."
        }
    }

    /** Bounded numeric samples include IPv4 /31 peers and IPv6 global/ULA neighbours. */
    internal fun connectedSample(address: InetAddress, prefix: Int, ownAddresses: Set<List<Byte>>): InetAddress? {
        val bits = address.address.size * 8
        if (prefix !in 1 until bits) return null
        val network = address.address.copyOf()
        for (bit in prefix until bits) {
            val offset = bit / 8
            network[offset] = (network[offset].toInt() and (1 shl (7 - bit % 8)).inv()).toByte()
        }
        val hostBits = bits - prefix
        val candidates = if (hostBits == 1) {
            0..1
        } else {
            val reservedBroadcast = if (address is Inet4Address) 1 else 0
            1..minOf(3, (1 shl minOf(hostBits, 3)) - 1 - reservedBroadcast)
        }
        return candidates.asSequence().map { host ->
            network.copyOf().also { it[it.lastIndex] = (it.last().toInt() or host).toByte() }
        }.firstOrNull { it.toList() !in ownAddresses }?.let(InetAddress::getByAddress)
    }

    internal fun interfaceLuid(index: Int): Long {
        val luid = LongByReference()
        val result = api.ConvertInterfaceIndexToLuid(index, luid)
        check(result == 0) { "ConvertInterfaceIndexToLuid($index): $result" }
        return luid.value.also { check(it != 0L) { "Windows не передала LUID интерфейса $index" } }
    }

    fun check(destinations: List<InetAddress>): String? =
        inspectRoutes(destinations, ::bestInterface, ::interfaceAlias)

    internal fun inspectRoutes(
        destinations: List<InetAddress>,
        indexFor: (InetAddress) -> Int,
        aliasFor: (Int) -> String,
    ): String? = destinations.firstNotNullOfOrNull { address ->
        val alias = aliasFor(indexFor(address))
        check(alias.isNotBlank()) { "Не удалось определить имя сетевого интерфейса" }
        if (isLerNetInterface(alias)) {
            null
        } else {
            "Маршрут Windows к ${address.hostAddress} идёт через «$alias», не через LerNET"
        }
    }

    // Java exposes the driver description (e.g. "sing-tun Tunnel"), not the
    // Windows alias requested in our TUN configuration. Other clients can use
    // the same driver, so its description cannot identify our interface.
    internal fun isLerNetInterface(alias: String?): Boolean =
        alias.equals(ConfigAssembler.WINDOWS_TUN_INTERFACE, ignoreCase = true)

    internal fun interfaceAlias(index: Int): String {
        val luid = LongByReference()
        val luidResult = api.ConvertInterfaceIndexToLuid(index, luid)
        check(luidResult == 0) { "ConvertInterfaceIndexToLuid($index): $luidResult" }
        // NDIS_IF_MAX_STRING_SIZE is 256; Windows WCHAR is UTF-16.
        val characters = 257L
        val buffer = Memory(characters * 2).apply { clear() }
        val aliasResult = api.ConvertInterfaceLuidToAlias(luid, buffer, SIZE_T(characters))
        check(aliasResult == 0) { "ConvertInterfaceLuidToAlias($index): $aliasResult" }
        return buffer.getWideString(0).also { check(it.isNotBlank()) { "Empty interface alias: $index" } }
    }

    internal fun bestInterface(address: InetAddress): Int {
        val family = when (address) {
            is Inet4Address -> 2 // AF_INET
            is Inet6Address -> 23 // AF_INET6 on Windows
            else -> error("Неизвестный тип IP-адреса")
        }
        val socketAddress = Memory(if (address is Inet4Address) 16L else 28L).apply {
            clear()
            setShort(0, family.toShort())
            write(if (address is Inet4Address) 4 else 8, address.address, 0, address.address.size)
        }
        val index = IntByReference()
        val result = api.GetBestInterfaceEx(socketAddress, index)
        check(result == 0) { "GetBestInterfaceEx: $result" }
        return index.value
    }
}

/**
 * An HTTP request from the Windows process tests the path used by applications.
 *
 * No custom User-Agent (the old `LerNET-health/1` marked every check). The client lives for the
 * whole session with a long keep-alive, so a repeated check reuses the open connection instead
 * of a new handshake through the tunnel. A failed check drops the pool: the confirming check
 * must not reuse a dead socket.
 */
internal object WindowsTunnelHealth {
    private const val KEEP_ALIVE_MIN = 10L

    /** Whole-request limit = step limit + 5 s: 15 s steps give the same 20 s as Android ([TunnelProbeSchedule.CALL_TIMEOUT_MS]). */
    private const val CALL_EXTRA_MS = TunnelProbeSchedule.CALL_TIMEOUT_MS - TunnelProbeSchedule.CHECK_TIMEOUT_MS
    private var cachedKey: Any? = null
    private var cachedClient: OkHttpClient? = null

    @Volatile private var generation = 0L

    // The TCP connection must use the exact addresses whose Windows routes we inspected.
    // Structural equality retains a pooled connection while the checked address set stays the same.
    private data class CheckedDns(val host: String, val addresses: List<InetAddress>) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.equals(host, ignoreCase = true)) throw UnknownHostException(hostname)
            return addresses
        }
    }

    @Synchronized
    private fun clientFor(access: LocalProxyAccess?, timeoutMs: Int, owner: Long): OkHttpClient? {
        if (generation != owner || Thread.currentThread().isInterrupted) return null
        val key = listOf(access, timeoutMs)
        cachedClient?.takeIf { cachedKey == key }?.let { return it }
        drop()
        val base = OkHttpClient.Builder()
            .addInterceptor { chain ->
                // Once the call is registered with the dispatcher cancelAll covers it. This check also
                // covers the gap before registration (a route lookup or TLS setup can block).
                if (owner != generation || Thread.currentThread().isInterrupted) {
                    throw InterruptedIOException(AppTraffic.PATH_CHANGED)
                }
                chain.proceed(chain.request())
            }
            .connectionPool(ConnectionPool(1, KEEP_ALIVE_MIN, TimeUnit.MINUTES))
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs.toLong() + CALL_EXTRA_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
        val builder = if (access != null) LocalProxyHttp.via(base, access) else base.proxy(Proxy.NO_PROXY)
        return builder.build().also {
            cachedKey = key
            cachedClient = it
        }
    }

    @Synchronized
    fun cancelActive() {
        generation++
        cachedClient?.dispatcher?.cancelAll()
        drop()
    }

    @Synchronized
    fun drop(expected: OkHttpClient? = null) {
        if (expected != null && cachedClient !== expected) return
        cachedClient?.let {
            it.connectionPool.evictAll()
            it.dispatcher.executorService.shutdown()
        }
        cachedClient = null
        cachedKey = null
    }

    fun check(
        url: String,
        mode: RunMode,
        timeoutMs: Int = TunnelProbeSchedule.CHECK_TIMEOUT_MS.toInt(),
        routeCheck: (List<InetAddress>) -> String? = WindowsRouteInspector::check,
        proxyAccess: LocalProxyAccess? = null,
        configure: (OkHttpClient) -> OkHttpClient = { it },
        resolve: (String) -> List<InetAddress> = Dns.SYSTEM::lookup,
    ): TunnelHealthResult {
        val owner = generation
        val endpoint = HealthEndpoint.saved(url) ?: return TunnelHealthResult(error = "Проверьте адрес проверки связи")
        checkInterrupted()
        return when (mode) {
            RunMode.FULL_VPN -> checkVpn(endpoint, owner, timeoutMs, resolve, routeCheck, configure)
            RunMode.PROXY -> {
                // Refuse to fall back to a direct request when local credentials are missing.
                if (proxyAccess == null) {
                    TunnelHealthResult(error = "Нет данных для входа в локальный прокси")
                } else {
                    val client = clientFor(proxyAccess, timeoutMs, owner) ?: return changed()
                    measure(endpoint, owner, client, configure, null)
                }
            }
        }
    }

    private fun checkVpn(
        endpoint: HealthEndpoint,
        owner: Long,
        timeoutMs: Int,
        resolve: (String) -> List<InetAddress>,
        routeCheck: (List<InetAddress>) -> String?,
        configure: (OkHttpClient) -> OkHttpClient,
    ): TunnelHealthResult {
        val checked: CheckedDns
        val conflict = try {
            val addresses = resolve(endpoint.host).toList()
            if (addresses.isEmpty()) throw UnknownHostException(endpoint.host)
            if (owner != generation) return changed()
            checked = CheckedDns(endpoint.host, addresses)
            routeCheck(addresses)
        } catch (error: UnknownHostException) {
            return reject(owner, UserText.withReason("Сбой DNS при проверке VPN", error))
        } catch (error: Exception) {
            return reject(owner, UserText.withReason("Не удалось проверить маршрут Windows через LerNET", error))
        }
        checkInterrupted()
        return if (conflict != null) {
            reject(owner, conflict, conflict = true)
        } else {
            clientFor(null, timeoutMs, owner)?.let { client ->
                measure(endpoint, owner, client, configure, checked)
            } ?: changed()
        }
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    private fun changed() = TunnelHealthResult(error = AppTraffic.PATH_CHANGED)

    @Synchronized
    private fun reject(owner: Long, reason: String, conflict: Boolean = false): TunnelHealthResult {
        checkInterrupted()
        if (owner != generation) return changed()
        drop()
        return TunnelHealthResult(error = reason, routeConflict = conflict)
    }

    private fun measure(
        endpoint: HealthEndpoint,
        owner: Long,
        client: OkHttpClient,
        configure: (OkHttpClient) -> OkHttpClient,
        checked: CheckedDns?,
    ): TunnelHealthResult {
        return try {
            val configured = configure(client)
            if (owner != generation || Thread.currentThread().isInterrupted) return changed()
            val pinned = checked?.let { configured.newBuilder().dns(it).build() } ?: configured
            val reply = HealthReply.measure(pinned, endpoint.url)
            if (owner != generation) return changed()
            TunnelHealthResult(reply.latencyMs, httpStatus = reply.httpStatus)
        } catch (error: Exception) {
            TunnelHealthResult(error = UserText.of(error, "нет ответа через VPN"))
        }.also { if (it.latencyMs == null) drop(client) }
    }

    fun networkSignature(): String = NetworkInterface.getNetworkInterfaces().toList()
        .filter { iface ->
            runCatching {
                iface.isUp &&
                    !iface.isLoopback &&
                    !iface.isVirtual &&
                    !WindowsRouteInspector.isLerNetInterface(
                        runCatching { WindowsRouteInspector.interfaceAlias(iface.index) }.getOrNull()
                    )
            }.getOrDefault(false)
        }
        .mapNotNull { iface ->
            val addresses = iface.inetAddresses.toList()
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .mapNotNull { it.hostAddress }.sorted()
            if (addresses.isEmpty()) null else iface.name + ":" + addresses.joinToString(",")
        }
        .sorted().joinToString("|")
}
