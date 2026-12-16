package app.lernet.ui.controls

import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostProbeIndex

internal class BoostCatalogue(
    val index: BoostProbeIndex,
    val setup: BoostSetup,
    val fingerprints: Map<String, String?>,
    val activity: BoostActivity?,
    val automaticOnly: Boolean,
)
