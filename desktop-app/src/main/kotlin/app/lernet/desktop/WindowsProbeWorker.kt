package app.lernet.desktop

import app.lernet.engine.policy.FolderMeasurements
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * One logical check at a time. The diagnostics reader must still observe real replies, Boost
 * and network changes while the destination is silent. Only the reader publishes a result.
 * An old native call may ignore interruption, so leave a second slot for the new session.
 */
internal class WindowsProbeWorker : AutoCloseable {
    sealed interface Result
    data class Path(val response: TunnelHealthResult, val reading: FolderMeasurements.Ticket?, val atMs: Long) : Result
    data class Node(val reachable: Boolean, val error: String, val proof: Long) : Result
    data object Interrupted : Result

    private class Work(val session: WindowsSimpleConnection, val network: Long, val result: Future<Result>)
    private val pool = ThreadPoolExecutor(
        2, 2, 60L, TimeUnit.SECONDS, ArrayBlockingQueue(1),
        ThreadFactory { task -> Thread(task, "lernet-windows-path").apply { isDaemon = true } },
    ).apply { allowCoreThreadTimeOut(true) }
    private var pending: Work? = null
    val busy: Boolean @Synchronized get() = pending != null

    @Synchronized
    fun start(session: WindowsSimpleConnection, network: Long, run: () -> Result): Boolean {
        if (pending != null || pool.isShutdown) return false
        return try {
            pending = Work(session, network, pool.submit<Result> { run() })
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    /** Never block the reader, even if a DNS provider takes longer than its HTTP timeout. */
    @Synchronized
    fun take(session: WindowsSimpleConnection, network: Long): Result? {
        val work = pending ?: return null
        if (work.session !== session || work.network != network) {
            cancel()
            return null
        }
        if (!work.result.isDone) return null
        pending = null
        return try {
            work.result.get()
        } catch (_: CancellationException) {
            Interrupted
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            Interrupted
        } catch (_: ExecutionException) {
            Interrupted
        }
    }

    @Synchronized fun cancel() {
        val work = pending ?: return
        work.result.cancel(true)
        pool.purge()
        pending = null
    }

    @Synchronized override fun close() {
        cancel()
        pool.shutdownNow()
    }
}
