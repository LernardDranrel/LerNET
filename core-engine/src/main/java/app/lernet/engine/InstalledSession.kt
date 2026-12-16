package app.lernet.engine

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.ConnectionController.Companion.TAG
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.redact.LerNetLog

/**
 * Launch settings travel together. The compiled document lives only in the machine snapshot
 * and in explicit save points. Never expose a proxy or a revision in logs.
 */
internal class InstalledSession(
    config: SimpleSessionConfig? = null,
    val endpoint: OutboundEndpoint? = null,
    val userProxy: LocalProxyAccess? = null,
    val revision: NormalizedOutbound? = null,
    labels: Map<String, String> = emptyMap(),
) {
    val outboundId = config?.outboundId
    val logLevel = config?.logLevel ?: "warn"
    val defaults = config?.defaults ?: EngineDefaults()
    val healthUrl = config?.healthUrl ?: HealthEndpoint.DEFAULT
    val proxyTag = config?.proxyTag
    val dnsPolicy = config?.dnsPolicy ?: DnsPolicy.UNDERLAY
    val boost = config?.boost
    val pause = config?.boostPause
    val sourceDigest = config?.sourceDigest
    val routingDigest = config?.routingDigest

    @Volatile var labels = labels
        private set

    @Volatile var standbyRefused = false
        private set

    /** Settings may arrive after an automatic restore. Keep the first known names for this launch. */
    fun resolveLabels(source: ConnectionBoost): Map<String, String> {
        if (labels.isEmpty() && boost != null) labels = source.labels(boost)
        return labels
    }

    fun record(current: ConnectionSnapshot, outbound: String): SimpleSessionConfig =
        SimpleSessionConfig(
            requireNotNull(current.activeProfileId), outbound, requireNotNull(current.compiledJson), current.mode,
            logLevel, defaults, proxyTag, dnsPolicy, boost, pause, healthUrl, sourceDigest, routingDigest,
        )

    fun markRefusedStandby(json: String) {
        if (!standbyRefused && ConfigAssembler.hasStandby(json)) {
            // A backup the core cannot load must never cost the running config: drop the extras.
            standbyRefused = true
            LerNetLog.w(TAG, "core refused the config with standby backups; next start without them")
        }
    }

    fun launchJson(compiled: String): String = if (standbyRefused) ConfigAssembler.withoutStandby(compiled) else compiled
}
