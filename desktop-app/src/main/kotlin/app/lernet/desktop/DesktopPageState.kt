package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteObservation
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.TraceWorkspace
import kotlinx.coroutines.CoroutineScope

/** Retain navigation and unsaved editor state while switching between pages in the basic workspace. */
internal class DesktopPageState(
    private val source: DesktopController,
    private val siteScope: CoroutineScope,
    val siteNavigationState: SaveableStateHolder,
    initialPage: String?,
    editor: MutableState<String?>,
    owner: MutableState<String?>,
) {
    var tab by mutableStateOf(Tab.entries.firstOrNull { it.name == initialPage } ?: Tab.PROFILES)
    var editorId by editor
    var routeOwnerId by owner
    var settingContext by mutableStateOf<SettingPanel?>(null)
    var editorDirty by mutableStateOf(false)
    var leaveEditor by mutableStateOf<(() -> Unit)?>(null)
    val commands = DesktopLibraryCommands()
    var shownRoutes by mutableStateOf<List<InspectorReading>>(emptyList())
    var beforeTrace by mutableStateOf(Tab.DIAGNOSTICS)
    val traceWorkspace = TraceWorkspace()
    var beforeSite by mutableStateOf(Tab.PROFILES)
    var siteCheck by mutableStateOf<SiteCheck?>(null)
    val journalTape = JournalTape()

    fun navigate(action: () -> Unit) {
        val proceed = {
            editorId = null
            editorDirty = false
            action()
        }
        if (editorId != null && editorDirty) leaveEditor = proceed else proceed()
    }

    fun openSite(observation: SiteObservation? = null) = navigate {
        if (tab != Tab.SITE) beforeSite = tab
        siteCheck?.stop()
        siteCheck = SiteCheck(siteScope, observation?.let { source.sites.exitNames()?.apply(it) ?: it })
        tab = Tab.SITE
    }

    fun openJournal(at: Long?) = navigate {
        journalTape.focus(at)
        tab = Tab.DIAGNOSTICS
    }

    fun openTrace() = navigate {
        if (tab != Tab.TRACE) beforeTrace = tab
        tab = Tab.TRACE
    }
}

@Composable
internal fun rememberDesktopPageState(controller: DesktopController, preview: DesktopScreenPreview?): DesktopPageState {
    val editor = rememberSaveable { mutableStateOf<String?>(null) }
    val owner = rememberSaveable { mutableStateOf<String?>(null) }
    val siteScope = rememberCoroutineScope()
    val siteNavigationState = rememberSaveableStateHolder()
    return remember(controller) {
        DesktopPageState(controller, siteScope, siteNavigationState, preview?.page, editor, owner)
    }
}
