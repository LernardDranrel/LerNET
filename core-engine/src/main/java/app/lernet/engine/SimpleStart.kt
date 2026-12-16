package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.ConnectionController.Companion.TAG
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.ProfileDns
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.redact.LerNetLog
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class StartOptions(
    val mode: RunMode,
    val logLevel: String,
    val defaults: EngineDefaults,
    val userProxy: LocalProxyAccess?,
    val healthUrl: String,
)

/**
 * Compile and flush without holding the controller mutex. Commit and admit under the same
 * user decision so a late backup cannot overwrite a user's Stop or a newer selection.
 */
internal class SimpleStart(
    private val owner: ConnectionController,
    private val profile: Profile,
    private val options: StartOptions,
    private val reason: String,
    private val epoch: Long,
    private val quick: QuickAttempt? = null,
    private val replacement: ConnectionBackups.BackupStart? = null,
) {
    private val engine = owner.engine
    private val platform = owner.platform
    private val diagnostics = owner.diagnostics
    private val probes = owner.probes
    private val boost = owner.boost
    private val mode = options.mode
    private val logLevel = options.logLevel
    private val effectiveLog = if (logLevel == "warn" || logLevel == "error") "info" else logLevel
    private val name = owner.names.displayName(profile)

    private suspend fun reject(cause: ConnectionCause) = owner.mutex.withLock {
        if (owner.intentEpoch == epoch) {
            quick?.refuse(cause.labelRu())
            if (replacement != null) replacement.reject() else owner.dispatchLocked(PolicyEvent.EngineFailed(cause))
        }
    }

    suspend fun run(nodes: List<RuleNodeRecord>) {
        val endpoint = HealthEndpoint.saved(options.healthUrl)
        if (endpoint == null) {
            reject(ConnectionCause.InvalidConfig(listOf("Проверьте адрес проверки связи")))
            return
        }
        CrashTrail.mark("controller.connect enter profile=${profile.id} mode=$mode")
        val outbound = profile.selectedOutbound()
        if (outbound == null) {
            reject(ConnectionCause.InvalidConfig(listOf("нет выбранного outbound")))
            return
        }
        val compiled = try {
            RouteCompiler.compile(nodes.toRouting(), RoutePlatform.ANDROID)
        } catch (error: Throwable) {
            CrashTrail.recordFailure("RouteCompiler.compile", error)
            reject(ConnectionCause.InvalidRouteTree(listOf(error.message ?: "compile")))
            return
        }
        DiagnosticLevels.apply(logLevel)
        HandshakeKey.fromOutboundJson(outbound.singBoxJson)?.let { diagnostics.keys[outbound.id] = it }
        val assembled = assembleConfig(outbound, compiled) ?: return
        val config = SimpleSessionConfig(
            profile.id, outbound.id, assembled.json, mode, logLevel, options.defaults, assembled.proxyTag, profile.dnsPolicy,
            assembled.boost, assembled.boostPause, endpoint.url, AppliedRoutes.source(profile), AppliedRoutes.routing(compiled),
        )
        stageSession(config, outbound, assembled)
    }

    private suspend fun assembleConfig(outbound: NormalizedOutbound, compiled: CompiledRoute): AssembledConfig? {
        val standby = owner.backups.standbyCandidates(outbound.id)
        val assembled = try {
            // Both variants use the same credentials for LerNET's own requests.
            val appProxy = LocalProxyAccess.random(ConfigAssembler.APP_PROXY_PORT)
            fun assemble(boost: BoostRequest?, backups: List<NormalizedOutbound>) = ConfigAssembler.assemble(
                outbound, compiled, mode, logLevel = effectiveLog,
                dns = ProfileDns(profile.dnsJson, profile.dnsPolicy),
                options = AssemblyOptions(
                    ruleSetDirectory = platform.ruleSetDirectory,
                    defaults = options.defaults,
                    userProxy = options.userProxy,
                    appProxy = appProxy,
                    standby = backups,
                    boost = boost,
                ),
            )
            val proposed = assemble(boost.forProfile(profile.id), standby)
            val auto = proposed.boost?.takeIf { it.automatic != null }
            proposed.checkOptionalRoutes({
                auto == null || withContext(Dispatchers.IO) { auto.prepareAutomaticRoutes() }
            }, { engine.validateCompiledConfig(it) }) {
                assemble(null, emptyList())
            }
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            CrashTrail.recordFailure("ConfigAssembler.assemble", error)
            reject(ConnectionCause.InvalidConfig(listOf(error.message ?: "assemble")))
            return null
        }
        if (!assembled.isValid) {
            reject(ConnectionCause.InvalidRouteTree(assembled.errors))
            return null
        }
        return assembled
    }

    /** Serialisation and fsync must not freeze the old service, its replies or Stop. */
    private suspend fun stageSession(config: SimpleSessionConfig, outbound: NormalizedOutbound, assembled: AssembledConfig) {
        if (!owner.mutex.withLock { stillRequested() }) return
        var entered = false
        try {
            platform.persistSessionIntent.prepare(config) { commit ->
                entered = true
                owner.mutex.withLock {
                    val accepted = publishLaunch(commit, outbound) ?: return@withLock
                    owner.intents.restoreGate = { owner.intentEpoch == accepted }
                    activate(config, outbound, assembled)
                }
            }
        } catch (error: Exception) {
            if (entered) throw error
            currentCoroutineContext().ensureActive()
            owner.mutex.withLock { storageFailed(error) }
        }
    }

    private fun activate(config: SimpleSessionConfig, outbound: NormalizedOutbound, assembled: AssembledConfig) {
        val target = OutboundEndpoint.parse(outbound.singBoxJson)
            ?: OutboundEndpoint.fromAssembled(assembled.json, assembled.proxyTag)
        owner.names.launched[profile.id] = name
        owner.installSession(config, target, assembled.userProxy, outbound)
        owner.intents.running = quick
        assembled.notes.forEach { LerNetLog.i(TAG, it) }
        assembled.boostNote?.let { LerNetLog.i(TAG, it) }
        CrashTrail.mark("controller.connect profile=${profile.id} mode=$mode l7Gate=${probes.l7UrlTestEnabled}")
        if (assembled.boost == null) LerNetLog.i(TAG, "assembled config mode=$mode outbounds=${assembled.standbyTags.size + 1}")
        LerNetLog.i(TAG, "L7 probe tcp=${owner.installed.endpoint?.label() ?: "missing"} log=$effectiveLog")
        owner.dispatchLocked(
            PolicyEvent.StartRequested(
                profileId = profile.id,
                outboundId = outbound.id,
                mode = mode,
                compiledJson = assembled.json,
                reason = reason,
            ),
            reservedStart = replacement != null,
        )
    }

    private fun stillRequested(): Boolean {
        if (owner.intentEpoch != epoch) return false
        if (replacement == null || replacement.current()) return true
        replacement.reject(withdrawn = true)
        return false
    }

    private fun storageFailed(error: Exception) {
        LerNetLog.e(TAG, "Session intent write failed (${error.javaClass.simpleName})")
        if (owner.intentEpoch == epoch) {
            if (replacement != null) {
                replacement.storageFailed(profile)
            } else {
                val cause = ConnectionCause.InvalidConfig(listOf("Не удалось сохранить намерение запуска VPN"))
                quick?.refuse(cause.labelRu())
                owner.dispatchLocked(PolicyEvent.EngineFailed(cause))
            }
        }
    }

    /** The controller is serialised. Stop can still revoke this intent at the publication boundary. */
    private suspend fun publishLaunch(commit: SessionCommit, outbound: NormalizedOutbound): Long? {
        if (!stillRequested()) return null
        val previous = replacement?.let { owner.installed.record(owner.machineState.snapshot, it.previous) }
        var published = false
        val written = try {
            commit.apply { publish ->
                synchronized(owner.intents) {
                    val allowed = owner.intentEpoch == epoch && mayPublish(outbound)
                    if (allowed) {
                        publish()
                        published = true
                    }
                    allowed
                }
            }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (previous != null && published) undoReplacement(previous)
            storageFailed(error)
            return null
        }
        // The atomic move and resumption of this coroutine are two separate events.
        val accepted = admit(written)
        if (accepted == null && previous != null) {
            if (published) undoReplacement(previous)
            replacement.reject(withdrawn = true)
        }
        return accepted
    }

    private fun admit(written: Boolean) = synchronized(owner.intents) {
        when {
            !written || owner.intentEpoch != epoch -> null
            replacement == null -> epoch
            else -> replacement.admit()
        }
    }

    private fun mayPublish(outbound: NormalizedOutbound): Boolean {
        if (replacement == null) return true
        if (!replacement.current()) return false
        return diagnostics.keys[outbound.id]?.let(diagnostics::takeBudget) ?: true
    }

    private suspend fun undoReplacement(previous: SimpleSessionConfig) {
        if (optionalBackup("intent rollback") { platform.persistSessionIntent.write(previous, SessionPublication.Always) } == true) return
        // If storage failed, do not let an unapproved session restart from the journal.
        optionalBackup("intent clear") { platform.persistSessionIntent.write(null, SessionPublication.Always) }
    }

    private fun List<RuleNodeRecord>.toRouting(): List<RuleNode> = map { it.toRuleNode() }
}
