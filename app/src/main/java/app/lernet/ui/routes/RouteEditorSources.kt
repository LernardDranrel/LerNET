package app.lernet.ui.routes

import app.lernet.config.transfer.RouteScheme

class RouteEditorSources(
    val owners: List<RouteOwnerChoice> = emptyList(),
    val onOwner: (String) -> Unit = {},
    val readScheme: (suspend (String) -> RouteScheme)? = null,
    val importScheme: (suspend (String, RouteScheme) -> Unit)? = null,
) {
    val canTransfer get() = readScheme != null && importScheme != null
}
