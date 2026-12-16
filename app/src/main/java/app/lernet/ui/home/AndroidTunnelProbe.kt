package app.lernet.ui.home

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.TunnelProbeSchedule
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/**
 * Measure one HTTPS request through the running profile without calling the unstable libbox URLTest JNI.
 * It goes through LerNET's internal password-protected listener of the running connection.
 *
 * The client is kept for the whole session with a long keep-alive: a repeated check reuses the
 * already open connection instead of opening a new one through the tunnel (on Reality without
 * multiplexing every new connection is a new handshake with the server, visible on the wire).
 * After a failed check the pool is dropped, so the confirming check does not reuse a dead socket.
 * Limits are 15 s per step and 20 s per request: under jamming a fresh handshake takes 5–20 s, and the
 * old 5 s limit declared live but slow tunnels dead. Same limits as Windows ([TunnelProbeSchedule]).
 */
internal object AndroidTunnelProbe {
    private const val TIMEOUT_MS = TunnelProbeSchedule.CHECK_TIMEOUT_MS
    private const val CALL_TIMEOUT_MS = TunnelProbeSchedule.CALL_TIMEOUT_MS
    private const val KEEP_ALIVE_MIN = 10L

    private var cachedPath: AppTraffic.Binding? = null
    private var cachedNetwork: Long? = null
    private var cachedClient: OkHttpClient? = null

    @Synchronized
    private fun clientFor(path: AppTraffic.Binding, access: LocalProxyAccess, network: Long): OkHttpClient {
        path.requireCurrent()
        cachedClient?.takeIf { cachedPath === path && cachedNetwork == network }?.let { return it }
        close()
        return LocalProxyHttp.via(OkHttpClient.Builder(), access)
            .connectionPool(ConnectionPool(1, KEEP_ALIVE_MIN, TimeUnit.MINUTES))
            .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
            .also {
                cachedPath = path
                cachedNetwork = network
                cachedClient = it
            }
    }

    @Synchronized
    private fun close(expected: OkHttpClient? = null) {
        if (expected != null && cachedClient !== expected) return
        cachedClient?.let {
            if (expected == null) it.dispatcher.cancelAll()
            it.connectionPool.evictAll()
            it.dispatcher.executorService.shutdown()
        }
        cachedClient = null
        cachedPath = null
        cachedNetwork = null
    }

    suspend fun measure(url: String, access: LocalProxyAccess?, network: Long): Result<HealthReply> = withContext(Dispatchers.IO) {
        val path = AppTraffic.bind()
        if (access == null || (path.route as? AppTraffic.Route.Through)?.access != access) {
            return@withContext Result.failure(IllegalStateException("Нет действующего внутреннего прокси"))
        }
        val client = try {
            clientFor(path, access, network)
        } catch (error: AppTraffic.PathChangedException) {
            return@withContext Result.failure(error)
        }
        try {
            Result.success(HealthReply.measureBound(client, url, path))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            close(client)
            Result.failure(error)
        }
    }
}
