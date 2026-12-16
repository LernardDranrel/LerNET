package app.lernet.ui.controls

data class SettingsIndex(
    val platform: SettingsPlatform,
    val query: String,
    val returnTo: SettingPanel? = null,
    val fieldLabels: Map<SettingPanel, List<String>> = emptyMap(),
)
