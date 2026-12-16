package app.lernet.ui.controls

data class RouteChannelSource(
    val id: String,
    val path: String,
    val tokens: List<String>,
    val inactive: String? = null,
)
