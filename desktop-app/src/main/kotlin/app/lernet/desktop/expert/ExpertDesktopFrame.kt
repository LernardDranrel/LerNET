@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.WorkspacePaneSettings
import app.lernet.ui.controls.TemplateAction

internal class DesktopExpertChrome(
    val libraryRail: (@Composable ((String, Boolean) -> Unit) -> Unit)? = null,
    val appSettings: (@Composable (Modifier) -> Unit)? = null,
    val topChrome: @Composable () -> Unit = { DesktopModeTabs(true, {}) },
    val showSidebarBrand: Boolean = true,
    val notices: @Composable (shelfHidden: Boolean) -> Unit = {},
)

internal class ExpertPageRequests(
    val overviewRequested: Boolean = false,
    val onOverviewShown: () -> Unit = {},
    val exitsRequested: Boolean = false,
    val onExitsShown: () -> Unit = {},
)

internal class ExpertNavigationState(
    val pageName: MutableState<String>,
    val confirmation: MutableState<ExpertIntent?>,
    val recordedFlow: MutableState<ExpertConnection?>,
    val recordedPathOnly: MutableState<Boolean>,
    val previewRequest: MutableState<Long>,
    val requestedDeviceRule: MutableState<String?>,
    val inspectObject: MutableState<LibraryObject?>,
    val libraryOpen: MutableState<Boolean>,
    val inspectorOpen: MutableState<Boolean>,
)

@Composable
internal fun expertNavigationState(state: ExpertUiState) = ExpertNavigationState(
    pageName = rememberSaveable { mutableStateOf(ExpertPage.OVERVIEW.name) },
    confirmation = remember(
        state.selectedTemplateId, state.templateChoices, state.inventoryRevision,
        state.saved, state.draft, state.applied, state.nativeTunnel, state.tunnelIdentity, state.historyChange,
        state.phase, state.desiredEnabled, state.administrator, state.workspaceReady, state.protection.evidence,
        state.protection.changing, state.busy
    ) { mutableStateOf<ExpertIntent?>(null) },
    recordedFlow = remember(state.selectedTemplateId, state.historyChange) { mutableStateOf<ExpertConnection?>(null) },
    recordedPathOnly = remember { mutableStateOf(false) },
    previewRequest = remember { mutableStateOf(0L) },
    requestedDeviceRule = remember(state.selectedTemplateId) { mutableStateOf<String?>(null) },
    inspectObject = remember(state.selectedTemplateId) { mutableStateOf<LibraryObject?>(null) },
    libraryOpen = rememberSaveable { mutableStateOf(false) },
    inspectorOpen = rememberSaveable { mutableStateOf(false) },
)

internal class ExpertDesktopFrame(
    val state: ExpertUiState,
    val onIntent: (ExpertIntent) -> Unit,
    val chrome: DesktopExpertChrome,
    val library: ExpertLibraryActions,
    val onTemplateChange: suspend (TemplateAction) -> String?,
    val requests: ExpertPageRequests,
    navigation: ExpertNavigationState,
    val validation: List<String>,
    val paneSettings: WorkspacePaneSettings,
) {
    var pageName by navigation.pageName
    var confirmation by navigation.confirmation
    var recordedFlow by navigation.recordedFlow
    var recordedPathOnly by navigation.recordedPathOnly
    var previewRequest by navigation.previewRequest
    var requestedDeviceRule by navigation.requestedDeviceRule
    var inspectObject by navigation.inspectObject
    var libraryOpen by navigation.libraryOpen
    var inspectorOpen by navigation.inspectorOpen

    val page = ExpertPage.valueOf(pageName)
    val openPage: (ExpertPage) -> Unit = { pageName = it.name }
    val canSave = state.hasDraftChanges && validation.isEmpty() && !state.busy
    private val unapplied = state.phase == ExpertPhase.RUNNING && state.appliedRevision != null && state.hasUnappliedChanges
    val needsDraftBar = page != ExpertPage.PROTECTION && state.workspaceReady && (state.hasDraftChanges || unapplied)

    fun inspectConnection(flow: ExpertConnection?, historical: Boolean) {
        recordedFlow = flow?.copy(inspection = null)
        recordedPathOnly = historical
        previewRequest++
        openPage(ExpertPage.PREVIEW)
    }
}
