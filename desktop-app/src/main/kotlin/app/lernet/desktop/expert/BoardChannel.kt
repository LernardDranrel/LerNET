package app.lernet.desktop.expert

internal data class BoardChannel(
    val id: String,
    val name: String,
    val destination: String,
    val sources: List<String>,
    val nextChannel: String? = null
)
