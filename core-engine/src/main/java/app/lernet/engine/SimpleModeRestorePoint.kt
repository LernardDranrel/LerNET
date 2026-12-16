package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.net.OutboundEndpoint

/** Captures the effective running configuration, never a newer repository draft. Contains secrets. */
class SimpleModeRestorePoint internal constructor(
    internal val session: SimpleSessionConfig,
    internal val controllerEpoch: Long,
    internal val endpoint: OutboundEndpoint?,
    internal val activeRevision: NormalizedOutbound?,
) {
    val profileId: String get() = session.profileId
    val outboundId: String get() = session.outboundId
    val mode: RunMode get() = session.mode

    internal fun matches(snapshot: ConnectionSnapshot): Boolean =
        snapshot.activeProfileId == profileId && snapshot.activeOutboundId == outboundId && snapshot.mode == mode

    override fun toString() = "SimpleModeRestorePoint"
}
