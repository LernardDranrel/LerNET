package app.lernet.ui.expert

internal class ExpertSchemaLinks(
    val requestedDeviceRule: String? = null,
    val onPathCheck: () -> Unit = {},
    val onRuleOpened: () -> Unit = {},
)
