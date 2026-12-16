package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.PauseAnnouncements
import app.lernet.ui.controls.SiteReserveDrop

internal class DesktopPanels(
    val paneSettings: WorkspacePaneSettings,
    val shelfView: DesktopShelfView,
    library: MutableState<Boolean>,
    inspector: MutableState<Boolean>,
) {
    var libraryOpen by library
    var inspectorOpen by inspector
    var choosingCassette by mutableStateOf(false)
    val cassetteFocus = FocusRequester()
    var pickerCaller by mutableStateOf<FocusRequester?>(null)
    var dockBounds by mutableStateOf<Rect?>(null)
    var dockTarget by mutableStateOf(false)
    val siteDrop = SiteReserveDrop()
    val inspectorHost = DesktopInspectorHost {
        paneSettings.inspectorHidden = false
        inspectorOpen = true
    }

    @Composable
    fun RestoreFocus(tab: Tab, editorId: String?, expertControl: ExpertControl?) {
        if (tab != Tab.PROFILES || editorId != null || choosingCassette) PauseAnnouncements()
        LaunchedEffect(choosingCassette, tab, editorId, expertControl != null) {
            if (expertControl != null || tab != Tab.PROFILES || editorId != null) {
                choosingCassette = false
                pickerCaller = null
            } else if (!choosingCassette) {
                pickerCaller?.let { caller ->
                    pickerCaller = null
                    withFrameNanos {}
                    if (!runCatching { caller.requestFocus(FocusDirection.Enter) }.getOrDefault(false)) {
                        cassetteFocus
                            .requestFocus()
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberDesktopPanels(shelfView: DesktopShelfView): DesktopPanels {
    val library = rememberSaveable { mutableStateOf(false) }
    val inspector = rememberSaveable { mutableStateOf(false) }
    val paneSettings = LocalWorkspacePanes.current ?: remember { WorkspacePaneSettings() }
    return remember(shelfView, paneSettings) { DesktopPanels(paneSettings, shelfView, library, inspector) }
}
