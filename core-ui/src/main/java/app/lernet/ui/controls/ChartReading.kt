package app.lernet.ui.controls

import app.lernet.engine.boost.BoostExitLabels
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostTrafficChart

internal class ChartReading(
    val chart: BoostTrafficChart,
    val index: Int,
    val labels: BoostExitLabels,
    val network: BoostNetwork?,
    val source: String,
)
