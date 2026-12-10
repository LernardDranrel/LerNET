package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import kotlinx.coroutines.launch

@Composable
fun HomeConsoleHeading(title: String, trace: BringIntoViewRequester?, onCheckSite: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val scale = density.fontScale.coerceAtLeast(1f)
        val short = maxWidth < (if (onCheckSite == null) 390.dp else 470.dp) * scale
        val traceRect = remember(density) { Rect(0f, 0f, 1f, with(density) { 455.dp.toPx() }) }
        var commandsOpen by remember { mutableStateOf(false) }
        var mechanismOpen by rememberSaveable { mutableStateOf(false) }
        val openTrace: () -> Unit = {
            if (trace != null) scope.launch { trace.bringIntoView(traceRect) }
        }
        val actions: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (short && onCheckSite != null) {
                    SiteCheckKey(onCheckSite)
                    Box {
                        InstrumentIconKey({ commandsOpen = true }, Modifier.size(45.dp).testTag("home_console_menu")) {
                            KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды пульта")
                        }
                        InstrumentMenu(commandsOpen, { commandsOpen = false }) {
                            if (trace != null) InstrumentMenuItem({ Text("Трасса") }, {
                                commandsOpen = false
                                openTrace()
                            }, Modifier.testTag("home_trace_jump"))
                            InstrumentMenuItem({ Text("Разрез гнезда") }, {
                                commandsOpen = false
                                mechanismOpen = true
                            }, Modifier.testTag("cassette_cutaway"))
                        }
                    }
                } else {
                    if (trace != null) InstrumentAuxKey(openTrace, Modifier.testTag("home_trace_jump")) { Text("Трасса") }
                    if (onCheckSite != null) SiteCheckKey(onCheckSite)
                    CassetteMechanismButton(compact = short && trace != null)
                }
            }
        }
        if (onCheckSite != null && maxWidth < 280.dp * scale) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                InstrumentHeading(title)
                actions()
            }
        } else {
            InstrumentHeading(title, action = actions)
        }
        if (mechanismOpen) CassetteMechanism { mechanismOpen = false }
    }
}

/** The connection page and the full trace workspace share one live map and one collection command. */
@Composable
fun HomeTracePanel(onDetails: (() -> Unit)?, anchor: BringIntoViewRequester, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(anchor).testTag("home_trace_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstrumentHeading("Трасса", action = onDetails?.let { open ->
            { InstrumentAuxKey(open, Modifier.testTag("home_trace_details")) { Text("Подробнее") } }
        })
        content()
    }
}
