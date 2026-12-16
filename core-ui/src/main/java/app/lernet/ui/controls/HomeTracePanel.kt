package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
                            if (trace != null) {
                                InstrumentMenuItem({ Text("Трасса") }, {
                                    commandsOpen = false
                                    openTrace()
                                }, Modifier.testTag("home_trace_jump"))
                            }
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
        } else if (shortConsoleHeight(maxWidth) != null) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    title, Modifier.weight(1f), color = LightGuide.ink, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.headlineSmall
                )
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
    Column(
        Modifier.fillMaxWidth().bringIntoViewRequester(anchor).testTag("home_trace_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        InstrumentHeading(
            "Трасса",
            action = onDetails?.let { open ->
                { InstrumentAuxKey(open, Modifier.testTag("home_trace_details")) { Text("Подробнее") } }
            }
        )
        content()
    }
}

/** Keep the actual target and the disclosure next to the explicit control, even on a narrow phone. */
/** IPv6 wraps between complete groups. Assistive tools still receive the original address as one label. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TraceTarget(value: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val groups = remember(value) {
        if (value.length in 12..47 && value.count { it == ':' } > 1 && value.all { it in "0123456789AaBbCcDdEeFf:.[]" }) {
            buildList {
                var start = 0
                for (i in value.indices) {
                    if (i == value.lastIndex || value[i] == ':' && value[i + 1] != ':') {
                        add(value.substring(start, i + 1))
                        start = i + 1
                    }
                }
            }
        } else {
            emptyList()
        }
    }
    if (groups.isEmpty()) {
        Text(value, modifier, style = style, color = color)
        return
    }
    FlowRow(modifier.clearAndSetSemantics { text = AnnotatedString(value) }) {
        groups.forEach { Text(it, style = style, color = color, fontFamily = FontFamily.Monospace) }
    }
}

@Composable
fun TraceRequestBar(
    host: String,
    title: String,
    notice: String,
    action: String,
    running: Boolean,
    start: () -> Unit,
    cancel: (() -> Unit)?,
    enabled: Boolean,
) {
    val stop = cancel?.takeIf { running }
    val run: @Composable (Modifier) -> Unit = { modifier ->
        InstrumentAuxKey(
            onClick = stop ?: start,
            modifier = modifier.heightIn(min = 46.dp).testTag(if (stop == null) "trace_start" else "trace_cancel"),
            enabled = stop != null || (enabled && !running && host.isNotBlank()),
        ) { Text(if (stop == null) action else "Остановить") }
    }
    val destination: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
            TraceTarget(
                host.ifBlank { "Выберите кассету с адресом сервера" },
                MaterialTheme.typography.bodySmall, LightGuide.muted, Modifier.testTag("trace_destination")
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth < 306.dp * scale) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                destination(Modifier.fillMaxWidth())
                run(Modifier.fillMaxWidth())
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                destination(Modifier.weight(1f))
                run(Modifier)
            }
        }
    }
    if (host.isNotBlank() && !running) {
        Text(
            notice, Modifier.testTag("trace_notice"),
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
        )
    }
}
