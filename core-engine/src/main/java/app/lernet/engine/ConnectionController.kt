package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.compile.DnsBlock
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveFeed
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.policy.AppTrafficRoute
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.ConnectionPolicyMachine
import app.lernet.engine.policy.FailoverSettings
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.MachineContext
import app.lernet.engine.policy.MachineState
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.PolicyCommand
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickReading
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.redact.LerNetLog
import app.lernet.routing.CompiledRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Single owner of the Simple policy and published connection state.
 *
 * The mutex serializes native events, probes and committed launches. The shorter
 * [ConnectionIntents] lock lets a user revoke work even while persistence is suspended.
 * Acquire the mutex first when both are needed. Never hold the intent lock over I/O.
 */
class ConnectionController(
    internal val engine: BoxEngine,
    internal val scope: CoroutineScope,
    internal val platform: ConnectionPlatform = ConnectionPlatform(),
    internal val probes: ConnectionProbes = ConnectionProbes(),
    internal val timing: ConnectionTiming = ConnectionTiming(),
    internal val boost: ConnectionBoost = ConnectionBoost(),
    val penalties: ConfigPenalties = ConfigPenalties(),
    val handshakeBudget: HandshakeBudget = HandshakeBudget(),
) {
    val liveFeed = LiveFeed()
    val boostRuntime = boost.runtime
    internal val clock = timing.clock
    internal val underlayAvailable = platform.underlayAvailable
    private val machine = ConnectionPolicyMachine()
    internal val mutex = Mutex()
    internal val intents = ConnectionIntents()
    internal val names = ConnectionNames()
    internal val elapsedMs get() = timing.monotonicMs()

    internal var machineState = MachineState.idle()
    internal val published = MutableStateFlow(machineState.snapshot)
    val snapshot: StateFlow<ConnectionSnapshot> = published.asStateFlow()
    val sessionTrail = SessionTrail(clock)
    private var recordedExit: Pair<String, SessionTrail.ExitName?>? = null

    @Volatile internal var installed = InstalledSession()
        private set

    @Volatile private var networkChangedAtMs: Long? = null

    val diagnostics = ConnectionDiagnostics(this)
    val sites = ConnectionSites(this)
    val hops = ConnectionHops(scope, probes.pathDispatcher, published, clock) { installed.endpoint }

    internal val policies = MutableStateFlow(ConnectionPolicy(machineContext(ReconnectSettings(), FailoverSettings(), null)))
    internal val policy: ConnectionPolicy get() = policies.value
    internal val checks = ConnectionChecks(this)
    internal val evidence = ConnectionEvidence(this)
    internal val backups = ConnectionBackups(this)
    internal val native = NativeLifecycle(this)

    val pathReading = checks.pathCheck.reading
    val intentEpoch: Long get() = intents.epoch
    val boostFolderForSession: String? get() = installed.boost?.folderId
    val sessionHealthUrl: String get() = installed.healthUrl
    val engineAvailable: Boolean get() = engine.isNativeAvailable

    val engineVersion: String get() = engine.engineVersion
    val ruleSetDirectoryPath: String get() = platform.ruleSetDirectory

    init {
        native.observe()
    }

    fun reserveQuick(member: String, expectedEpoch: Long): QuickAttempt = intents.reserveQuick(member, expectedEpoch)

    fun modeSwitchSource(): SimpleModeOrigin = synchronized(intents) {
        snapshot.value.modeSwitchOrigin(intentEpoch)
    }

    /** Older restart journals do not prove which routes were installed. */
    fun rulesWouldChange(candidate: CompiledRoute): Boolean? =
        installed.routingDigest?.let { it != AppliedRoutes.routing(candidate) }

    fun checkPathNow() {
        if (snapshot.value.state == ConnectionState.CONNECTED && underlayAvailable()) checks.pathCheck.request()
    }

    fun updateSettings(
        reconnect: ReconnectSettings,
        failoverEnabled: Boolean,
        group: ManualFailoverGroup?,
        displayNames: Map<String, String> = emptyMap(),
    ) {
        val snapshot = group?.copy(outboundIds = group.outboundIds.toList(), labels = group.labels.toMap())
        val next = machineContext(reconnect, FailoverSettings(failoverEnabled, group?.id), snapshot)
        synchronized(intents) {
            names.library = displayNames
            policies.value = ConnectionPolicy(next, policy)
        }
    }

    private fun machineContext(
        reconnect: ReconnectSettings,
        failover: FailoverSettings,
        group: ManualFailoverGroup?,
    ): MachineContext = MachineContext(
        reconnect = reconnect,
        failover = failover,
        group = group,
        msSinceNetworkChange = { networkChangedAtMs?.let { elapsedMs - it } ?: Long.MAX_VALUE },
        nowMs = clock,
        penalties = penalties,
        hasTunnelProbe = probes.tunnelHealthProbe != null,
        budgetWaitMs = { id -> diagnostics.keys[id]?.let { handshakeBudget.waitMs(it, elapsedMs) } ?: 0L },
    )

    fun setFailoverHandlers(
        resolve: suspend (String) -> Pair<Profile, List<RuleNodeRecord>>?,
        onSelected: suspend (FailoverSelection) -> Unit,
        read: (suspend (List<String>) -> Map<String, Profile>)? = null,
    ) {
        backups.library = BackupLibrary(resolve, onSelected, read)
    }

    suspend fun connect(
        profile: Profile,
        nodes: List<RuleNodeRecord>,
        mode: RunMode,
        settings: ConnectionSettings = ConnectionSettings(),
        userProxy: LocalProxyAccess? = installed.userProxy,
        quick: QuickAttempt? = null,
        expectedEpoch: Long? = null,
    ) {
        val epoch = synchronized(intents) {
            if (expectedEpoch != null && expectedEpoch != intentEpoch) return
            if (quick == null) intents.next() else intents.admit(quick, profile.id) ?: return
        }
        val options = StartOptions(mode, settings.logLevel, settings.defaults, userProxy, settings.healthUrl)
        SimpleStart(this, profile, options, PolicyCommand.REASON_START, epoch, quick).run(nodes)
    }

    /** A route-only restart must not undo the active proxy, exclusions, DNS defaults or health target. */
    suspend fun reapplyRoutes(profile: Profile, nodes: List<RuleNodeRecord>, origin: SimplePathOrigin): Boolean {
        val source = AppliedRoutes.source(profile)
        val (options, epoch) = mutex.withLock {
            val current = snapshot.value
            val config = current.compiledJson ?: return false
            if (current.activeProfileId != profile.id || current.activeOutboundId != profile.selectedOutboundId) return false
            // Reserve the intent while both the native callbacks and user decisions are serialized.
            val issued = synchronized(intents) {
                if (!diagnostics.ownsLivePath(origin, source)) return false
                intents.next()
            }
            StartOptions(current.mode, installed.logLevel, installed.defaults, LocalListeners.userProxy(config), sessionHealthUrl) to issued
        }
        SimpleStart(this, profile, options, PolicyCommand.REASON_START, epoch).run(nodes)
        return intentEpoch == epoch &&
            snapshot.value.let {
                it.activeProfileId == profile.id && it.state != ConnectionState.DISCONNECTED && it.state != ConnectionState.FAILED
            }
    }

    internal fun installSession(
        config: SimpleSessionConfig,
        endpoint: OutboundEndpoint?,
        proxy: LocalProxyAccess?,
        current: NormalizedOutbound?,
    ) {
        installed = InstalledSession(config, endpoint, proxy, current, config.boost?.let(boost.labels).orEmpty())
        native.ready = false
        backups.cancelGroup()
        checks.cancel()
        evidence.cancelWatches()
        evidence.reset()
        hops.invalidate()
        published.update {
            it.copy(
                serverTcpMs = null,
                tunnelLatencyMs = null,
                tunnelMeasuredAt = null,
                tunnelHttpStatus = null,
                channel = evidence.channel,
                pipeSilentCount = 0,
                liveReplies = null,
                pipeTunnelCount = 0,
                sessionHost = installed.endpoint?.host.orEmpty(),
                hopHost = "",
                hopIssue = null,
                hopFinishedAt = null,
                hopTimedOut = false,
                hopChecked = false,
                hopRunning = false,
                hops = emptyList(),
            )
        }
        hops.reachable = false
    }

    suspend fun disconnect() {
        intents.next("Сеанс остановлен.")
        mutex.withLock {
            clearSessionIntentAndDispatch(PolicyEvent.UserDisconnect)
        }
    }

    /** A delayed UI confirmation must not revoke another session's quick choice or pending restore. */
    suspend fun disconnectIfCurrent(
        expected: SimpleModeOrigin,
        onAccepted: () -> Unit = {},
    ): Boolean = mutex.withLock {
        synchronized(intents) {
            if (expected.state != ConnectionState.CONNECTED ||
                expected.cleanup != EngineCleanup.NONE ||
                expected != modeSwitchSource()
            ) {
                return@withLock false
            }
            intents.next("Сеанс остановлен.")
            onAccepted()
        }
        clearSessionIntentAndDispatch(PolicyEvent.UserDisconnect)
        true
    }

    /** System restart reuses effective JSON, including the former DNS and outbound settings. */
    suspend fun resumePersistentSession(config: SimpleSessionConfig, stillDesired: () -> Boolean): Boolean = mutex.withLock {
        if (!stillDesired() || machineState.snapshot.state != ConnectionState.DISCONNECTED) return@withLock false
        val endpoint = HealthEndpoint.saved(config.healthUrl) ?: return@withLock false
        // The private journal can predate today's DNS policy. Reconcile it once, before the
        // snapshot becomes effective. Retries and mode rollback use the exact accepted bytes.
        val compatible = DnsBlock.enforceCompiledRemote(
            config.compiledJson, config.proxyTag ?: "proxy",
            config.dnsPolicy, config.defaults.directDnsServer
        )
        val restored = restoreBoost(compatible.json, config.boost, config.boostPause)
        if (!stillDesired()) return@withLock false
        val epoch = intents.next()
        intents.restoreGate = { intentEpoch == epoch && stillDesired() }
        installSession(
            config.copy(compiledJson = restored.json, healthUrl = endpoint.url, boost = restored.plan, boostPause = restored.pause),
            config.proxyTag?.let { OutboundEndpoint.fromAssembled(config.compiledJson, it) },
            LocalListeners.userProxy(config.compiledJson), null,
        )
        config.proxyTag?.let { keyFromAssembled(config.compiledJson, it) }?.let { diagnostics.keys[config.outboundId] = it }
        dispatchLocked(
            PolicyEvent.StartRequested(config.profileId, config.outboundId, config.mode, restored.json, reason = REASON_RESUME),
        )
        true
    }

    /** Stops Simple after capturing its actual active rules and outbound, as one controller operation. */
    suspend fun suspendForModeSwitch(
        expected: SimpleModeOrigin? = null,
        stillDesired: () -> Boolean = { true },
    ): SimpleModeRestorePoint? = mutex.withLock {
        val current = machineState.snapshot
        val epoch = synchronized(intents) {
            check(
                stillDesired() &&
                    (
                        expected == null ||
                            expected.cleanup == EngineCleanup.NONE &&
                            expected == modeSwitchSource()
                        )
            ) {
                "Mode switch was superseded before Simple suspension"
            }
            intents.next()
        }
        val point = if (current.state == ConnectionState.CONNECTED &&
            current.compiledJson != null &&
            current.activeProfileId != null &&
            current.activeOutboundId != null
        ) {
            SimpleModeRestorePoint(installed.record(current, current.activeOutboundId), epoch, installed.endpoint, installed.revision)
        } else {
            null
        }
        dispatchLocked(PolicyEvent.UserDisconnect)
        point
    }

    /** Returns true only after the exact former profile/mode is connected again. */
    suspend fun restoreAfterModeSwitch(
        point: SimpleModeRestorePoint,
        stillDesired: () -> Boolean,
        timeoutMs: Long = 45_000,
    ): Boolean {
        require(timeoutMs > 0)
        return ModeRecovery(this, point, stillDesired).run(timeoutMs)
    }

    suspend fun onPermissionDenied(expectedEpoch: Long? = null) {
        val epoch = synchronized(intents) {
            if (expectedEpoch != null && expectedEpoch != intentEpoch) return
            intents.next()
        }
        mutex.withLock {
            if (intentEpoch == epoch) clearSessionIntentAndDispatch(PolicyEvent.PermissionDenied)
        }
    }

    /** A disk error must never prevent the user's Stop or permission revocation. */
    private suspend fun clearSessionIntentAndDispatch(event: PolicyEvent) {
        try {
            platform.persistSessionIntent.write(null, SessionPublication.Always)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            LerNetLog.e(TAG, "Session intent clear failed (${error.javaClass.simpleName})")
        } finally {
            dispatchLocked(event)
        }
    }

    /** Dismiss exactly the transition the person saw. A later switch can have identical display names. */
    suspend fun dismissBanner(expected: FailoverBanner) = mutex.withLock {
        val current = machineState.snapshot
        if (current.banner !== expected) return@withLock
        machineState = machineState.copy(snapshot = current.copy(banner = null))
        published.update { if (it.banner === expected) it.copy(banner = null) else it }
    }

    suspend fun onUnderlayLost() = mutex.withLock {
        if (underlayAvailable()) return@withLock
        diagnostics.measurements.clear()
        evidence.clearTraffic()
        backups.cancelChecks()
        checks.cancel(cancelTimeout = native.ready)
        evidence.cancelWatches()
        hops.reachable = false
        evidence.interrupted()
        hops.invalidate(HopIssue.NETWORK_CHANGED)
        publishRouted(networkChanged = true) { current ->
            current.copy(
                networkGeneration = diagnostics.measurements.generation,
                serverTcpMs = null, tunnelLatencyMs = null, tunnelHttpStatus = null,
                reserveNotBeforeMs = null,
                channel = evidence.channel, liveReplies = null, pipeSilentCount = 0, pipeTunnelCount = 0,
                tunnelMeasuredAt = null,
                waitingForNetwork =
                current.state in setOf(ConnectionState.CONNECTED, ConnectionState.CONNECTING, ConnectionState.RECONNECTING),
            )
        }
        publishReading()
    }

    suspend fun onUnderlayRestored() {
        if (!underlayAvailable()) return
        networkChangedAtMs = elapsedMs
        // A new network may let resting configs through: they may be tried once more (the level stays).
        if (penalties.onNetworkChanged(clock())) LerNetLog.i(TAG, "network changed: resting configs may be tried again")
        // Rounds without an answer counted on the old network say nothing about this one.
        mutex.withLock {
            backups.cancelGroup()
            val interrupted = machineState.checking && machineState.snapshot.state == ConnectionState.RECONNECTING
            diagnostics.measurements.clear()
            evidence.clearTraffic()
            evidence.networkChanged()
            backups.resetRotation()
            dispatchLocked(PolicyEvent.NetworkChanged)
            if (interrupted && !native.ready) {
                machineState.snapshot.activeOutboundId?.let {
                    native.execute(PolicyCommand.ScheduleRetry(it, UNDERLAY_RETURN_RETRY_MS, 0, PolicyCommand.REASON_RECHECK))
                }
            }
        }
        if (published.value.state == ConnectionState.RECONNECTING && native.retryJob?.isActive == true) {
            // The configs looked unavailable while the phone itself had no network: do not sit
            // out the long random recheck, try again right after the network is back.
            mutex.withLock {
                val waiting = native.pendingRecheck ?: return@withLock
                if (native.retryJob?.isActive == true) native.execute(waiting.copy(delayMs = UNDERLAY_RETURN_RETRY_MS))
            }
        }
        if (!native.ready) return
        val current = published.value.state
        if (current == ConnectionState.CONNECTED) {
            evidence.armTrafficWatch()
            evidence.armDnsHealth()
            checks.armTunnelHealth()
        } else if (current in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING) && native.retryJob?.isActive != true) {
            checks.startOutboundProbe()
            checks.armConnectTimeout()
        }
    }

    /** Snapshot collectors can skip a stop immediately followed by another launch.
     * Publish at the state transition under the controller mutex, including transitions without bytes. */
    internal fun recordSession(state: ConnectionSnapshot = snapshot.value, totals: PolicyEvent.EngineStatus? = null) {
        val label = recordedExit?.takeIf { it.first == state.activeProfileId }?.second
        sessionTrail.record(
            state.vpnStatus, state.activeProfileId, native.currentStart?.ticket,
            totals?.uplinkTotal, totals?.downlinkTotal, label,
        )
    }

    internal fun publishReading(totals: PolicyEvent.EngineStatus? = null) {
        val state = published.value
        recordSession(state, totals)
        intents.running?.observe(QuickReading(state.activeProfileId, state.vpnStatus, state.cause?.titleRu()))
    }

    internal suspend fun dispatch(event: PolicyEvent) {
        mutex.withLock { dispatchLocked(event) }
    }

    private fun waitingForNetwork(event: PolicyEvent): Boolean {
        val networkFailure = event == PolicyEvent.WatchdogMiss ||
            event == PolicyEvent.DnsHealthTimeout ||
            event == PolicyEvent.ConnectTimeout ||
            event is PolicyEvent.EngineFailed &&
            event.cause.isRetryable()
        return networkFailure && !underlayAvailable() && (native.ready || event !is PolicyEvent.EngineFailed)
    }

    private fun classify(event: PolicyEvent): PolicyEvent {
        // A generic start exception while offline can be retried once the underlay returns.
        // Invalid configuration and permission failures keep their terminal classification.
        return if (!underlayAvailable() && event is PolicyEvent.EngineFailed && event.cause is ConnectionCause.EngineStartFailed) {
            PolicyEvent.EngineFailed(ConnectionCause.DialFailure(event.cause.detail))
        } else {
            event
        }
    }

    internal fun dispatchLocked(
        event: PolicyEvent,
        verifiedBackup: Profile? = null,
        issued: ConnectionPolicy = policy,
        reservedStart: Boolean = false,
    ) {
        if (waitingForNetwork(event)) {
            LerNetLog.w(TAG, "Нет исходной сети: сохраняем VPN/TUN и ждём восстановления")
            if (!published.value.waitingForNetwork) publishRouted { it.copy(waitingForNetwork = true) }
            publishReading()
            return
        }
        val effective = classify(event)
        val (next, commands) = machine.reduce(machineState, issued.machine, effective)
        if (effective is PolicyEvent.ProbeCompleted) {
            val switch = commands.filterIsInstance<PolicyCommand.StartEngine>().singleOrNull()
            val previous = installed.outboundId
            if (switch != null && previous != null && previous != switch.outboundId) {
                backups.BackupStart(next, switch, previous, issued).prepare(verifiedBackup)
                return
            }
        }

        val transition = ConnectionTransition(effective, next, commands, machineState.proxiedReplies)
        val repeatCleanup = transition.retryStop(published.value)
        acceptDecision(transition, next, effective)
        if (effective is PolicyEvent.EngineFailed && next.snapshot.state == ConnectionState.FAILED) {
            intents.running?.refuse(effective.cause.labelRu())
        }
        publishReading(effective as? PolicyEvent.EngineStatus)
        commands.forEach { native.execute(it, issued, reservedStart) }
        if (repeatCleanup) native.execute(PolicyCommand.StopEngine(ConnectionCause.UserDisconnected))
    }

    private fun acceptDecision(transition: ConnectionTransition, next: MachineState, effective: PolicyEvent) {
        if (transition.clearsProposal) backups.pending = null
        if (transition.clearsEvidence) {
            evidence.resetReplyEvidence()
            evidence.channel = ChannelHealth.UNKNOWN
        }
        if (machineState.checking && !next.checking && effective !is PolicyEvent.ProbeCompleted) backups.cancelGroup()
        machineState = next
        if (effective is PolicyEvent.StartRequested) {
            recordedExit = effective.profileId to SessionTrail.ExitName.of(names.launchName(effective.profileId, installed))
        } else if (next.snapshot.state == ConnectionState.DISCONNECTED) {
            recordedExit = null
        }
        if (effective == PolicyEvent.NetworkChanged) {
            hops.reachable = false
            hops.invalidate(HopIssue.NETWORK_CHANGED)
        }
        val online = underlayAvailable()
        publishRouted(networkChanged = effective == PolicyEvent.NetworkChanged) { previous ->
            transition.project(
                previous, native.ready, native.currentStart?.ticket, diagnostics.measurements.generation,
                online, evidence, clock,
            )
        }
    }

    /**
     * Called under the controller mutex. A collector can run inside the StateFlow emission
     * and make its first request immediately, so commit the route before announcing it.
     */
    internal fun publishRouted(networkChanged: Boolean = false, project: (ConnectionSnapshot) -> ConnectionSnapshot) {
        val previous = published.value
        val next = project(previous)
        val route = if (next.cleanup == EngineCleanup.NONE && !next.waitingForNetwork) {
            AppTrafficRoute.of(next.state, next.compiledJson)
        } else {
            AppTraffic.Route.Closed
        }
        AppTraffic.set(route, networkChanged)
        // Only observations (e.g. hops) can race this write. Merge them without retiring the route twice.
        if (!published.compareAndSet(previous, next)) published.update(project)
    }

    private fun keyFromAssembled(json: String, tag: String): HandshakeKey? = runCatching {
        Json.parseToJsonElement(json).let { root ->
            (root as JsonObject)["outbounds"]
        }.let { it as? JsonArray }
            ?.firstOrNull { (it as? JsonObject)?.get("tag")?.toString()?.trim('"') == tag }
            ?.let { HandshakeKey.fromOutbound(it as JsonObject) }
    }.getOrNull()

    companion object {
        const val HARD_STOP_TIMEOUT_MS = 2_500L
        const val PROBE_TIMEOUT_MS = 30_000
        internal const val ACTIVE_PROBE_TIMEOUT_MS = 8_000
        internal const val UNDERLAY_RETURN_RETRY_MS = 1_000L

        /** One real check of a folder config: a jammed handshake takes 5–20 s ([TunnelProbeSchedule.CHECK_TIMEOUT_MS]). */
        const val CANDIDATE_CHECK_TIMEOUT_MS = 15_000
        internal const val CANDIDATE_BUDGET_WAIT_MS = LinkJudge.CANDIDATE_BUDGET_WAIT_MS
        internal const val REASON_RESUME = "resume"
        const val DEFAULT_L7_URL_TEST_ENABLED = false
        internal const val STATUS_LOG_EVERY = 5
        internal const val HEALTH_TICK_MS = 1_000L
        internal const val TAG = "LerNet.Engine"
    }
}
