package app.lernet.engine

import android.os.SystemClock
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.redact.LerNetLog
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.HTTPHeaders
import io.nekohasekai.libbox.Libbox
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Standalone RPCs connect to a process-wide socket. A new service may be listening on that
 * socket by the time a blocking call returns. Never spend the old request on its replacement.
 */
internal class CommandSession(
    private val server: CommandServer,
    private val current: () -> Boolean,
) {
    suspend fun probe(tag: String, url: String, timeoutMs: Int): Result<Int> = try {
        val budget = Deadline(timeoutMs)
        val delay = withClient(trace = true) { client ->
            CrashTrail.mark("before urlTestOutbound JNI timeoutMs=$timeoutMs")
            val remaining = budget.remaining()
            val tested = try {
                client.urlTestOutbound(tag, url, remaining)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                checkCurrent()
                CrashTrail.mark("URLTest RPC unavailable (${error.javaClass.simpleName})")
                null
            }
            checkCurrent()
            if (tested == null) {
                fetch(client, tag, url, budget)
            } else {
                val failure = tested.error
                if (!failure.isNullOrBlank()) throw IOException(failure)
                budget.checkTime()
                CrashTrail.mark("after urlTestOutbound JNI delay=${tested.delay}")
                tested.delay
            }
        }
        Result.success(delay)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (changed: Replaced) {
        Result.failure(changed)
    } catch (error: Exception) {
        report(error)
    } catch (linkage: LinkageError) {
        report(linkage)
    }

    private suspend fun fetch(client: CommandClient, tag: String, url: String, budget: Deadline): Int {
        checkReady()
        val remaining = budget.remaining()
        CrashTrail.mark("before getURLViaOutbound timeoutMs=$remaining")
        val response = client.getURLViaOutbound(tag, url, remaining, GET_URL_LIMIT, HTTPHeaders())
        checkCurrent()
        budget.checkTime()
        val status = response.status()
        check(status in 200..299) { "HTTP $status" }
        CrashTrail.mark("after getURLViaOutbound status=$status")
        return response.elapsedMs()
    }

    suspend fun boost(tag: String, url: String, timeoutMs: Int): BoostProbe? = available {
        val budget = Deadline(timeoutMs)
        withClient(trace = false) { client ->
            val result = client.urlTestOutbound(tag, url, budget.remaining())
            val failure = result.error.orEmpty()
            when {
                failure.startsWith(MISSING_EXIT) -> null
                failure.isNotBlank() -> BoostProbe.failure(failure)
                budget.expired -> BoostProbe.failure("i/o timeout")
                else -> BoostProbe.reply(result.delay)
            }
        }
    }

    /** The engine's admission lock covers the mutation, including the native acknowledgement. */
    suspend fun select(selector: String, tag: String): Boolean = available {
        withClient(trace = false) { client ->
            client.selectOutbound(selector, tag)
            true
        }
    } == true

    private suspend fun checkCurrent() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw Replaced()
    }

    private suspend fun checkReady() {
        checkCurrent()
        check(server.ready()) { "command server not ready" }
        checkCurrent()
    }

    private suspend fun <T> withClient(trace: Boolean, block: suspend (CommandClient) -> T): T {
        if (trace) CrashTrail.mark("before probe CommandServer.ready")
        checkReady()
        // Standalone unary calls manage their own RPC connection. connect() requires a stream handler.
        if (trace) CrashTrail.mark("before newStandaloneCommandClient")
        val client = Libbox.newStandaloneCommandClient()
        val result = try {
            checkCurrent()
            block(client)
        } finally {
            if (trace) CrashTrail.mark("before L7 client.disconnect")
            runCatching { client.disconnect() }.onFailure {
                LerNetLog.w(TAG, "L7 probe client disconnect failed (${it.javaClass.simpleName})")
            }
        }
        checkReady()
        return result
    }

    private suspend fun <T> available(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    private suspend fun report(error: Throwable): Result<Int> {
        currentCoroutineContext().ensureActive()
        if (!current()) return Result.failure(Replaced())
        val safe = ProbeFailure.clean(error)
        CrashTrail.recordFailure("L7 probe", safe)
        return Result.failure(safe)
    }

    private class Replaced : IllegalStateException("command server changed")

    /** Zero has no deadline in the native API. Never round an exhausted budget down to zero. */
    private class Deadline(timeoutMs: Int) {
        private val until = SystemClock.elapsedRealtime() + timeoutMs.toLong()
        val expired: Boolean get() = SystemClock.elapsedRealtime() >= until

        init {
            require(timeoutMs > 0) { "invalid probe timeout" }
        }

        fun remaining(): Int {
            val left = until - SystemClock.elapsedRealtime()
            if (left <= 0) throw SocketTimeoutException("i/o timeout")
            return left.toInt()
        }

        fun checkTime() {
            if (expired) throw SocketTimeoutException("i/o timeout")
        }
    }

    companion object {
        private const val TAG = "LerNet.Libbox"
        private const val GET_URL_LIMIT = 2_048
        internal const val MISSING_EXIT = "outbound or endpoint not found"
    }
}
