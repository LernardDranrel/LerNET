package app.lernet.engine.policy

import app.lernet.config.net.AppTraffic
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.routing.policy.PolicyDestinationAddress
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Parse without DNS. Only explicit user input may omit the scheme. Both cores get the same ASCII URL. */
class HealthEndpoint private constructor(val url: String, val host: String, val hasQuery: Boolean) {
    enum class Problem { EMPTY, LENGTH, CHARACTER, SCHEME, CREDENTIALS, FRAGMENT, HOST, PORT, PATH }
    class Entry internal constructor(val endpoint: HealthEndpoint?, val problem: Problem?)

    companion object {
        const val DEFAULT = ConfigAssembler.ANDROID_PROBE_URL
        private const val LIMIT = 2_048

        fun saved(text: String): HealthEndpoint? =
            if (text.startsWith("https://", ignoreCase = true)) evaluate(text).endpoint else null

        fun evaluate(text: String): Entry {
            fun bad(problem: Problem) = Entry(null, problem)
            val input = text.trim()
            if (input.isEmpty()) return bad(Problem.EMPTY)
            if (input.length > LIMIT) return bad(Problem.LENGTH)
            if (input.any { it.isWhitespace() || it.isISOControl() || it == '\\' || it.category == CharCategory.FORMAT }) {
                return bad(Problem.CHARACTER)
            }
            if ('#' in input) return bad(Problem.FRAGMENT)
            val raw = if ("://" in input) {
                if (!input.startsWith("https://", ignoreCase = true)) return bad(Problem.SCHEME)
                input.substring(8)
            } else {
                input
            }
            val authority = raw.takeWhile { it != '/' && it != '?' }
            if ('@' in authority) return bad(Problem.CREDENTIALS)
            if (authority.isEmpty() || '%' in authority) return bad(Problem.HOST)
            val end = if (authority.startsWith("[")) {
                if (']' !in authority || ':' !in authority.substringBefore(']')) return bad(Problem.HOST)
                authority.indexOf(']') + 1
            } else {
                authority.indexOf(':').let { if (it < 0) authority.length else it }
            }
            val host = PolicyDestinationAddress.normalize(authority.substring(0, end).removeSurrounding("[", "]"))
                ?: return bad(Problem.HOST)
            val port = authority.substring(end)
            if (port.isNotEmpty() &&
                (
                    !port.startsWith(':') ||
                        port.length !in 2..6 ||
                        port.drop(1).any { it !in '0'..'9' } ||
                        port.drop(1).toIntOrNull() !in 1..65535
                    )
            ) {
                return bad(Problem.PORT)
            }
            val name = if (':' in host) "[$host]" else host
            val address = "https://$name$port" + raw.drop(end + port.length)
            val uri = runCatching { URI(address) }.getOrNull() ?: return bad(Problem.PATH)
            val parsed = uri.toASCIIString().toHttpUrlOrNull() ?: return bad(Problem.HOST)
            if (parsed.toString().length > LIMIT) return bad(Problem.LENGTH)
            return Entry(HealthEndpoint(parsed.toString(), parsed.host, parsed.query != null), null)
        }
    }
}

/** A response through an authenticated TLS channel proves the path, even if the resource rejects HEAD. */
data class HealthReply(val latencyMs: Long, val httpStatus: Int? = null) {
    val detail: String
        get() = if (httpStatus == null) {
            "Выход отвечает · $latencyMs мс"
        } else {
            "Выход отвечает · $latencyMs мс · сайт вернул HTTP $httpStatus"
        }

    companion object {
        private fun prepare(client: OkHttpClient, url: String): Call {
            val endpoint = requireNotNull(HealthEndpoint.saved(url)) { "Проверьте адрес проверки связи" }
            require(!client.followRedirects && !client.followSslRedirects) { "Переадресации при проверке запрещены" }
            val request = Request.Builder().url(endpoint.url).head().build()
            return client.newCall(request)
        }

        private fun read(response: Response, started: Long): HealthReply = response.use {
            check(it.code in 200..599) { "Нет конечного ответа HTTPS" }
            HealthReply(((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L), it.code)
        }

        fun measure(client: OkHttpClient, url: String): HealthReply {
            val call = prepare(client, url)
            val started = System.nanoTime()
            return read(call.execute(), started)
        }

        /** Cancel this call alone. Another check may be using the same healthy connection pool. */
        suspend fun measureBound(client: OkHttpClient, url: String, path: AppTraffic.Binding): HealthReply = coroutineScope {
            path.requireCurrent()
            val call = prepare(client, url)
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                AppTraffic.bindings.first { it !== path }
                call.cancel()
            }
            try {
                val started = System.nanoTime()
                suspendCancellableCoroutine<HealthReply> { result ->
                    result.invokeOnCancellation { call.cancel() }
                    if (result.isActive) {
                        call.enqueue(object : Callback {
                            override fun onFailure(call: Call, e: IOException) {
                                result.resumeWith(Result.failure(e))
                            }
                            override fun onResponse(call: Call, response: Response) {
                                result.resumeWith(runCatching { read(response, started) })
                            }
                        })
                    }
                }.also { path.requireCurrent() }
            } finally {
                guard.cancel()
            }
        }
    }
}
