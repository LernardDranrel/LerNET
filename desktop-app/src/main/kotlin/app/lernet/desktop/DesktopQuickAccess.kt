package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import app.lernet.ui.controls.*

@Composable
internal fun DesktopQuickAccess(ui: DesktopUiState, tunnel: TunnelSnapshot, controller: DesktopController, status: String,
    expert: Boolean, attention: Boolean, quick: Boolean?, open: () -> Unit, close: () -> Unit, exits: () -> Unit) {
    val position = WindowPosition.Aligned(Alignment.CenterStart)
    if (ui.saved.edgeAlert && attention && quick == null) {
        Window(onCloseRequest = {}, title = "LerNET · связь", transparent = true, undecorated = true, resizable = false,
            focusable = false, alwaysOnTop = true, state = rememberWindowState(position = position, width = 48.dp, height = 58.dp)) {
            EdgeMarker(status, open)
        }
    }
    if (quick != null) {
        Window(close, title = "LerNET · состояние", alwaysOnTop = true, resizable = true,
            state = rememberWindowState(position = position, width = 370.dp, height = 500.dp)) {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                val saved = ui.saved
                val sources = remember(saved.profiles, saved.groups) {
                    val groups = saved.groups.associate { it.id to it.name }
                    saved.groups.filter { g -> saved.profiles.any { it.groupId == g.id } }.map { QuickSource(it.id, it.name, true) } +
                        saved.profiles.map { QuickSource(it.id, it.name, group = groups[it.groupId].orEmpty()) }
                }
                val profile = confirmedProfileSelection(saved, tunnel, controller::select)
                val folder = confirmedProfileSelection(saved, tunnel, controller::selectFolder, folder = true)
                Box(Modifier.fillMaxSize().background(LightGuide.panel)) {
                    QuickConnectionPanel(status, if (expert) null else ui.connectionError?.message,
                        if (expert) null else saved.profiles.firstOrNull { it.id == (controller.runningProfileId() ?: saved.selectedProfileId) }?.name,
                        sources, attention, quick, { if (it.folder) folder(it.id) else profile(it.id) }, close,
                        expertExits = if (expert) exits else null)
                }
            }
        }
    }
}

@Composable
internal fun EdgeMarker(status: String, open: () -> Unit) {
    val shape = RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp)
    Box(Modifier.size(48.dp, 58.dp).clip(shape).background(Brush.linearGradient(listOf(
        LightGuide.bevel.copy(alpha = .92f), LightGuide.elevated.copy(alpha = .94f), LightGuide.well.copy(alpha = .90f))))
        .border(1.dp, LightGuide.metal, shape).semantics { contentDescription = "LerNET · $status" }
        .clickable(role = Role.Button, onClick = open), contentAlignment = Alignment.Center) {
        Text("!", color = LightGuide.warning, style = MaterialTheme.typography.headlineMedium)
    }
}
