package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.net.AppTraffic
import app.lernet.desktop.observation.ObservationConnectionSlot
import app.lernet.engine.text.UserText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** A reply belongs to a path and a request. Cancellation of the old one must not clear the new one. */
internal class DesktopIpCheck(private val scope: CoroutineScope, private val access: DesktopObservationAccess) : AutoCloseable {
    private val connection = ObservationConnectionSlot()
    private var ipPath: AppTraffic.Binding? = null
    private var job: Job? = null
    var probing by mutableStateOf(false)
        private set
    var result by mutableStateOf<String?>(null)
        private set

    suspend fun watch() {
        AppTraffic.bindings.collect {
            if (ipPath?.current == false) clear(AppTraffic.PATH_CHANGED)
        }
    }

    fun clear(notice: String? = null) {
        ipPath = null
        job?.cancel()
        connection.cancelRequest()
        probing = false
        result = notice
    }

    fun start(path: AppTraffic.Binding) {
        if (probing || !path.current || path.route == AppTraffic.Route.Closed) return
        ipPath = path
        val request = connection.beginRequest()
        probing = true
        job = scope.launch { read(path, request) }
    }

    private suspend fun read(path: AppTraffic.Binding, request: Long) {
        result = "Запрашиваем внешний адрес у api.ipify.org…"
        try {
            val reply = runInterruptible(Dispatchers.IO) {
                path.requireCurrent()
                access.publicIp(path, connection, request)
            }
            if (connection.isCurrent(request)) result = if (path.current) reply else AppTraffic.PATH_CHANGED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: AppTraffic.ClosedException) {
            failed(path, request, AppTraffic.CLOSED_MESSAGE)
        } catch (failure: Exception) {
            val reason = UserText.withReason("Адрес не получен", failure).trimEnd('.')
            failed(path, request, "$reason. Этот ответ относится только к проверке IP.")
        } finally {
            connection.release(request)
            if (connection.isCurrent(request)) probing = false
        }
    }

    private fun failed(path: AppTraffic.Binding, request: Long, reason: String) {
        if (!connection.isCurrent(request)) return
        ipPath = null
        result = if (path.current) reason else AppTraffic.PATH_CHANGED
    }

    override fun close() {
        job?.cancel()
        connection.close()
    }
}
