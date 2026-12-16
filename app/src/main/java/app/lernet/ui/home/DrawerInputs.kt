package app.lernet.ui.home

import androidx.compose.material3.DrawerState
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.VpnStatus

internal class DrawerCatalog(
    val profiles: List<Profile>,
    val groups: List<Group>,
    val activeProfileId: String?,
    val probes: Map<String, ProfileProbe>,
    val activeFolderId: String? = null,
    val vpnStatus: VpnStatus = VpnStatus.OFF,
    val personalRules: Map<String, List<RuleNodeRecord>> = emptyMap(),
    val folderReadings: () -> FolderReadings = { FolderReadings() },
    val liveProfileId: String? = null,
)

internal class DrawerWindow(
    val onDragActiveChange: (Boolean) -> Unit = {},
    val visible: Boolean = true,
    val onClose: (() -> Unit)? = null,
    val choosingSource: Boolean = false,
    val drawerState: DrawerState? = null,
)
