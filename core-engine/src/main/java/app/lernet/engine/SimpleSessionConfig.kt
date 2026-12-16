package app.lernet.engine

import app.lernet.config.model.DnsPolicy
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.policy.HealthEndpoint

/** Effective session for Android's system restart. Private storage only; JSON contains credentials. */
data class SimpleSessionConfig(
    val profileId: String,
    val outboundId: String,
    val compiledJson: String,
    val mode: RunMode,
    val logLevel: String,
    val defaults: EngineDefaults,
    val proxyTag: String?,
    val dnsPolicy: DnsPolicy,
    val boost: BoostPlan? = null,
    val boostPause: BoostPause? = null,
    val healthUrl: String = HealthEndpoint.DEFAULT,
    val sourceDigest: String? = null,
    val routingDigest: String? = null,
) {
    override fun toString() = "SimpleSessionConfig(…)"
}
