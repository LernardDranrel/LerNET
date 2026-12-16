package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.lernet.engine.policy.EdgeLight
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.edgeLights
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.GlassLens
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.QuickConnectionPanel
import app.lernet.ui.controls.QuickPanelActions
import app.lernet.ui.controls.QuickPanelReading
import app.lernet.ui.controls.QuickSource
import app.lernet.ui.controls.rememberQuickModeGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DesktopQuickAccess(
    ui: DesktopUiState,
    controller: DesktopController,
    reading: DesktopQuickReading,
    quick: Boolean,
    open: () -> Unit,
    close: () -> Unit,
    exits: () -> Unit,
) {
    val position = WindowPosition.Aligned(Alignment.CenterStart)
    val latestLink = rememberUpdatedState(reading.link)
    val latestReduced = rememberUpdatedState(ui.saved.reduceMotion)
    val light by key(ui.saved.edgeAlert, reading.expert) {
        produceState(EdgeLight.Hidden) {
            if (ui.saved.edgeAlert) {
                edgeLights(
                    snapshotFlow { latestLink.value }, snapshotFlow { latestReduced.value },
                    { System.nanoTime() / 1_000_000 }
                ).collect { value = it }
            }
        }
    }
    val scope = rememberCoroutineScope()
    val switch = remember(controller, reading.expert) { QuickSwitch(scope) }
    LaunchedEffect(quick, switch) { switch.clearFinished() }
    if (light.visible && !quick) {
        Window(
            onCloseRequest = {},
            title = "${DesktopStore.windowLabel} · связь", transparent = true, undecorated = true, resizable = false,
            focusable = false, alwaysOnTop = true, state = rememberWindowState(position = position, width = 48.dp, height = 58.dp)
        ) {
            EdgeMarker(reading.status, light, open)
        }
    }
    if (quick) {
        Window(
            close, title = "${DesktopStore.windowLabel} · состояние", alwaysOnTop = true, resizable = true,
            state = DesktopWindowSize.QUICK.rememberState(position)
        ) {
            DesktopQuickPanel(ui, controller, reading, switch, close, exits)
        }
    }
}

@Composable
internal fun DesktopQuickPanel(
    ui: DesktopUiState,
    controller: DesktopController,
    reading: DesktopQuickReading,
    switch: QuickSwitch,
    close: () -> Unit,
    exits: () -> Unit,
) {
    MaterialTheme(colorScheme = LightGuide.scheme, typography = desktopTypography, shapes = InstrumentShapes) {
        val saved = ui.saved
        val member = controller.liveSession.runningProfileId() ?: saved.selectedProfileId
        val labels = remember(saved.profiles, saved.groups) { saved.libraryLabels() }
        val sources = remember(labels, member, saved.selectedFolderId) {
            val occupied = saved.profiles.mapNotNullTo(hashSetOf()) { it.groupId }
            saved.groups.filter { it.id in occupied }.map {
                QuickSource(it.id, labels.folders.getValue(it.id), true, selected = saved.selectedFolderId == it.id)
            } + saved.profiles.map {
                QuickSource(
                    it.id, labels.profiles.getValue(it.id), group = labels.owner(it.id).orEmpty(),
                    selected = saved.selectedFolderId == null && it.id == member
                )
            }
        }
        val feedback by switch.feedback.collectAsState()
        val path by controller.pathReading.collectAsState()
        val boost by controller.boostRuntime.activity.collectAsState()
        val tunnel by controller.tunnel.state.collectAsState()
        val session = BoostSession(saved.selectedFolderId, ui.vpnStatus(tunnel), reading.expert)
        InstrumentAppearance(saved.interfaceScale, saved.reduceMotion) {
            Box(Modifier.fillMaxSize().background(LightGuide.background)) {
                val review = rememberQuickModeGate(switch, reading.expert)
                val panel = QuickPanelReading(
                    status = reading.status.removePrefix("LerNET · "),
                    detail = if (reading.expert) null else ui.connectionError?.message,
                    active = if (reading.expert) null else labels.standaloneProfiles[member],
                    link = reading.link,
                    feedback = feedback,
                    path = path,
                    boostSummary = session.quickSummary(boost),
                )
                QuickConnectionPanel(
                    panel,
                    sources,
                    QuickPanelActions(
                        pick = { row ->
                            switch.pick(row.standalone(labels), row.id, row.folder) {
                                withContext(Dispatchers.IO) {
                                    controller.choices.quickSelect(row.id, row.folder, review, saved)
                                }
                            }
                        },
                        close = close,
                        expertExits = if (reading.expert) exits else null,
                        checkPath = controller::checkPathNow,
                    ),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
internal fun EdgeMarker(status: String, light: EdgeLight = EdgeLight.Alert, open: () -> Unit) {
    val label = if (light.recovering) "Связь восстановлена" else status
    Box(
        Modifier.size(48.dp, 58.dp).semantics { contentDescription = "LerNET · $label" }
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                role = Role.Button, onClick = open
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = light.brightness }, contentAlignment = Alignment.Center) {
            GlassLens(Modifier.matchParentSize())
            Text(
                if (light.recovering) "✓" else "!", color = if (light.recovering) LightGuide.phosphor else LightGuide.warning,
                style = MaterialTheme.typography.headlineMedium
            )
        }
    }
}
