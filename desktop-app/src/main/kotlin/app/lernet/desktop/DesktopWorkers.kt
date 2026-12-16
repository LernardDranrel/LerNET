package app.lernet.desktop

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.update

/** Stop may complete before either preparation worker returns. Recompute the UI under the session lock. */
internal class DesktopWorkers(private val session: DesktopSession) {
    private val starting = AtomicBoolean(false)
    private val switching = AtomicBoolean(false)
    val launching get() = starting.get()
    val changing get() = switching.get()
    val busy get() = launching || changing

    fun startLaunch() = starting.set(true)
    fun startSwitch() = switching.set(true)
    fun finishLaunch() = finish(starting)
    fun finishSwitch() = finish(switching)

    fun status(ui: DesktopUiState, stopping: Boolean = ui.connectionWork == ConnectionWork.STOPPING): DesktopUiState {
        val preparing = busy
        val work = when {
            stopping && (preparing || session.tunnel.state.value.status == TunnelStatus.STOPPING) -> ConnectionWork.STOPPING
            preparing -> ConnectionWork.PREPARING
            else -> ConnectionWork.IDLE
        }
        return ui.copy(connectionWork = work)
    }

    private fun finish(flag: AtomicBoolean) = synchronized(session.lock) {
        flag.set(false)
        session.shelf.mutable.update { status(it) }
    }
}
