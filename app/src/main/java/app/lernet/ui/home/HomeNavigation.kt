package app.lernet.ui.home

import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.SessionTrail

internal class HomeLibraryNavigation(
    val onOpenDrawer: () -> Unit,
    val onChooseSource: () -> Unit = onOpenDrawer,
    val onAddConfig: () -> Unit = onOpenDrawer,
    val onFirstImport: (String) -> Unit = { onAddConfig() },
    val onRestore: () -> Unit = onOpenDrawer,
    val onOpenConfig: ((String) -> Unit)? = null,
    val onOpenRoutes: ((String) -> Unit)? = null,
)

internal class HomeNavigation(
    val library: HomeLibraryNavigation,
    val onOpenSettings: () -> Unit,
    val onOpenDiag: () -> Unit,
    val onOpenExpert: (() -> Unit)? = null,
    val onOpenTrace: (() -> Unit)? = null,
    val onOpenNetwork: (() -> Unit)? = null,
    val onCheckSite: (() -> Unit)? = null,
    val onJournalAt: ((Long) -> Unit)? = null,
)

internal class HomeReadings(
    val onRefreshHop: () -> Unit,
    val onCancelHop: (() -> Unit)? = null,
    val sessionTrail: SessionTrail? = null,
    val boostRuntime: BoostRuntime? = null,
    val pathReading: PathReading? = null,
)
