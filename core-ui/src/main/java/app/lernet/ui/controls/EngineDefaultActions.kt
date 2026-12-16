package app.lernet.ui.controls

import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.RealityKeyShare

class EngineDefaultActions(
    val onDnsPolicy: (DnsPolicy) -> Unit,
    val onDnsServer: (String) -> Unit,
    val onMtu: (Int) -> Unit,
    val onSingleChannel: (Boolean) -> Unit,
    val onFragmentTls: (Boolean) -> Unit,
    val onKeyShare: (RealityKeyShare) -> Unit,
)
