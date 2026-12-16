package app.lernet.engine.site

import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLPeerUnverifiedException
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
enum class SiteProbeIssue { LOCAL_CONNECT, CERTIFICATE, TLS, NO_HTTP, NO_TUNNEL }

/** Durations of completed phases, from the client's monotonic clock. No guesses for incomplete phases. */
data class SiteTimings(val connectMs: Long?, val tlsMs: Long?, val httpMs: Long?)

data class SiteReading(
    val outcome: SiteProbeOutcome,
    val elapsedMs: Long? = null,
    val statusCode: Int? = null,
    val reached: SiteProbeStage? = if (statusCode == null) null else SiteProbeStage.HTTP,
    val timings: SiteTimings? = null,
    val issue: SiteProbeIssue? = null,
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
            progress.start()
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(progress.finish(error = e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val code = response.use { it.code }
                    continuation.resume(progress.finish(code = code))
                }
            })
        }
    }

    private class Progress(private val onStage: (SiteProbeStage) -> Unit) : EventListener() {
        private var started = 0L
        private var connected: Long? = null
        private var secured: Long? = null

        fun start() {
            started = System.nanoTime()
        }
        private fun elapsed() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started).coerceAtLeast(0L)

        fun finish(code: Int? = null, error: IOException? = null): SiteReading {
            val end = elapsed().coerceAtLeast(1L)
            val connect = connected
            val tls = secured
            val times = SiteTimings(
                connect,
                if (connect != null && tls != null) tls - connect else null,
                if (code != null && tls != null) end - tls else null
            )
            if (code != null) return SiteReading(SiteProbeOutcome.REPLY, end, code, timings = times)
            val reached = when {
                tls != null -> SiteProbeStage.TLS
                connect != null -> SiteProbeStage.CONNECT
                else -> null
            }
            if (error is InterruptedIOException) return SiteReading(SiteProbeOutcome.TIMEOUT, end, reached = reached, timings = times)
            val issue = failureReason(error, reached)
            return SiteReading(SiteProbeOutcome.ERROR, end, reached = reached, timings = times, issue = issue)
        }

        // Do not retain, classify by substring, or display text supplied by an endpoint.
        private fun failureReason(error: IOException?, reached: SiteProbeStage?): SiteProbeIssue = when {
            reached == SiteProbeStage.TLS -> SiteProbeIssue.NO_HTTP
            reached == null && error is ConnectException -> SiteProbeIssue.LOCAL_CONNECT
            reached == null -> SiteProbeIssue.NO_TUNNEL
            error is SSLPeerUnverifiedException ||
                generateSequence<Throwable>(error) { it.cause }
                    .take(10).any { it is CertificateException } -> SiteProbeIssue.CERTIFICATE
            else -> SiteProbeIssue.TLS
        }

        // For HTTPS over the fixed HTTP proxy, TLS starts after a successful CONNECT response.
        override fun secureConnectStart(call: Call) {
            connected = elapsed()
            onStage(SiteProbeStage.CONNECT)
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            if (handshake != null) {
                secured = elapsed()
                onStage(SiteProbeStage.TLS)
            }
        }
    }
}
