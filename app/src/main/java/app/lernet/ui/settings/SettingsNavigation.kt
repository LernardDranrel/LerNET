package app.lernet.ui.settings

internal class SettingsNavigation(
    val onBack: () -> Unit,
    val onShareLogs: () -> Unit,
    val onOpenDiag: () -> Unit = {},
    val onOpenNetwork: () -> Unit = {},
    val onOpenApps: () -> Unit = {},
)
