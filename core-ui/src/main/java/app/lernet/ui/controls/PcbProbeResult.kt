package app.lernet.ui.controls

import app.lernet.routing.policy.PolicyRoutePreview

data class PcbProbeResult(val preview: PolicyRoutePreview, val run: Int, val address: String? = null) {
    /** Don't draw a packet on traces it will not reach. A separate readout retains the hypothetical path. */
    val onBoard: PcbProbeResult? get() = takeIf { preview.beforeBoard == null }
}
