package app.lernet.ui.controls

import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteContext

/** Version changes force a refresh even when the network and active connection are unchanged. */
class SiteCheckSource(
    val readContext: () -> SiteContext?,
    val readSession: suspend () -> SiteCheckSession?,
    val sourceVersion: Any? = null,
)
