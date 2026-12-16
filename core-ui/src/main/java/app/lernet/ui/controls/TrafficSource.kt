package app.lernet.ui.controls

import app.lernet.engine.boost.BoostExitLabels
import app.lernet.engine.boost.BoostHistory
import app.lernet.engine.boost.BoostNetwork

internal class TrafficSource(
    val folder: String,
    val labels: BoostExitLabels,
    val history: BoostHistory,
    val now: Long,
    val networks: List<BoostNetwork>,
)
