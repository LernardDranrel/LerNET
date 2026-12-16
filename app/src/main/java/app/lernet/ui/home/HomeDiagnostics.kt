package app.lernet.ui.home

import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.net.OutboundEndpoint
import kotlinx.coroutines.flow.StateFlow

internal class HomeDiagnostics(private val controller: ConnectionController, private val state: StateFlow<HomeUiState>) {
    val boostRuntime get() = controller.boostRuntime
    val siteRows get() = controller.liveFeed.journal
    val sessionTrail get() = controller.sessionTrail
    val pathReading get() = controller.pathReading
    fun checkPathNow() = controller.checkPathNow()
    fun siteContext() = controller.sites.context()
    fun siteExitNames() = controller.sites.exitNames(state.value.profiles)
    suspend fun siteProbeSession() = controller.sites.probeSession { state.value.profiles }
    fun folderReadings() = controller.diagnostics.folderReadings(state.value.profiles)

    fun refreshHop() {
        val current = state.value
        if (current.snapshot.state in setOf(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.RECONNECTING)) {
            controller.hops.refresh()
        } else {
            current.activeProfile?.selectedOutbound()?.singBoxJson
                ?.let(OutboundEndpoint::parse)
                ?.let(controller.hops::preview)
        }
    }

    fun cancelHop() = controller.hops.cancel()
}
