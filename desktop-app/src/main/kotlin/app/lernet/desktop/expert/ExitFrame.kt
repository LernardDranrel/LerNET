package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.desktop.DesktopProfileCopy
import app.lernet.desktop.rememberProfileCopy
import app.lernet.routing.policy.PolicyChannel

internal class ExitFiltersState(
    val selected: MutableState<String?>,
    val sleepingOnly: MutableState<Boolean>,
    val section: MutableState<ExitSection>,
    val query: MutableState<String>,
)

internal class ExitEditors(
    val chooseOwner: MutableState<Boolean>,
    val editingChannel: MutableState<PolicyChannel?>,
    val editingProfile: MutableState<String?>,
    val editingFolder: MutableState<String?>,
    val pendingPolicy: MutableState<ExpertDraftSubmission?>,
    val externalEditor: MutableState<Boolean>,
    val editingExternal: MutableState<ExpertExternalProfile?>,
    val externalDetails: MutableState<ExpertExternalProfile?>,
    val importedInterfaceDetails: MutableState<ExpertProfile?>,
)

@Composable
internal fun exitFrame(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    library: ExpertLibraryActions,
    navigation: ExitNavigation,
): ExitFrame {
    val filters = ExitFiltersState(
        selected = remember(state.nativeTunnel) { mutableStateOf<String?>(null) },
        sleepingOnly = rememberSaveable { mutableStateOf(false) },
        section = rememberSaveable { mutableStateOf(ExitSection.ALL) },
        query = rememberSaveable { mutableStateOf("") },
    )
    val editors = ExitEditors(
        chooseOwner = remember { mutableStateOf(false) },
        editingChannel = remember { mutableStateOf<PolicyChannel?>(null) },
        editingProfile = remember { mutableStateOf<String?>(null) },
        editingFolder = remember { mutableStateOf<String?>(null) },
        pendingPolicy = remember { mutableStateOf<ExpertDraftSubmission?>(null) },
        externalEditor = remember { mutableStateOf(false) },
        editingExternal = remember { mutableStateOf<ExpertExternalProfile?>(null) },
        externalDetails = remember { mutableStateOf<ExpertExternalProfile?>(null) },
        importedInterfaceDetails = remember { mutableStateOf<ExpertProfile?>(null) },
    )
    return ExitFrame(state, onIntent, library, navigation, filters, editors, rememberProfileCopy())
}

internal class ExitFrame(
    val state: ExpertUiState,
    val onIntent: (ExpertIntent) -> Unit,
    val library: ExpertLibraryActions,
    val navigation: ExitNavigation,
    filters: ExitFiltersState,
    editors: ExitEditors,
    val duplication: DesktopProfileCopy,
) {
    var selected by filters.selected
    var sleepingOnly by filters.sleepingOnly
    var section by filters.section
    var query by filters.query
    var chooseOwner by editors.chooseOwner
    var editingChannel by editors.editingChannel
    var editingProfile by editors.editingProfile
    var editingFolder by editors.editingFolder
    var pendingPolicy by editors.pendingPolicy
    var externalEditor by editors.externalEditor
    var editingExternal by editors.editingExternal
    var externalDetails by editors.externalDetails
    var importedInterfaceDetails by editors.importedInterfaceDetails
    val duplicate: ((String) -> Unit)? = library.onCopyProfile?.let { save ->
        { id -> if (!state.busy) duplication.start { save(id) } }
    }

    fun closeEditors() {
        editingChannel = null
        editingProfile = null
        editingFolder = null
    }
}
