package app.lernet.config.model

data class NormalizedOutbound(
    val id: String,
    val tag: String,
    val type: String,
    val singBoxJson: String,
) {
    override fun toString() = "NormalizedOutbound(…)"
}
