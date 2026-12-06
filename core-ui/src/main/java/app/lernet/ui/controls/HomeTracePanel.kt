package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import kotlinx.coroutines.launch

@Composable
fun HomeConsoleHeading(title: String, trace: BringIntoViewRequester?) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val short = maxWidth < 390.dp * density.fontScale.coerceAtLeast(1f)
        val traceRect = remember(density) { Rect(0f, 0f, 1f, with(density) { 455.dp.toPx() }) }
        InstrumentHeading(title, action = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (trace != null) InstrumentAuxKey({ scope.launch { trace.bringIntoView(traceRect) } },
                    Modifier.testTag("home_trace_jump")) { Text("Трасса") }
                CassetteMechanismButton(compact = short && trace != null)
            }
        })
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
