package app.lernet.ui.expert

internal class ExpertNodeCommands(
    val onAdd: () -> Unit,
    val onOtherwise: () -> Unit,
    val onMove: (Int) -> Unit,
    val onDelete: () -> Unit,
    val onEdit: (() -> Unit)? = null,
    val onChannel: (() -> Unit)? = null,
    val onChild: (() -> Unit)? = null,
)
