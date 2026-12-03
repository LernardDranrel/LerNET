package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.lernet.ui.controls.*

internal typealias InspectorContent = @Composable (Modifier, (() -> Unit)?) -> Unit

internal class DesktopInspectorHost(val open: () -> Unit) {
    var content by mutableStateOf<InspectorContent?>(null)
}

internal val LocalDesktopInspector = staticCompositionLocalOf<DesktopInspectorHost?> { null }

/** A route editor supplies its live selection to the same physical rail as the connection console. */
@Composable
internal fun BindDesktopInspector(content: InspectorContent) {
    val host = LocalDesktopInspector.current ?: return
    val current by rememberUpdatedState(content)
    val panel: InspectorContent = remember(host) { { modifier, close -> current(modifier, close) } }
    DisposableEffect(host, panel) {
        host.content = panel
        onDispose { if (host.content === panel) host.content = null }
    }
}

@Composable
internal fun DesktopSideSheet(left: Boolean, close: () -> Unit, width: Dp, content: @Composable () -> Unit) {
    val position = remember(left) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize) = IntOffset(if (left) 0 else (windowSize.width - popupContentSize.width).coerceAtLeast(0), 0)
        }
    }
    Popup(position, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        Column(Modifier.width(width).fillMaxHeight().instrumentRail()) {
            Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (left) "Библиотека" else "Инспектор", Modifier.padding(start = 9.dp), color = LightGuide.ink)
                InstrumentAuxKey(close, Modifier.testTag("panel_close")) { Text("Закрыть") }
            }
            androidx.compose.material3.HorizontalDivider(color = LightGuide.rim)
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
internal fun DesktopInspector(
    title: String, readings: List<InspectorReading>, onReport: (() -> Unit)?, expanded: Boolean, close: () -> Unit,
    docked: Boolean, width: Dp, onJournal: (() -> Unit)? = null,
) {
    val contextual = LocalDesktopInspector.current?.content
    if (docked) Box(Modifier.width(width).fillMaxHeight().instrumentRail().testTag("workspace_inspector")) {
        if (contextual != null) contextual(Modifier.fillMaxSize(), null)
        else SessionInspector(title, readings, onReport, Modifier.fillMaxSize(), onJournal)
        androidx.compose.material3.VerticalDivider(Modifier.align(Alignment.CenterStart), color = LightGuide.rim)
    } else if (expanded) DesktopSideSheet(false, close, width) {
        if (contextual != null) contextual(Modifier.fillMaxSize(), null)
        else SessionInspector(title, readings, onReport?.let { { close(); it() } }, Modifier.fillMaxSize(), onJournal?.let { { close(); it() } })
    }
}
