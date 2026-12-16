package app.lernet.config.net

import app.lernet.config.parse.ImportText
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

fun interface RemoteTextFetcher {
    suspend fun fetch(url: String, path: AppTraffic.Binding): Result

    suspend fun fetch(url: String): Result = fetch(url, AppTraffic.bind())

    sealed class Result {
        data class Ok(
            val body: String,
            val contentType: String? = null,
            /** Only headers used for refresh scheduling. */
            val headers: Map<String, String> = emptyMap(),
        ) : Result() {
            override fun toString() = "Ok(length=${body.length})"
        }

        data class Err(val message: String) : Result()
    }
}

class OkHttpTextFetcher(
    private val client: OkHttpClient = defaultClient(),
) : RemoteTextFetcher {
    override suspend fun fetch(url: String, path: AppTraffic.Binding): RemoteTextFetcher.Result = try {
        // The read timeout starts again for every chunk and each redirect is a new call.
        // One wall-clock limit covers the full sequence, including the final response body.
        val timeout = client.callTimeoutMillis.toLong().takeIf { it > 0 } ?: SOURCE_TIMEOUT_MS
        withTimeoutOrNull(minOf(timeout, SOURCE_TIMEOUT_MS)) {
            readSource(url.toHttpUrl(), path)
        } ?: RemoteTextFetcher.Result.Err(TIMEOUT_MESSAGE)
    } catch (_: IllegalArgumentException) {
        RemoteTextFetcher.Result.Err("Проверьте адрес источника")
    } catch (ioe: IOException) {
        RemoteTextFetcher.Result.Err(
            when (ioe) {
                is InterruptedIOException -> TIMEOUT_MESSAGE
                is AppTraffic.ClosedException -> AppTraffic.CLOSED_MESSAGE
                is AppTraffic.PathChangedException -> AppTraffic.PATH_CHANGED
                else -> "Не удалось загрузить: сетевая ошибка"
            },
        )
    }

    // Inspect each hop before opening the next connection. An explicitly imported
    // HTTP URL can upgrade to HTTPS; an HTTPS response cannot opt the user back out.
    private val sourceClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private suspend fun readSource(source: HttpUrl, path: AppTraffic.Binding): RemoteTextFetcher.Result {
        val progress = currentCoroutineContext()[SourceProgress]
        val reader = path.client(sourceClient)
        var address = source
        repeat(MAX_REDIRECTS + 1) {
            val request = Request.Builder().url(address).get().build()
            val result = path.read(reader.newCall(request)) { response ->
                val next = if (response.isRedirect && client.followRedirects) {
                    response.header("Location")?.let(address::resolve)
                } else {
                    null
                }
                when {
                    response.isSuccessful -> readCapped(response, progress)
                    next == null -> RemoteTextFetcher.Result.Err("HTTP ${response.code}")
                    address.isHttps && !next.isHttps ->
                        RemoteTextFetcher.Result.Err("Источник HTTPS перенаправил на HTTP без шифрования. Загрузка остановлена.")
                    next.scheme != address.scheme && !client.followSslRedirects ->
                        RemoteTextFetcher.Result.Err("Переход на другой протокол запрещён")
                    else -> {
                        address = next
                        null
                    }
                }
            }
            if (result != null) return result
        }
        return RemoteTextFetcher.Result.Err("Слишком много перенаправлений источника")
    }

    private fun readCapped(response: Response, progress: SourceProgress?): RemoteTextFetcher.Result {
        val type = response.header("Content-Type")
        val headers = response.header("profile-update-interval")?.let { mapOf("profile-update-interval" to it) }.orEmpty()
        val body = response.body ?: return RemoteTextFetcher.Result.Ok("", type, headers)
        val length = body.contentLength().takeIf { it >= 0L }
        if (length != null && length > MAX_BODY_BYTES) return tooLarge()
        val source = body.source()
        progress?.read(0, length)
        val buf = Buffer()
        // One read() returns at most one segment (8 KiB): read until the end, or until the cap is passed.
        while (true) {
            if (source.read(buf, READ_CHUNK) == -1L) break
            if (buf.size > MAX_BODY_BYTES) return tooLarge()
            progress?.read(buf.size, length)
        }
        progress?.inspecting()
        return try {
            RemoteTextFetcher.Result.Ok(ImportText.decode(buf.readByteArray()), type, headers)
        } catch (_: ImportText.Unreadable) {
            RemoteTextFetcher.Result.Err("Источник вернул текст не в кодировке UTF-8")
        }
    }

    private fun tooLarge() = RemoteTextFetcher.Result.Err("Ответ больше $MAX_BODY_BYTES байт")

    companion object {
        const val MAX_BODY_BYTES = 8L * 1024L * 1024L
        private const val READ_CHUNK = 64L * 1024L
        private const val MAX_REDIRECTS = 20
        private const val SOURCE_TIMEOUT_MS = 60_000L
        private const val TIMEOUT_MESSAGE = "Время ожидания истекло"

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
    }
}
