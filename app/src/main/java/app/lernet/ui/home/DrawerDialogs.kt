package app.lernet.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.config.model.FolderRemoval
import app.lernet.ui.controls.FolderPage

internal class DrawerDialogs(
    folderBenchState: MutableState<String?>,
    subscriptionInfoState: MutableState<String?>,
    creatingGroupState: MutableState<Boolean>,
    settingsGroupState: MutableState<String?>,
    folderPageState: MutableState<FolderPage>,
    chooseFolderForState: MutableState<String?>,
    renameGroupState: MutableState<String?>,
    movingIdState: MutableState<String?>,
) {
    var folderBench by folderBenchState
    var subscriptionInfo by subscriptionInfoState
    var creatingGroup by creatingGroupState
    var settingsGroup by settingsGroupState
    var folderPage by folderPageState
    var chooseFolderFor by chooseFolderForState
    var renameGroup by renameGroupState
    var movingId by movingIdState

    var comparing by mutableStateOf<String?>(null)
    var deleteGroup by mutableStateOf<FolderRemoval?>(null)
    var createMenu by mutableStateOf(false)

    fun openFolderSettings(groupId: String, page: FolderPage = FolderPage.CONNECTION) {
        folderPage = page
        settingsGroup = groupId
    }
}

@Composable
internal fun rememberDrawerDialogs(): DrawerDialogs {
    val folderBench = rememberSaveable { mutableStateOf<String?>(null) }
    val subscriptionInfo = rememberSaveable { mutableStateOf<String?>(null) }
    val creatingGroup = rememberSaveable { mutableStateOf(false) }
    val settingsGroup = rememberSaveable { mutableStateOf<String?>(null) }
    val folderPage = rememberSaveable { mutableStateOf(FolderPage.CONNECTION) }
    val chooseFolderFor = rememberSaveable { mutableStateOf<String?>(null) }
    val renameGroup = rememberSaveable { mutableStateOf<String?>(null) }
    val movingId = rememberSaveable { mutableStateOf<String?>(null) }
    return remember {
        DrawerDialogs(folderBench, subscriptionInfo, creatingGroup, settingsGroup, folderPage, chooseFolderFor, renameGroup, movingId)
    }
}
