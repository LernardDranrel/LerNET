package app.lernet.ui.controls

class QuickPanelActions(
    val pick: (QuickSource) -> Unit,
    val close: () -> Unit,
    val expertExits: (() -> Unit)? = null,
    val checkPath: (() -> Unit)? = null,
)
