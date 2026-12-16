package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.type
import app.lernet.desktop.observation.ClientObservationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Composable
internal fun DesktopNetworkWorkspace(controller: DesktopController, onClose: (() -> Unit)? = null) {
    val state by controller.state.collectAsState()
    DesktopNetworkWindow(
        scale = state.saved.interfaceScale, reducedMotion = state.saved.reduceMotion,
        readDiagnosticLog = { controller.tunnel.state.value.logs },
        onClose = onClose,
        readClientContext = {
            val saved = controller.state.value.saved
            val profile = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
            val outbound = profile?.outbounds?.firstOrNull { it.id == profile.selectedOutboundId }
            val endpoint = runCatching {
                outbound?.singBoxJson?.let {
                    Json.parseToJsonElement(it).jsonObject["server"]?.jsonPrimitive?.content
                }
            }.getOrNull().orEmpty()
            ClientObservationContext(
                profile?.name.orEmpty(),
                endpoint,
                outbound?.type.orEmpty(),
                profile?.modeOverride ?: saved.mode,
                controller.tunnel.state.value.status.name,
                controller.tunnel.state.value.message,
                APP_VERSION
            )
        },
    )
}
