package app.lernet.engine.live

import app.lernet.engine.site.RequestEndpoint

object DestPing {
    fun parseHostPort(destination: String): Pair<String, Int>? =
        RequestEndpoint.fromCore(destination).tcpTarget()

    fun tcp(
        host: String,
        port: Int,
        timeoutMs: Int,
        nowMs: () -> Long,
        connect: (host: String, port: Int, timeoutMs: Int) -> Unit,
    ): Result<Long> {
        val start = nowMs()
        return runCatching {
            connect(host, port, timeoutMs)
            (nowMs() - start).coerceAtLeast(0L)
        }
    }
}
