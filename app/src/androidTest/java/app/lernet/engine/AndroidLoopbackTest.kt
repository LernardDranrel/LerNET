package app.lernet.engine

import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.parse.ImportPlan
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.net.HopStop
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ShellPingTracer
import app.lernet.vpn.EngineProcessHost
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.VpnRuntime
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only for an isolated Studio test install. The fake SOCKS peer never relays to any network. */
class AndroidLoopbackTest {
    @Test fun appUidReadsTheRealIcmpRepliesOnBothLoopbackFamilies() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        for (ip in listOf("127.0.0.1", "::1")) {
            val partials = mutableListOf<List<HopStop>>()
            val hops = ShellPingTracer(maxHops = 2).traceLive(
                OutboundEndpoint(ip, 443), { false }
            ) { partials.add(it) }
            assertEquals(ip, hops.single().address)
            assertFalse(hops.single().timedOut)
            assertFalse(hops.single().synthetic)
            assertEquals(hops, partials.last())
        }
    }

    @Test fun installedCoreEnforcesTheCertificateFieldsFromAnImportedLink() = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = LibboxBoxEngine(
            context,
            object : EngineProcessHost {
                override fun start(mode: RunMode) = error("No connection requested")
                override fun stop() = error("No connection requested")
            }
        )
        val pin = "2a".repeat(32)
        for (insecure in 0..1) {
            val link = "hy2://fixture@127.0.0.1:38001?pinSHA256=$pin&insecure=$insecure"
            val imported = requireNotNull(ImportPlan.review(link)?.ready)
            val config = ConfigAssembler.diagnostic(imported.drafts.single().outbounds.single()).json
            assertTrue(pin in config && "lernet_certificate" in config)
            assertTrue(engine.validateCompiledConfig(config))
            assertFalse(engine.validateCompiledConfig(config.replace(pin, "ABCD")))
        }
        assertNull(LibboxPlatformRegistry.peek())
        assertNull(VpnRuntime.current())
    }

    @Test fun standalonePathUsesNativeSocksAndLeavesNoServiceOrListenerBehind() {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = LibboxBoxEngine(
            context,
            object : EngineProcessHost {
                override fun start(mode: RunMode) = error("Unexpected foreground service")
                override fun stop() = error("Unexpected foreground service")
            }
        )
        val loopback = InetAddress.getByName("127.0.0.1")
        assertNull(LibboxPlatformRegistry.peek())
        assertNull(VpnRuntime.current())
        repeat(2) { iteration ->
            ServerSocket(0, 4, loopback).use { server ->
                server.soTimeout = 12_000
                val exchange = FutureTask {
                    server.accept().use { socket ->
                        assertTrue(socket.inetAddress.isLoopbackAddress)
                        socket.soTimeout = 6_000
                        val input = DataInputStream(socket.getInputStream())
                        val output = socket.getOutputStream()
                        assertEquals(5, input.readUnsignedByte())
                        input.readFully(ByteArray(input.readUnsignedByte()))
                        output.write(byteArrayOf(5, 0))
                        assertEquals(5, input.readUnsignedByte())
                        assertEquals(1, input.readUnsignedByte())
                        input.readUnsignedByte()
                        assertEquals(1, input.readUnsignedByte())
                        val address = ByteArray(4).also(input::readFully)
                        assertArrayEquals(loopback.address, address)
                        assertEquals(18080, input.readUnsignedShort())
                        output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 4, 0))
                        val reader = input.bufferedReader(Charsets.US_ASCII)
                        val request = reader.readLine()
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        output.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
                        request
                    }
                }
                thread(isDaemon = true, name = "test-loopback-socks") { exchange.run() }
                val endpoint = NormalizedOutbound(
                    "fixture", "proxy", "socks",
                    """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":${server.localPort},"version":"5"}"""
                )
                val config = ConfigAssembler.diagnostic(endpoint)
                val url = "http://127.0.0.1:18080/check-$iteration"
                val result = runBlocking { engine.probeIdle(config, url, 5_000) { true } }
                assertNotNull("The idle engine did not accept the diagnostic", result)
                assertTrue(requireNotNull(result).getOrThrow() > 0)
                assertTrue(exchange.get(7, TimeUnit.SECONDS).contains(" /check-$iteration "))
                assertNull(VpnRuntime.current())
                assertNull(LibboxPlatformRegistry.peek())
                assertNull(runBlocking { engine.probeIdle(config, url, 5_000) { false } })
            }
        }
    }
}
