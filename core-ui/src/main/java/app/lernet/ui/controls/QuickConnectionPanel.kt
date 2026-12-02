package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class QuickSource(val id: String, val name: String, val folder: Boolean = false, val group: String = "")

@Composable
fun QuickConnectionPanel(status: String, detail: String?, active: String?, sources: List<QuickSource>, attention: Boolean,
    startWithLibrary: Boolean, pick: (QuickSource) -> Unit, close: () -> Unit, expertExits: (() -> Unit)? = null) {
    var library by rememberSaveable(startWithLibrary) { mutableStateOf(startWithLibrary) }
    var query by rememberSaveable { mutableStateOf("") }
    val rows = remember(sources, query) { sources.filter { it.name.contains(query, true) || it.group.contains(query, true) } }
    val shape = RoundedCornerShape(14.dp)
    Surface(Modifier.fillMaxWidth().testTag("quick_panel"), shape = shape, color = LightGuide.panel) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (expertExits == null) "LerNET · VPN" else "LerNET · Эксперт", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                InstrumentAuxKey(close) { Text("Закрыть") }
            }
            Column(Modifier.fillMaxWidth().background(LightGuide.glass, shape).border(1.dp, LightGuide.rim, shape).padding(12.dp)) {
                Text(status, style = MaterialTheme.typography.titleMedium, color = if (attention) LightGuide.warning else LightGuide.phosphor)
                active?.let { Text(it, color = LightGuide.ink, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                detail?.takeIf { it.isNotBlank() && it != status }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted) }
            }
            if (expertExits != null) LightGuideKey("Открыть выходы схемы", expertExits, Modifier.fillMaxWidth())
            else if (!library) LightGuideKey("Сменить конфиг", { library = true }, Modifier.fillMaxWidth(), enabled = sources.isNotEmpty())
            else {
                InstrumentField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Конфиг или папка") })
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    if (rows.isEmpty()) item { Text("Нет подходящих источников", Modifier.padding(12.dp), color = LightGuide.muted) }
                    items(rows, key = { (if (it.folder) "g:" else "p:") + it.id }) { row ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { pick(row); library = false }.heightIn(min = 46.dp)
                            .padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            BranchIcon(if (row.folder) BranchGlyph.FOLDER else BranchGlyph.EXIT)
                            Column { Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (row.group.isNotBlank()) Text(row.group, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall) }
                        }
                        HorizontalDivider(color = LightGuide.rim)
                    }
                }
            }
        }
    }
}
