package app.lernet.engine.site

import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

enum class SiteProbeOutcome { REPLY, TIMEOUT, ERROR, DEFERRED, UNAVAILABLE }
enum class SiteProbeStage { CONNECT, TLS, HTTP }

data class SiteReading(
    val outcome: SiteProbeOutcome,
    val elapsedMs: Long? = null,
    val statusCode: Int? = null,
    val reached: SiteProbeStage? = if (statusCode == null) null else SiteProbeStage.HTTP,
)

/** One independent HEAD over a pinned authenticated loopback listener. No redirect, retry or direct fallback. */
internal class SiteProbeClient(
    private val base: OkHttpClient = OkHttpClient.Builder().build(),
    private val timeoutMs: Long = 15_000,
) {
    suspend fun measure(access: LocalProxyAccess, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
        val url = address.httpsUrl ?: return SiteReading(SiteProbeOutcome.UNAVAILABLE)
        val progress = Progress(onStage)
        val client = LocalProxyHttp.via(base.newBuilder(), access)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .eventListener(progress)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val call = client.newCall(Request.Builder().url(url).header("Connection", "close").head().build())
        return suspendCancellableCoroutine { continuation ->
            val started = System.nanoTime()
            fun elapsed() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started).coerceAtLeast(1L)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    val outcome = if (e is InterruptedIOException) SiteProbeOutcome.TIMEOUT else SiteProbeOutcome.ERROR
                    continuation.resume(SiteReading(outcome, elapsed(), reached = progress.reached))
                }

                override fun onResponse(call: Call, response: Response) {
                    val code = response.use { it.code }
                    continuation.resume(SiteReading(SiteProbeOutcome.REPLY, elapsed(), code))
                }
            })
        }
    }

    private class Progress(private val onStage: (SiteProbeStage) -> Unit) : EventListener() {
        @Volatile var reached: SiteProbeStage? = null
            private set

        // For HTTPS over the fixed HTTP proxy, TLS starts after a successful CONNECT response.
        override fun secureConnectStart(call: Call) {
            advance(SiteProbeStage.CONNECT)
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            if (handshake != null) advance(SiteProbeStage.TLS)
        }

        private fun advance(stage: SiteProbeStage) {
            reached = stage
            onStage(stage)
        }
    }
}
