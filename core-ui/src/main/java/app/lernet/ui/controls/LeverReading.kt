package app.lernet.ui.controls
enum class NetworkLeverLamp { OFF, PENDING, HEALTHY, ERROR }

/** The lever position follows the requested state. Its lamp follows engine acknowledgement. */
class LeverReading(
    val accessibleName: String,
    val stateLabel: String,
    val lamp: NetworkLeverLamp,
    val lampDescription: String,
)
