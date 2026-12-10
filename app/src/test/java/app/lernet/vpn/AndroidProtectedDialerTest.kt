package app.lernet.vpn

import android.app.Application
import android.net.VpnService
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.VpnGuard
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class AndroidProtectedDialerTest {
    @Test fun coldStartProtectsAnAllocatedSocketBeforeContactingTheServer() = runBlocking {
        assertNull(DefaultNetworkMonitor.underlyingNetwork())
        val vpn = object : VpnService() {
            override fun protect(socket: Socket): Boolean = socket.isBound && !socket.isConnected
        }
        VpnRuntime.attach(vpn)
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                val target = OutboundEndpoint("127.0.0.1", server.localPort)
                AndroidProtectedDialer().dial(target, 1_000).getOrThrow()
                server.soTimeout = 1_000
                server.accept().use { assertTrue(it.isConnected) }
            }
        } finally {
            VpnRuntime.detach(vpn)
        }
    }

    @Test fun deniedProtectionStopsBeforeAnyConnectionToTheServer() = runBlocking {
        val vpn = object : VpnService() {
            override fun protect(socket: Socket): Boolean = false
        }
        var revoked = false
        VpnRuntime.attach(vpn)
        VpnRuntime.setRevokeSink { revoked = true }
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                val failure = AndroidProtectedDialer().dial(OutboundEndpoint("127.0.0.1", server.localPort), 1_000)
                assertTrue(VpnGuard.isRevokeMessage(failure.exceptionOrNull()?.message))
                assertTrue(revoked)
                server.soTimeout = 150
                assertThrows(SocketTimeoutException::class.java) { server.accept().use { } }
            }
        } finally {
            VpnRuntime.setRevokeSink(null)
            VpnRuntime.detach(vpn)
        }
        Unit
    }
}
