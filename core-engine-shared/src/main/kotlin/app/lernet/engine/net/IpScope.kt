package app.lernet.engine.net

import app.lernet.ui.routes.isPublicTraceAddress

/** Exclude addresses that cannot identify a public transit network. */
internal object IpScope {
    fun isSkipped(ip: String) = !isPublicTraceAddress(ip)
}
