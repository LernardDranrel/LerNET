package app.lernet.desktop

import app.lernet.ui.controls.SettingPanel

internal class DesktopSettingActions(
    val onRequestElevation: () -> Unit,
    val onOpenNetwork: (() -> Unit)? = null,
    val onOpenApps: (() -> Unit)? = null,
    val onContext: (SettingPanel?) -> Unit = {},
)
