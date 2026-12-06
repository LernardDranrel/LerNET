package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.lernet.ui.controls.*
import kotlinx.coroutines.launch

/** A docked detail can dismiss the selection. A drawer owns its close key and can close after navigation. */
internal data class InspectorDismissal(val selection: (() -> Unit)? = null, val drawer: (() -> Unit)? = null)
internal typealias InspectorContent = @Composable (Modifier, InspectorDismissal) -> Unit
internal class InspectorBinding(val content: InspectorContent, val clearSelection: (() -> Unit)?, val fallback: FocusRequester)

internal class DesktopInspectorHost(val open: () -> Unit) {
    var binding by mutableStateOf<InspectorBinding?>(null)
    var origin: FocusRequester? = null
}

internal val LocalDesktopInspector = staticCompositionLocalOf<DesktopInspectorHost?> { null }

@Composable
internal fun Modifier.inspectorOrigin(): Modifier {
    val host = LocalDesktopInspector.current ?: return this
    val requester = remember { FocusRequester() }
    DisposableEffect(host, requester) {
        onDispose { if (host.origin === requester) host.origin = null }
    }
    return focusRequester(requester).onFocusChanged { if (it.isFocused) host.origin = requester }
}

/** A route editor supplies its live selection to the same physical rail as the connection console. */
@Composable
internal fun BindDesktopInspector(clearSelection: (() -> Unit)?, fallback: FocusRequester, content: InspectorContent) {
    val host = LocalDesktopInspector.current ?: return
    val current by rememberUpdatedState(content)
    val clear by rememberUpdatedState(clearSelection)
    val binding = remember(host, fallback, clearSelection != null) {
        InspectorBinding({ modifier, dismissal -> current(modifier, dismissal) },
            if (clearSelection == null) null else ({ clear?.invoke() }), fallback)
    }
    DisposableEffect(host, binding) {
        host.binding = binding
        onDispose { if (host.binding === binding) host.binding = null }
    }
}

@Composable
internal fun DesktopSideSheet(left: Boolean, close: () -> Unit, width: Dp, title: String? = if (left) "Библиотека" else "Инспектор", content: @Composable () -> Unit) {
    val position = remember(left) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize) = IntOffset(if (left) 0 else (windowSize.width - popupContentSize.width).coerceAtLeast(0), 0)
        }
    }
    Popup(position, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        Column(Modifier.width(width).fillMaxHeight().instrumentRail()) {
            if (title != null) Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.padding(start = 9.dp), color = LightGuide.ink)
                InstrumentAuxKey(close, Modifier.testTag("panel_close")) { Text("Закрыть") }
            }
            if (title != null) androidx.compose.material3.HorizontalDivider(color = LightGuide.rim)
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
internal fun DesktopInspector(
    title: String, readings: List<InspectorReading>, onReport: (() -> Unit)?, expanded: Boolean, close: () -> Unit,
    docked: Boolean, width: Dp, onJournal: (() -> Unit)? = null,
    onTrace: (() -> Unit)? = null,
) {
    val host = LocalDesktopInspector.current
    val contextual = host?.binding
    val scope = rememberCoroutineScope()
    val dismissSelection: (() -> Unit)? = contextual?.clearSelection?.let { clear ->
        {
            val origin = host?.origin
            clear()
            scope.launch {
                withFrameNanos { }
                if (origin == null || host?.origin !== origin || !origin.requestFocus(FocusDirection.Enter)) {
                    contextual.fallback.requestFocus()
                }
            }
            Unit
        }
    }
    if (docked) Box(Modifier.width(width).fillMaxHeight().instrumentRail().testTag("workspace_inspector")) {
        if (contextual != null) contextual.content(Modifier.fillMaxSize(), InspectorDismissal(selection = dismissSelection))
        else SessionInspector(title, readings, onReport, Modifier.fillMaxSize(), onJournal, onTrace)
        androidx.compose.material3.VerticalDivider(Modifier.align(Alignment.CenterStart), color = LightGuide.rim)
    } else if (expanded) DesktopSideSheet(false, { close(); dismissSelection?.invoke() }, width) {
        if (contextual != null) contextual.content(Modifier.fillMaxSize(), InspectorDismissal(drawer = close))
        else SessionInspector(title, readings, onReport?.let { { close(); it() } }, Modifier.fillMaxSize(),
            onJournal?.let { { close(); it() } }, onTrace?.let { { close(); it() } })
    }
}
