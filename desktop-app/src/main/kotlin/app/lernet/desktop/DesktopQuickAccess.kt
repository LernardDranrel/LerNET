package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import app.lernet.ui.controls.*
import app.lernet.engine.policy.*

@Composable
internal fun DesktopQuickAccess(ui: DesktopUiState, controller: DesktopController, status: String,
    expert: Boolean, link: EdgeLink, quick: Boolean, open: () -> Unit, close: () -> Unit, exits: () -> Unit) {
    val position = WindowPosition.Aligned(Alignment.CenterStart)
    val latestLink = rememberUpdatedState(link)
    val latestReduced = rememberUpdatedState(ui.saved.reduceMotion)
    val light by key(ui.saved.edgeAlert, expert) {
        produceState(EdgeLight.Hidden) {
            if (ui.saved.edgeAlert) edgeLights(snapshotFlow { latestLink.value }, snapshotFlow { latestReduced.value },
                { System.nanoTime() / 1_000_000 }).collect { value = it }
        }
    }
    val scope = rememberCoroutineScope()
    val switch = remember(controller, expert) { QuickSwitch(scope) }
    LaunchedEffect(quick, switch) { switch.clearFinished() }
    if (light.visible && !quick) {
        Window(onCloseRequest = {}, title = "LerNET · связь", transparent = true, undecorated = true, resizable = false,
            focusable = false, alwaysOnTop = true, state = rememberWindowState(position = position, width = 48.dp, height = 58.dp)) {
            EdgeMarker(status, light, open)
        }
    }
    if (quick) {
        Window(close, title = "LerNET · состояние", alwaysOnTop = true, resizable = true,
            state = rememberWindowState(position = position, width = 370.dp, height = 500.dp)) {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                val saved = ui.saved
                val member = controller.runningProfileId() ?: saved.selectedProfileId
                val sources = remember(saved.profiles, saved.groups, member, saved.selectedFolderId) {
                    val groups = saved.groups.associate { it.id to it.name }
                    saved.groups.filter { g -> saved.profiles.any { it.groupId == g.id } }
                        .map { QuickSource(it.id, it.name, true, selected = saved.selectedFolderId == it.id) } +
                        saved.profiles.map { QuickSource(it.id, it.name, group = groups[it.groupId].orEmpty(),
                            selected = saved.selectedFolderId == null && it.id == member) }
                }
                val feedback by switch.feedback.collectAsState()
                InstrumentAppearance(saved.interfaceScale, saved.reduceMotion) {
                  Box(Modifier.fillMaxSize().background(LightGuide.background)) {
                    QuickConnectionPanel(status.removePrefix("LerNET · "), if (expert) null else ui.connectionError?.message,
                        if (expert) null else saved.profiles.firstOrNull { it.id == member }?.name,
                        sources, link, { row -> switch.pick(row.name) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { controller.quickSelect(row.id, row.folder) }
                        } }, close,
                        expertExits = if (expert) exits else null, feedback = feedback, modifier = Modifier.fillMaxSize())
                  }
                }
            }
        }
    }
}

@Composable
internal fun EdgeMarker(status: String, light: EdgeLight = EdgeLight.Alert, open: () -> Unit) {
    val label = if (light.recovering) "Связь восстановлена" else status
    Box(Modifier.size(48.dp, 58.dp).semantics { contentDescription = "LerNET · $label" }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            role = Role.Button, onClick = open), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = light.brightness }, contentAlignment = Alignment.Center) {
            GlassLens(Modifier.matchParentSize())
            Text(if (light.recovering) "✓" else "!", color = if (light.recovering) LightGuide.phosphor else LightGuide.warning,
                style = MaterialTheme.typography.headlineMedium)
        }
    }
}
