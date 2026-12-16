package app.lernet.engine

import android.net.Network
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsGroupMode
import app.lernet.engine.compile.DnsGroupPlan
import app.lernet.engine.compile.EngineDefaults
import app.lernet.vpn.AndroidEngineProcessHost
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.VpnRuntime
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Send a DNS packet into the actual preview UID's TUN. The two logical upstreams terminate
 * inside one local SOCKS fixture. It never opens outbound sockets or resolves client names.
 */
class DnsLoopbackTest {
    @Test fun tunnelReplacesImportedSiteRuleAndUsesTheConfiguredAddress() {
        val imported = """{"servers":[{"type":"udp","tag":"private","server":"127.0.0.1","server_port":1}],
            "final":"private","rules":[{"domain_suffix":["lab.test"],"server":"private"}]}"""
        session(imported, DnsPolicy.TUNNEL) { peer, ask ->
            assertEquals(81, ask("tunnel"))
            assertTrue(peer.requests.any { it.host == A && it.port == 53 && it.name == "tunnel.lab.test" })
            assertTrue(peer.endpoints.all { it == A })
        }
    }

    private fun group(mode: DnsGroupMode): String {
        val source = """{"servers":[{"type":"tcp","tag":"a","server":"$A","detour":"vpn"},
            {"type":"tcp","tag":"b","server":"$B","detour":"vpn"}],"final":"a"}"""
        val plan = DnsGroupPlan(DnsDraft.read(source), null)
        val rows = plan.commit(listOf(0, 1), mode, true, "90s", if (mode == DnsGroupMode.FASTEST) "180s" else "")
        return requireNotNull(DnsDraft.writeAll(source, rows))
    }

    @Test fun stableUsesOneServerUntilFailureAndRescuesTheSameQuery() {
        session(group(DnsGroupMode.STABLE), DnsPolicy.PROFILE) { peer, ask ->
            val initial = ask("initial")
            assertEquals(initial, ask("again"))
            val active = peer.requests.first().host
            assertEquals(setOf(active), peer.servers("initial"))
            assertEquals(setOf(active), peer.servers("again"))
            assertTrue(peer.requests.all { it.host == active })
            peer.fail = active
            val replacement = ask("rescue")
            assertNotEquals(initial, replacement)
            assertEquals(setOf(A, B), peer.servers("rescue"))
            peer.fail = null
            assertEquals(replacement, ask("after"))
            assertFalse(active in peer.servers("after"))
        }
    }

    @Test fun fastestComparesOnceAndReusesTheMeasuredWinner() {
        session(group(DnsGroupMode.FASTEST), DnsPolicy.PROFILE) { peer, ask ->
            peer.competitions = setOf("race")
            val reply = ask("race")
            assertEquals(setOf(A, B), peer.servers("race"))
            assertEquals(reply, ask("winner"))
            assertEquals(setOf(if (reply == 81) A else B), peer.servers("winner"))
        }
    }

    @Test fun parallelReachesBothResolversForEachNewName() {
        session(group(DnsGroupMode.PARALLEL), DnsPolicy.PROFILE) { peer, ask ->
            peer.competitions = setOf("first", "second")
            for (name in peer.competitions) {
                assertTrue(ask(name) in 81..82)
                assertEquals(setOf(A, B), peer.servers(name))
            }
        }
    }

