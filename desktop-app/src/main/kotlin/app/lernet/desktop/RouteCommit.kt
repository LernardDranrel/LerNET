package app.lernet.desktop

internal class RouteCommit(
    val onSave: () -> Unit,
    val canSave: Boolean,
    val saveText: String = "Готово",
    val modified: Boolean = false,
    val pending: Boolean = false,
)