    private fun session(json: String, policy: DnsPolicy, verify: (Peer, (String) -> Int) -> Unit) {
        val cm = prepareGuestVpn()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val native = LibboxBoxEngine(context, AndroidEngineProcessHost(context))
        val alive = AtomicInteger()
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            native.events.collect { if ((it.event as? EngineEvent.DnsAlive)?.answers?.let { n -> n > 0 } == true) alive.incrementAndGet() }
        }
        try {
            Peer().use { peer ->
                val guarded = object : BoxEngine by native {
                    override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
                        check(mode == RunMode.FULL_VPN)
                        val dns = Json.parseToJsonElement(compiledJson).jsonObject.getValue("dns").jsonObject
                        val chosen = if (policy == DnsPolicy.TUNNEL) "dns-tunnel" else "group-1"
                        check(dns.getValue("final").jsonPrimitive.content == chosen)
                        (dns["rules"] as? JsonArray)?.forEach { rule ->
                            check(rule.jsonObject.getValue("server").jsonPrimitive.content == chosen)
                        }
                        val servers = dns.getValue("servers").jsonArray.map { it.jsonObject }
                        val group = servers.single { it["tag"]?.jsonPrimitive?.content == chosen }
                        group.getValue("servers").jsonArray.forEach { member ->
                            val resolver = servers.single { it["tag"] == member }
                            check(resolver["detour"]?.jsonPrimitive?.content == "vpn")
                        }
                        native.start(isolateTun(compiledJson), mode, intent)
                    }
                }
                val controller = ConnectionController(
                    guarded,
                    scope,
                    probes = ConnectionProbes(
                        outboundDialer = AndroidProtectedDialer(),
                        l7UrlTestEnabled = false,
                    ),
                )
                val profile = Profile(
                    "test", "DNS", 0, 0, ProfileSource.JSON_PASTE, peer.outbound.id,
                    listOf(peer.outbound), null, null, dnsJson = json, dnsPolicy = policy
                )
                val rule = RuleNodeRecord(
                    "root", profile.id, null, true, 0, "proxy",
                    apps = emptyList(), domains = emptyList(), domainSuffixes = emptyList(), ipCidrs = emptyList(), geoip = emptyList()
                )
                runBlocking {
                    try {
                        controller.connect(
                            profile,
                            listOf(rule),
                            RunMode.FULL_VPN,
                            settings = ConnectionSettings(defaults = EngineDefaults(directDnsServer = A)),
                        )
                        val state = withTimeout(12_000) {
                            controller.snapshot.first { it.state == ConnectionState.CONNECTED || it.state == ConnectionState.FAILED }
                        }
                        assertEquals(state.cause.toString(), ConnectionState.CONNECTED, state.state)
                        val vpn = awaitGuestSocketRoute(cm)
                        val server = requireNotNull(cm.getLinkProperties(vpn)).dnsServers.first { it is Inet4Address }
                        check(server.hostAddress?.startsWith("172.19.0.") == true)
                        val queries = AtomicInteger()
                        verify(peer) { label ->
                            try {
                                ask(vpn, server, label, queries.incrementAndGet())
                            } catch (e: Throwable) {
                                throw AssertionError("$label ${peer.endpoints} ${peer.requests} ${peer.failures}", e)
                            }
                        }
                        withTimeoutOrNull(4_000) { while (alive.get() < queries.get()) delay(100) }
                        assertTrue("DNS signals ${alive.get()}/${queries.get()}", alive.get() >= queries.get())
                        assertTrue(peer.failures.toString(), peer.failures.isEmpty())
                        assertEquals(vpn, vpnNetwork(cm))
                        checkGuestTunnel(cm, vpn)
                        assertEquals(ConnectionState.CONNECTED, controller.snapshot.value.state)
                    } finally {
                        controller.disconnect()
                        withTimeout(15_000) { while (vpnNetwork(cm) != null || VpnRuntime.current() != null) delay(100) }
                    }
                }
            }
        } finally {
            watcher.cancel()
            scope.cancel()
            runBlocking { native.stop() }
        }
    }

    private fun ask(vpn: Network, server: InetAddress, label: String, id: Int): Int {
        val name = "$label.lab.test"
        val wire = ByteArrayOutputStream().also { raw ->
            DataOutputStream(raw).apply {
                writeShort(id)
                writeShort(0x0100)
                writeShort(1)
                repeat(3) { writeShort(0) }
                for (part in name.split('.')) {
                    writeByte(part.length)
                    writeBytes(part)
                }
                writeByte(0)
                writeShort(1)
                writeShort(1)
            }
        }.toByteArray()
        return DatagramSocket().use { socket ->
            vpn.bindSocket(socket)
            socket.soTimeout = 12_000
            socket.connect(server, 53)
            socket.send(DatagramPacket(wire, wire.size))
            val response = DatagramPacket(ByteArray(4096), 4096)
            socket.receive(response)
            val read = DataInputStream(ByteArrayInputStream(response.data, 0, response.length))
            assertEquals(id, read.readUnsignedShort())
            assertEquals(0x8000, read.readUnsignedShort() and 0x800f)
            assertEquals(1, read.readUnsignedShort())
            assertEquals(1, read.readUnsignedShort())
            read.readInt()
            assertEquals(name, readName(read))
            read.readInt()
            readName(read)
            assertEquals(0x00010001, read.readInt())
            read.readInt()
            assertEquals(4, read.readUnsignedShort())
            assertEquals(192, read.readUnsignedByte())
            assertEquals(0, read.readUnsignedByte())
            assertEquals(2, read.readUnsignedByte())
            read.readUnsignedByte()
        }
    }

    private data class Request(val host: String, val port: Int, val name: String, val type: Int)
    private class Peer : Closeable {
        private val socket = ServerSocket(0, 12, InetAddress.getByName("127.0.0.1"))
        private val clients = CopyOnWriteArrayList<Socket>()
        val outbound = NormalizedOutbound(
            "test", "vpn", "socks",
            """{"type":"socks","tag":"vpn","server":"127.0.0.1","server_port":${socket.localPort},"version":"5"}"""
        )
        val endpoints = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<Request>()
        val failures = CopyOnWriteArrayList<String>()

        @Volatile var fail: String? = null

        @Volatile var competitions = emptySet<String>()

        // A TCP transport can independently test connection reuse with an A/AAAA pair.
        // Count distinct destinations per question, never equate one query with one packet.
        fun servers(label: String) = requests.filter { it.name == "$label.lab.test" && it.type == 1 }.map { it.host }.toSet()

        private val worker = thread(isDaemon = true, name = "test-dns") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                clients += client
                thread(isDaemon = true, name = "test-resolver") {
                    try {
                        client.use(::receive)
                    } catch (
                        _: EOFException
                    ) { /* probe, inactive connection or loser */ } catch (
                        _: SocketException
                    ) { /* cancelled by native group */ } catch (
                        e: Exception
                    ) {
                        if (!socket.isClosed) failures += e.toString() + " at " + e.stackTrace.firstOrNull()
                    }
                }
            }
        }

        private fun receive(client: Socket) {
            client.soTimeout = 10_000
            val stream = DataInputStream(client.getInputStream())
            val reply = DataOutputStream(client.getOutputStream())
            check(stream.readUnsignedByte() == 5)
            stream.readFully(ByteArray(stream.readUnsignedByte()))
            reply.writeShort(0x0500)
            check(stream.readInt() == 0x05010001)
            val host = requireNotNull(InetAddress.getByAddress(ByteArray(4).also(stream::readFully)).hostAddress)
            val port = stream.readUnsignedShort()
            endpoints += host
            check(host in listOf(A, B))
            if (port == 443) {
                // Refuse the DoH alternative. No trust-store exception, no DNS sent over this socket.
                reply.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
                return
            }
            check(port == 53)
            reply.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 4, 0))
            while (!socket.isClosed) {
                val query = ByteArray(stream.readUnsignedShort()).also(stream::readFully)
                val input = DataInputStream(ByteArrayInputStream(query))
                val id = input.readUnsignedShort()
                input.readUnsignedShort()
                check(input.readUnsignedShort() == 1)
                input.skipBytes(6)
                val name = readName(input)
                val type = input.readUnsignedShort()
                check(type == 1 || type == 28)
                check(input.readUnsignedShort() == 1)
                if (!name.endsWith(".lab.test")) return
                val label = name.substringBefore('.')
                requests += Request(host, port, name, type)
                if (host == fail) return
                if (label in competitions) {
                    val deadline = System.nanoTime() + 2_000_000_000L
                    while (servers(label).size < 2 && System.nanoTime() < deadline) Thread.sleep(5)
                }
                val questionLength = query.size - input.available() - 12
                val record = ByteArrayOutputStream()
                DataOutputStream(record).apply {
                    writeShort(id)
                    writeShort(0x8180)
                    writeShort(1)
                    writeShort(if (type == 1) 1 else 0)
                    writeInt(0)
                    write(query, 12, questionLength)
                    if (type == 1) {
                        writeShort(0xc00c)
                        writeShort(1)
                        writeShort(1)
                        writeInt(60)
                        writeShort(4)
                        write(byteArrayOf(192.toByte(), 0, 2, if (host == A) 81 else 82))
                    }
                }
                reply.writeShort(record.size())
                reply.write(record.toByteArray())
            }
        }

        override fun close() {
            socket.close()
            worker.join(1_000)
            clients.forEach { it.close() }
        }
    }

    companion object {
        private const val A = "192.0.2.53"
        private const val B = "192.0.2.54"

        private fun readName(input: DataInputStream): String {
            val parts = mutableListOf<String>()
            while (true) {
                val len = input.readUnsignedByte()
                if (len == 0) break
                if (len >= 192) {
                    input.readUnsignedByte()
                    break
                }
                check(len <= 63)
                parts += String(ByteArray(len).also(input::readFully), Charsets.US_ASCII)
            }
            return parts.joinToString(".")
        }
    }
}
