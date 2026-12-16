package app.lernet.engine

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostOmissions
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.boost.RestoredBoost
import app.lernet.engine.boost.prepareRestoredBoost
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.DnsBlock
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.compile.SniffRematch
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.ChannelWatch
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveFeed
import app.lernet.engine.live.LiveReplyTracker
import app.lernet.engine.live.LiveReplyWindow
import app.lernet.engine.live.LiveVia
import app.lernet.engine.live.ProxiedReplies
import app.lernet.engine.live.trafficSample
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.HardStopReason
import app.lernet.engine.net.BackupProbe
import app.lernet.engine.net.DialOnlyHopTracer
import app.lernet.engine.net.HopPath
import app.lernet.engine.net.HopStop
import app.lernet.engine.net.HopTracer
import app.lernet.engine.net.ImmediateSuccessDialer
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ProbeTransport
import app.lernet.engine.net.VpnGuard
import app.lernet.engine.policy.AppTrafficRoute
import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.BackupReach
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.policy.BlockingSign
import app.lernet.engine.policy.ByteGrowthGate
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.ConnectionPolicyMachine
import app.lernet.engine.policy.DnsHealthAction
import app.lernet.engine.policy.DnsHealthGate
import app.lernet.engine.policy.DnsHealthPhase
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.FailoverSettings
import app.lernet.engine.policy.FolderMeasurements
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.LivePathCheck
import app.lernet.engine.policy.MachineContext
import app.lernet.engine.policy.MachineState
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.PolicyCommand
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickReading
import app.lernet.engine.policy.ReachRoute
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.RestartLog
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteExitNames
import app.lernet.engine.site.SiteProbeSession
import app.lernet.engine.site.SiteProbeTraffic
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.observedExitName
import app.lernet.engine.site.observedRoute
import app.lernet.routing.CompiledRoute
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleNode
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

class ConnectionController(
    private val engine: BoxEngine,
    private val scope: CoroutineScope,
    private val machine: ConnectionPolicyMachine = ConnectionPolicyMachine(),
    private val hardStopTimeoutMs: Long = HARD_STOP_TIMEOUT_MS,
    private val outboundDialer: OutboundDialer = ImmediateSuccessDialer,
    private val probeTimeoutMs: Int = PROBE_TIMEOUT_MS,
    private val l7UrlTestEnabled: Boolean = DEFAULT_L7_URL_TEST_ENABLED,
    private val tunnelHealthProbe: (suspend (String, LocalProxyAccess?, Long) -> Result<HealthReply>)? = null,
    /** When to check the tunnel: only at start, after a network change, or on unanswered traffic. */
    private val tunnelProbeSchedule: () -> TunnelProbeSchedule = { TunnelProbeSchedule() },
    /** Pause between folder candidates while looking for a live one: sequential, never a burst. */
    private val candidateGapMs: () -> Long = { LinkJudge.candidateGapMs() },
    val liveFeed: LiveFeed = LiveFeed(),
    private val ruleSetDirectory: String = "",
    /** Hop walk only — never Main. Tests inject the test dispatcher. */
    private val pathDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** The platform excludes the VPN itself. Offline is not a reason to rebuild its TUN. */
    private val underlayAvailable: () -> Boolean = { true },
    private val persistSessionIntent: SessionPersistence = SessionPersistence.None,
    /** Background checks of folder backups while connected; null disables them (tests). */
    private val backupProbe: BackupProbe? = null,
    private val backupDelayMs: () -> Long = { BackupRotation.nextDelayMs() },
    /** Configs that died and rest; the app passes a persisted one so the list survives restarts. */
    val penalties: ConfigPenalties = ConfigPenalties(),
    /** LerNET's own new connections per server+SNI ([HandshakeBudget]); shared with «Проверить все». */
    val handshakeBudget: HandshakeBudget = HandshakeBudget(),
    /** Wall clock for persisted readings and penalties. Live connection timers use monotonicMs. */
    private val clock: () -> Long = { System.currentTimeMillis() },
    val boostRuntime: BoostRuntime? = null,
    private val boostForProfile: suspend (String) -> BoostRequest? = { null },
    private val boostEnabled: (String) -> Boolean = { false },
    private val boostNetwork: () -> BoostNetwork? = { null },
    private val siteNetworkRevision: () -> Long? = { null },
    private val siteUnderlay: () -> ConnectionNetworkFacts? = { null },
    private val sitePackageName: String? = null,
    private val boostPauseReason: (BoostPlan) -> String? = { null },
    private val boostLabels: (BoostPlan) -> Map<String, String> = { emptyMap() },
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val mutex = Mutex()

    @Volatile private var engineReady = false

    @Volatile private var startedIntent: Long? = null

    // A user intent can survive many native retries. A callback from the previous core
    // must not claim the new session, publish its counters or retire the replacement.
    private data class NativeStart(val ticket: Long, val epoch: Long)
    private var startSequence = 0L

    @Volatile private var nativeStart: NativeStart? = null
    private fun reserveStart(epoch: Long): NativeStart {
        // A new native core owns both sides of the comparison. Otherwise its first
        // status could replay the last reply from a different profile as proof of health.
        proxiedReplies.newSession()
        liveReplies.clear()
        shownReplies = null
        channel = ChannelHealth.UNKNOWN
        machineState = machineState.copy(proxiedReplies = 0)
        connectionFeedSeen = engine.reportsIndividualConnections
        boostTraffic.beginSession()
        lastConnectionsOut = 0
        liveFeed.beginSession()
        return NativeStart(++startSequence, epoch).also { nativeStart = it }
    }
    private val siteLaunch = AtomicLong()

    @Volatile private var installedLabels: Map<String, String> = emptyMap()

    @Volatile private var pendingBoost: BoostPlan? = null
        set(value) {
            installedLabels = value?.let(boostLabels).orEmpty()
            field = value
        }
    private val boostTraffic = BoostTrafficWindow()
    private var pendingBoostPause: BoostPause? = null
    private var machineState = MachineState.idle()

    /** Separate the authority to change exits from ordinary settings refreshes.
     * Switching off and back on is a new decision even when the folder id is unchanged. */
    private class Policy(val machine: MachineContext, previous: Policy? = null) {
        val folderRevision: Any = previous?.takeIf {
            it.machine.failover == machine.failover && it.machine.group == machine.group
        }?.folderRevision ?: Any()
    }

    private val policies = MutableStateFlow(Policy(machineContext(ReconnectSettings(), FailoverSettings(), null)))
    private val policy: Policy get() = policies.value
    private val context: MachineContext get() = policy.machine

    private inner class BackupWindow(val issued: Policy, val previous: String?) {
        val group = issued.machine.group?.takeIf {
            issued.machine.failover.enabled && previous in it.outboundIds
        }
        val epoch = intentEpoch
        val network = measurements.generation

        fun sameSession() = epoch == intentEpoch &&
            network == measurements.generation &&
            _snapshot.value.activeOutboundId == previous

        fun permitted(now: Policy = policy) = group != null &&
            now.folderRevision === issued.folderRevision &&
            network == measurements.generation &&
            underlayAvailable()

        fun current() = sameSession() && permitted()
    }

    /** Server+SNI of every config this session knows, for the handshake budget. */
    private val outboundKeys = ConcurrentHashMap<String, HandshakeKey>()

    @Volatile private var activeRevision: NormalizedOutbound? = null

    @Volatile private var sourceDigest: String? = null

    @Volatile private var routingDigest: String? = null

    /** Older restart journals do not prove which routes were installed. */
    fun rulesWouldChange(candidate: CompiledRoute): Boolean? =
        routingDigest?.let { it != AppliedRoutes.routing(candidate) }

    /** The core refused the config with standby outbounds once: run without them for this session. */
    @Volatile private var standbyRefused = false
    private var retryJob: Job? = null

    /** Wall clock of the last network appearance/change; null until the first change. */
    @Volatile private var networkChangedAtMs: Long? = null

    /** A long random recheck (all configs unavailable) that is still waiting; cut short when the network returns. */
    private var pendingRecheck: PolicyCommand.ScheduleRetry? = null

    /** Replies through the VPN exit only; direct sites never reset the failure counter. */
    private val proxiedReplies = ProxiedReplies()

    @Volatile private var connectionFeedSeen = false
    private var healthJob: Job? = null
    private var dnsHealthJob: Job? = null
    private val dnsHealth = DnsHealthGate()
    private val byteGrowth = ByteGrowthGate()
    private val rateSampler = RateSampler()
    private var connectTimeoutJob: Job? = null
    private var probeJob: Job? = null
    private var tunnelHealthJob: Job? = null
    private var backupJob: Job? = null
    private val backupRotation = BackupRotation()
    private val measurements = FolderMeasurements()

    fun folderReadings(profiles: List<Profile>): FolderReadings {
        val indexed = profiles.associateBy { it.selectedOutboundId }
        return measurements.read(clock()) { indexed[it]?.selectedOutbound() }
            .copy(resting = penalties.resting(clock())).remap(indexed.mapValues { it.value.id })
    }

    fun beginMeasurement(outbound: NormalizedOutbound) = measurements.begin(outbound.id, outbound)

    private fun measuredPath(ticket: FolderMeasurements.Ticket, latencyMs: Long?) =
        underlayAvailable() && measurements.path(ticket, latencyMs, clock())

    /** A selection id can survive both an automatic restart and a credentials or DNS edit. */
    fun ownsLivePath(origin: SimplePathOrigin, source: String?): Boolean =
        origin.live &&
            engineReady &&
            startedIntent == origin.session.epoch &&
            nativeStart?.ticket == origin.session.attempt &&
            source != null &&
            sourceDigest == source &&
            snapshot.value.pathOrigin(intentEpoch) == origin &&
            measurements.generation == origin.network &&
            underlayAvailable()

    suspend fun recordLivePath(
        origin: SimplePathOrigin,
        source: String?,
        ticket: FolderMeasurements.Ticket,
        latencyMs: Long?,
        current: () -> Boolean,
    ): Boolean = mutex.withLock {
        current() && ownsLivePath(origin, source) && measuredPath(ticket, latencyMs)
    }

    fun measuredServer(ticket: FolderMeasurements.Ticket, latencyMs: Long?) {
        if (underlayAvailable()) measurements.server(ticket, BackupHealth(latencyMs != null, latencyMs, clock(), false))
    }

    /** Called only by the explicit full check. The engine rechecks ownership under its own admission lock. */
    suspend fun diagnose(
        profile: Profile,
        defaults: EngineDefaults,
        healthUrl: String = HealthEndpoint.DEFAULT,
        current: () -> Boolean,
    ): Result<Long>? {
        val outbound = profile.selectedOutbound() ?: return null
        val epoch = intentEpoch
        val network = measurements.generation
        fun allowed() = current() &&
            intentEpoch == epoch &&
            network == measurements.generation &&
            underlayAvailable() &&
            !engineReady &&
            snapshot.value.let {
                it.cleanup == EngineCleanup.NONE && (it.state == ConnectionState.DISCONNECTED || it.state == ConnectionState.FAILED)
            }
        if (!allowed()) return null
        val check = beginMeasurement(outbound)
        val config = runCatching { ConfigAssembler.diagnostic(outbound, profile.dnsJson, profile.dnsPolicy, defaults) }
            .getOrElse { return Result.failure(it) }
        val url = HealthEndpoint.saved(healthUrl)?.url ?: return null
        val result = probeSample { engine.probeIdle(config, url, LinkCheck.TIMEOUT_MS, ::allowed) } ?: return null
        if (!allowed()) return null
        val path = result.map { it.toLong().coerceAtLeast(1L) }
        measuredPath(check, path.getOrNull())
        return path
    }

    fun siteContext(): SiteContext? {
        val current = snapshot.value
        val running = startedIntent ?: return null
        if (!engineReady ||
            running != intentEpoch ||
            current.cleanup != EngineCleanup.NONE ||
            current.state != ConnectionState.CONNECTED ||
            current.waitingForNetwork
        ) {
            return null
        }
        val network = boostNetwork() ?: return null
        val revision = siteNetworkRevision() ?: return null
        val underlay = siteUnderlay()
        if (siteNetworkRevision() != revision) return null
        return SiteContext(siteLaunch.get(), network, revision, underlay)
    }

    fun siteExitNames(profiles: List<Profile>): SiteExitNames? {
        val current = snapshot.value
        val launched = current.runningSinceEpochMs ?: return null
        val id = current.activeProfileId ?: return null
        val mainTag = pendingProxyTag ?: return null
        if (current.state != ConnectionState.CONNECTED || startedIntent != intentEpoch) return null
        val byId = profiles.associateBy(Profile::id)
        val mainName = launchName(id) ?: byId[id]?.name ?: return null
        val boostNames = pendingBoost?.candidates.orEmpty().mapNotNull { candidate ->
            val label = installedLabels[candidate.tag] ?: byId[candidate.profileId]
                ?.takeIf { candidate.matches(it.selectedOutbound()) }?.let(::displayName)
            label?.let { candidate.tag to it }
        }.toMap()
        return SiteExitNames(launched, mainTag, mainName, boostNames)
    }

    suspend fun siteProbeSession(profiles: () -> List<Profile>): SiteProbeSession? = mutex.withLock {
        val current = snapshot.value
        val context = siteContext() ?: return@withLock null
        val config = current.compiledJson ?: return@withLock null
        val tag = pendingProxyTag ?: return@withLock null
        val primaryId = current.activeProfileId ?: return@withLock null
        val plan = pendingBoost?.takeIf { boostEnabled(it.folderId) && boostPauseReason(it) == null }
        val byId = profiles().associateBy(Profile::id)
        val primary = SiteExit(primaryId, launchName(primaryId) ?: byId[primaryId]?.name ?: "Конфиг VPN")
        val labels = plan?.candidates.orEmpty().mapNotNull { candidate ->
            byId[candidate.profileId]?.takeIf { candidate.matches(it.selectedOutbound()) }?.let {
                it.id to (installedLabels[candidate.tag] ?: displayName(it))
            }
        }.toMap()
        val candidates = plan?.candidates.orEmpty().associateBy { it.profileId }
        SiteProbeSession.installed(
            config, current.mode, tag, context, primary, pendingBoost, labels,
            isStillCurrent = { id ->
                siteContext() == context &&
                    (
                        id == primaryId ||
                            plan != null &&
                            boostEnabled(plan.folderId) &&
                            boostPauseReason(plan) == null &&
                            candidates[id]?.matches(profiles().firstOrNull { it.id == id }?.selectedOutbound()) == true
                        )
            }, takeBudget = ::takeBudget, packageName = sitePackageName
        )
    }

    private val pathCheck = LivePathCheck()
    val pathReading = pathCheck.reading
    fun checkPathNow() {
        if (snapshot.value.state == ConnectionState.CONNECTED && underlayAvailable()) pathCheck.request()
    }

    @Volatile private var probeSchedule: TunnelProbeSchedule? = null
        set(value) {
            field = value
            pathCheck.attach(value)
        }

    /** Elapsed time keeps advancing while HTTPS is pending or active checks are unavailable. */
    private val healthClockMs: Long get() = monotonicMs()
    private val blockingDetector = BlockingDetector()
    private var groupProbeJob: Job? = null
    private var failoverSwitchJob: Job? = null
    private var stopJob: Job? = null

    @Volatile private var pendingEndpoint: OutboundEndpoint? = null
    private var pendingOutboundId: String? = null
    private var pendingLogLevel: String = "warn"
    private var pendingDefaults: EngineDefaults = EngineDefaults()

    @Volatile var sessionHealthUrl: String = HealthEndpoint.DEFAULT
        private set

    /** Proxy mode credentials of the current session; a reconnect keeps them. */
    private var pendingUserProxy: LocalProxyAccess? = null

    @Volatile private var backupLibrary: BackupLibrary? = null

    /** Names of profiles this session ran, so «Что пробовали» can name the config that failed first. */
    private val profileNames = ConcurrentHashMap<String, String>()

    @Volatile private var libraryNames: Map<String, String> = emptyMap()

    private fun displayName(profile: Profile) = libraryNames[profile.id] ?: profile.name

    private fun launchName(id: String): String? {
        val installed = pendingBoost?.candidates?.firstOrNull()?.takeIf { it.profileId == id }?.tag?.let(installedLabels::get)
        return installed ?: profileNames[id] ?: libraryNames[id]
    }

    @Volatile private var pendingProxyTag: String? = null
    private var pendingDnsPolicy: DnsPolicy = DnsPolicy.UNDERLAY
    private val userIntentEpoch = AtomicLong(0)
    private val intentLock = Any()
    private var reservedQuick: QuickAttempt? = null

    @Volatile private var runningQuick: QuickAttempt? = null
    val intentEpoch: Long get() = userIntentEpoch.get()
    val boostFolderForSession: String? get() = pendingBoost?.folderId
    fun modeSwitchSource(): SimpleModeOrigin = synchronized(intentLock) {
        snapshot.value.modeSwitchOrigin(intentEpoch)
    }

    fun reserveQuick(member: String, expectedEpoch: Long): QuickAttempt = synchronized(intentLock) {
        QuickAttempt(member).also { attempt ->
            when {
                intentEpoch != expectedEpoch -> attempt.refuse("Состояние сеанса изменилось.")
                reservedQuick?.result?.isActive == true -> attempt.refuse("Уже выполняется переключение.")
                else -> reservedQuick = attempt
            }
        }
    }

    private fun nextIntent(reason: String = "Состояние сеанса изменилось."): Long = synchronized(intentLock) {
        reservedQuick?.refuse(reason)
        reservedQuick = null
        runningQuick = null
        userIntentEpoch.incrementAndGet()
    }

    private fun admitQuick(attempt: QuickAttempt, profileId: String): Long? = synchronized(intentLock) {
        if (reservedQuick !== attempt || !attempt.result.isActive || attempt.member != profileId) {
            attempt.refuse("Состояние сеанса изменилось.")
            return@synchronized null
        }
        userIntentEpoch.incrementAndGet()
    }

    private var pendingRestoreGate: (() -> Boolean)? = null
    private var loggedTunBytes: Boolean = false
    private var dnsOkInWindow: Boolean = false
    private var dnsOkSession: Boolean = false
    private var watchdogMisses: Int = 0
    private var statusTicks: Int = 0
    private var channel: ChannelHealth = ChannelHealth.UNKNOWN

    @Volatile private var hopUp: Boolean = false
    private var sawDeadline: Boolean = false
    private var lastConnectionsOut: Int = 0
    private var pathTraced: Boolean = false
    private val pathGeneration = AtomicInteger(0)
    private var pathJob: Job? = null
    private val pathLock = Any()
    private val liveReplies = LiveReplyTracker()
    private var shownReplies: LiveReplyWindow? = null

    /** Production replaces this with the ICMP walk. Tests keep the single dial target. */
    var pathTracer: HopTracer = DialOnlyHopTracer

    private val _snapshot = MutableStateFlow(machineState.snapshot)
    val snapshot: StateFlow<ConnectionSnapshot> = _snapshot.asStateFlow()
    val sessionTrail = SessionTrail(clock)
    private var recordedExit: Pair<String, SessionTrail.ExitName?>? = null

    val engineAvailable: Boolean get() = engine.isNativeAvailable

    val engineVersion: String get() = engine.engineVersion
    val ruleSetDirectoryPath: String get() = ruleSetDirectory

    init {
        // A fast local start may complete before the dispatcher runs its first queued task.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.events.collect { signal ->
                runCatching {
                    mutex.withLock {
                        val active = nativeStart
                        if (signal.intent == null || active != null && signal.intent == active.ticket && active.epoch == intentEpoch) {
                            onEngineEventLocked(signal.event)
                        }
                    }
                }
                    .onFailure { error ->
                        LerNetLog.e(TAG, "engine event handling failed: ${error.message}", error)
                    }
            }
        }
    }

    fun updateSettings(
        reconnect: ReconnectSettings,
        failoverEnabled: Boolean,
        group: ManualFailoverGroup?,
        displayNames: Map<String, String> = emptyMap(),
    ) {
        val snapshot = group?.copy(outboundIds = group.outboundIds.toList(), labels = group.labels.toMap())
        val next = machineContext(reconnect, FailoverSettings(failoverEnabled, group?.id), snapshot)
        synchronized(intentLock) {
            libraryNames = displayNames
            policies.value = Policy(next, policy)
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
        msSinceNetworkChange = { networkChangedAtMs?.let { healthClockMs - it } ?: Long.MAX_VALUE },
        nowMs = clock,
        penalties = penalties,
        hasTunnelProbe = tunnelHealthProbe != null,
        budgetWaitMs = { id -> outboundKeys[id]?.let { handshakeBudget.waitMs(it, healthClockMs) } ?: 0L },
    )

    /** How long until LerNET may open one more connection to the active server. */
    fun activeBudgetWaitMs(): Long = activeKey()?.let { handshakeBudget.waitMs(it, healthClockMs) } ?: 0L

    /** Takes one new connection to the active server from the budget; false = not now. */
    fun takeActiveBudget(): Boolean = activeKey()?.let { handshakeBudget.tryTake(it, healthClockMs) } ?: true

    /** How long [key]'s budget still forbids one more new connection (a check of another server). */
    fun budgetWaitMs(key: HandshakeKey): Long = handshakeBudget.waitMs(key, healthClockMs)

    /** Takes one new connection to [key]'s server from the budget; false = not now. */
    fun takeBudget(key: HandshakeKey): Boolean = handshakeBudget.tryTake(key, healthClockMs)

    private fun activeKey(): HandshakeKey? = _snapshot.value.activeOutboundId?.let(outboundKeys::get)

    fun setFailoverHandlers(
        resolve: suspend (String) -> Pair<Profile, List<RuleNodeRecord>>?,
        onSelected: suspend (FailoverSelection) -> Unit,
        read: (suspend (List<String>) -> Map<String, Profile>)? = null,
    ) {
        backupLibrary = BackupLibrary(resolve, onSelected, read)
    }

    private fun onEngineEventLocked(event: EngineEvent) {
        when (event) {
            EngineEvent.Started -> {
                siteLaunch.incrementAndGet()
                startedIntent = intentEpoch
                engineReady = true
                dispatchLocked(PolicyEvent.EngineStarted)
                startBoost()
                if (underlayAvailable() && _snapshot.value.state in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) {
                    startOutboundProbe()
                } else if (!underlayAvailable()) {
                    cancelConnectTimeout()
                }
            }
            is EngineEvent.Status -> onStatus(event)
            is EngineEvent.Failed -> {
                // Native reports Failed only after abandoning the service. Unlike a failed
                // health probe, this needs a new start, including when the underlay is offline.
                engineReady = false
                nativeStart = null
                liveFeed.endSession()
                probeJob?.cancel()
                boostTraffic.clear()
                boostRuntime?.detach()
                if (event.cause is ConnectionCause.InvalidConfig || event.cause is ConnectionCause.EngineStartFailed) {
                    markRefusedStandby(machineState.snapshot.compiledJson.orEmpty())
                }
                runningQuick?.refuse(event.cause.titleRu())
                dispatchLocked(PolicyEvent.EngineFailed(event.cause))
            }
            is EngineEvent.LogLine -> {
                LerNetLog.i(TAG, event.line)
                if (SiteProbeTraffic.isLogLine(event.line)) return
                SniffRematch.fromLibboxLine(event.line)?.let { LerNetLog.i(TAG, it) }
                noteBlocking(blockingDetector.onLogLine(healthClockMs, event.line))
                when {
                    event.line.contains("dns query ok") -> markDnsOk(event.line)
                    event.line.contains("dns query fail") -> dnsHealth.onDnsFail()
                    event.line.contains("context deadline exceeded") -> sawDeadline = true
                }
            }
            is EngineEvent.DnsAlive -> markDnsOk("dns path alive answers=${event.answers}")
            EngineEvent.StatusFeedLost -> {
                if (!engineReady) return
                probeSchedule?.let { schedule -> synchronized(schedule) { schedule.onFeedInterrupted() } }
                lastConnectionsOut = 0
                sessionTrail.interruptSample()
                rateSampler.reset()
                byteGrowth.reset()
                resetReplyEvidence()
                _snapshot.update {
                    it.copy(
                        restoringCounters = true, uplinkBps = 0, downlinkBps = 0,
                        channel = channel, liveReplies = null, pipeSilentCount = 0, pipeTunnelCount = 0
                    )
                }
                recordSession()
            }
            EngineEvent.ConnectionFeedLost -> {
                if (!engineReady) return
                connectionFeedSeen = true
                liveFeed.interrupt()
                probeSchedule?.let { schedule -> synchronized(schedule) { schedule.onFeedInterrupted() } }
                boostTraffic.interrupt()
                blockingDetector.interruptFlows()
                liveReplies.clear()
                resetReplyEvidence()
                _snapshot.update { it.copy(channel = channel, liveReplies = null, pipeSilentCount = 0, pipeTunnelCount = 0) }
                recordSession()
            }
            is EngineEvent.Connections -> {
                if (liveFeed.recovering.value && !event.reset) return
                connectionFeedSeen = true
                val primary = pendingProxyTag
                val plan = pendingBoost
                if (plan != null && installedLabels.isEmpty()) installedLabels = boostLabels(plan)
                val name = machineState.snapshot.activeProfileId?.let(::launchName)
                val mainTraffic = ArrayList<LiveConn>(event.rows.size)
                val traffic = event.rows.mapNotNull { row ->
                    if (SiteProbeTraffic.isConnection(row.inbound, row.outbound, row.routeChain)) return@mapNotNull null
                    if (row.usesPrimary(primary)) {
                        val exit = if (installedLabels.isEmpty()) {
                            name
                        } else {
                            observedExitName(installedLabels, row.routeChain + row.outbound, name)
                        }
                        row.copy(via = LiveVia.PROXY, observedExit = exit).also { mainTraffic += it }
                    } else if (installedLabels.isEmpty() ||
                        row.via == LiveVia.DIRECT ||
                        observedRoute(row.routeChain, row.outbound) in setOf(SiteRoute.DIRECT, SiteRoute.BLOCK)
                    ) {
                        row
                    } else {
                        val label = observedExitName(installedLabels, row.routeChain + row.outbound)
                        if (label == null) row else row.copy(via = LiveVia.PROXY, observedExit = label)
                    }
                }
                val baseline = liveFeed.recovering.value || !underlayAvailable()
                val samples = mainTraffic.map { it.trafficSample() }
                if (proxiedReplies.observeSamples(event.reset, samples, baseline)) {
                    probeSchedule?.let { schedule -> synchronized(schedule) { schedule.onPrimaryReply(healthClockMs) } }
                }
                liveFeed.apply(event.reset, traffic)
                if (engineReady &&
                    plan?.automatic != null &&
                    boostEnabled(plan.folderId) &&
                    boostRuntime?.activity?.value?.pauseReason == null &&
                    underlayAvailable()
                ) {
                    val now = clock()
                    val omitted = BoostOmissions(now)
                    boostTraffic.update(
                        traffic.mapNotNull { flow ->
                            BoostTraffic.userHttps(
                                flow.id, flow.domain ?: flow.destHost, flow.destPort, flow.transport,
                                flow.inbound, flow.outbound, flow.createdAt, flow.closedAt, flow.uplink, flow.downlink, omitted
                            )
                        },
                        now, reset = event.reset, excluded = omitted
                    )
                } else {
                    boostTraffic.clear()
                    boostTraffic.update(emptyList(), clock(), reset = event.reset)
                }
                noteTunnelSilence(baseline || _snapshot.value.restoringCounters)
                noteBlocking(
                    blockingDetector.onFlows(
                        healthClockMs,
                        samples,
                        complete = event.reset,
                    ),
                )
            }
        }
    }

    private fun startBoost() {
        pendingBoostPause?.let {
            boostRuntime?.reportPaused(it)
            return
        }
        val plan = pendingBoost ?: run {
            boostRuntime?.retireRoutes()
            return
        }
        val epoch = intentEpoch
        boostRuntime?.attach(
            epoch, plan,
            BoostAccess(
                ownsSession = { intentEpoch == epoch && engineReady },
                enabled = { boostEnabled(plan.folderId) },
                pauseReason = { boostPauseReason(plan) },
                network = boostNetwork,
                probe = { candidate, url ->
                    if (candidate.handshake?.let(::takeBudget) == false) {
                        null
                    } else {
                        engine.probeBoost(candidate.tag, url, 5_000)
                    }
                },
                select = { selector, tag -> engine.selectBoost(selector, tag) },
                traffic = { boostTraffic.sample(clock) },
                networkRevision = { measurements.generation },
            )
        )
    }

    private fun onStatus(event: EngineEvent.Status) {
        if (!loggedTunBytes && (event.uplinkTotal > 0L || event.downlinkTotal > 0L)) {
            loggedTunBytes = true
            LerNetLog.i(
                TAG,
                "tun-in first bytes up=${event.uplinkTotal} down=${event.downlinkTotal} conns=${event.connectionsOut}",
            )
        }
        val rate = rateSampler.sample(
            reportedUpBps = event.uplinkBps,
            reportedDownBps = event.downlinkBps,
            uplinkTotal = event.uplinkTotal,
            downlinkTotal = event.downlinkTotal,
            nowMs = monotonicMs(),
        )
        statusTicks += 1
        lastConnectionsOut = event.connectionsOut
        if (statusTicks % STATUS_LOG_EVERY == 0) {
            LerNetLog.i(
                TAG,
                "status up=${rate.uplinkBps}B/s down=${rate.downlinkBps}B/s " +
                    "upTotal=${event.uplinkTotal} downTotal=${event.downlinkTotal} " +
                    "conns=${event.connectionsOut} dnsOk=$dnsOkInWindow " +
                    "libboxUp=${event.uplinkBps} libboxDown=${event.downlinkBps}",
            )
        }
        probeSchedule?.let { schedule ->
            val replies = if (connectionFeedSeen) proxiedReplies.total else event.downlinkTotal
            val sent = if (connectionFeedSeen) proxiedReplies.uplinkTotal else event.uplinkTotal
            if (!liveFeed.recovering.value) synchronized(schedule) { schedule.onTraffic(healthClockMs, sent, replies) }
        }
        if (shownReplies != null) shownReplies = liveReplies.reading(monotonicMs())
        dispatchLocked(
            PolicyEvent.EngineStatus(
                uplinkBps = rate.uplinkBps,
                downlinkBps = rate.downlinkBps,
                uplinkTotal = event.uplinkTotal,
                downlinkTotal = event.downlinkTotal,
                connectionsOut = event.connectionsOut,
                dnsOk = dnsOkSession,
                proxiedReplies = if (connectionFeedSeen) proxiedReplies.total else null,
            ),
        )
    }

    /** A route-only restart must not undo the active proxy, exclusions, DNS defaults or health target. */
    suspend fun reapplyRoutes(profile: Profile, nodes: List<RuleNodeRecord>, origin: SimplePathOrigin): Boolean {
        val source = AppliedRoutes.source(profile)
        val (session, epoch) = mutex.withLock {
            val current = snapshot.value
            val config = current.compiledJson ?: return false
            if (current.activeProfileId != profile.id || current.activeOutboundId != profile.selectedOutboundId) return false
            // Reserve the intent while both the native callbacks and user decisions are serialized.
            val issued = synchronized(intentLock) {
                if (!ownsLivePath(origin, source)) return false
                nextIntent()
            }
            SimpleSessionConfig(
                profile.id, profile.selectedOutboundId, config, current.mode,
                pendingLogLevel, pendingDefaults, pendingProxyTag, pendingDnsPolicy, healthUrl = sessionHealthUrl,
            ) to issued
        }
        val options = StartOptions(
            session.mode, session.logLevel, session.defaults, LocalListeners.userProxy(session.compiledJson), session.healthUrl,
        )
        SimpleStart(profile, options, PolicyCommand.REASON_START, epoch).run(nodes)
        return intentEpoch == epoch &&
            snapshot.value.let {
                it.activeProfileId == profile.id && it.state != ConnectionState.DISCONNECTED && it.state != ConnectionState.FAILED
            }
    }

    suspend fun connect(
        profile: Profile,
        nodes: List<RuleNodeRecord>,
        mode: RunMode,
        logLevel: String = "warn",
        defaults: EngineDefaults = EngineDefaults(),
        userProxy: LocalProxyAccess? = pendingUserProxy,
        reason: String = PolicyCommand.REASON_START,
        quick: QuickAttempt? = null,
        expectedEpoch: Long? = null,
        healthUrl: String = HealthEndpoint.DEFAULT,
    ) {
        val epoch = synchronized(intentLock) {
            if (expectedEpoch != null && expectedEpoch != intentEpoch) return
            if (quick == null) nextIntent() else admitQuick(quick, profile.id) ?: return
        }
        val options = StartOptions(mode, logLevel, defaults, userProxy, healthUrl)
        SimpleStart(profile, options, reason, epoch, quick).run(nodes)
    }

    private class StartOptions(
        val mode: RunMode,
        val logLevel: String,
        val defaults: EngineDefaults,
        val userProxy: LocalProxyAccess?,
        val healthUrl: String,
    )

    private fun bindRestoreTo(epoch: Long) {
        pendingRestoreGate = { userIntentEpoch.get() == epoch }
    }

    private inner class SimpleStart(
        private val profile: Profile,
        private val options: StartOptions,
        private val reason: String,
        private val epoch: Long,
        private val quick: QuickAttempt? = null,
        private val replacement: BackupStart? = null,
    ) {
        private val mode = options.mode
        private val logLevel = options.logLevel
        private val effectiveLog = if (logLevel == "warn" || logLevel == "error") "info" else logLevel
        private val name = displayName(profile)

        private suspend fun reject(cause: ConnectionCause) = mutex.withLock {
            if (intentEpoch == epoch) {
                quick?.refuse(cause.labelRu())
                if (replacement != null) replacement.reject() else dispatchLocked(PolicyEvent.EngineFailed(cause))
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
            HandshakeKey.fromOutboundJson(outbound.singBoxJson)?.let { outboundKeys[outbound.id] = it }
            val assembled = assembleConfig(outbound, compiled) ?: return
            val config = SimpleSessionConfig(
                profile.id, outbound.id, assembled.json, mode, logLevel, options.defaults, assembled.proxyTag, profile.dnsPolicy,
                assembled.boost, assembled.boostPause, endpoint.url, AppliedRoutes.source(profile), AppliedRoutes.routing(compiled),
            )
            stageSession(config, outbound, assembled)
        }

        private suspend fun assembleConfig(outbound: NormalizedOutbound, compiled: CompiledRoute): AssembledConfig? {
            val standby = standbyCandidates(outbound.id)
            val assembled = try {
                // Both variants use the same credentials for LerNET's own requests.
                val appProxy = LocalProxyAccess.random(ConfigAssembler.APP_PROXY_PORT)
                fun assemble(boost: BoostRequest?, backups: List<NormalizedOutbound>) = ConfigAssembler.assemble(
                    outbound,
                    compiled,
                    mode,
                    logLevel = effectiveLog,
                    dnsJson = profile.dnsJson,
                    dnsPolicy = profile.dnsPolicy,
                    ruleSetDirectory = ruleSetDirectory,
                    defaults = options.defaults,
                    userProxy = options.userProxy,
                    appProxy = appProxy,
                    standby = backups,
                    boost = boost,
                )
                val proposed = assemble(boostForProfile(profile.id), standby)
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
            if (!mutex.withLock { stillRequested() }) return
            var entered = false
            try {
                persistSessionIntent.prepare(config) { commit ->
                    entered = true
                    mutex.withLock {
                        val accepted = publishLaunch(commit, outbound) ?: return@withLock
                        bindRestoreTo(accepted)
                        activate(config, outbound, assembled)
                    }
                }
            } catch (error: Exception) {
                if (entered) throw error
                currentCoroutineContext().ensureActive()
                mutex.withLock { storageFailed(error) }
            }
        }

        private fun activate(config: SimpleSessionConfig, outbound: NormalizedOutbound, assembled: AssembledConfig) {
            val target = OutboundEndpoint.parse(outbound.singBoxJson)
                ?: OutboundEndpoint.fromAssembled(assembled.json, assembled.proxyTag)
            profileNames[profile.id] = name
            installSession(config, target, assembled.userProxy, outbound)
            runningQuick = quick
            assembled.notes.forEach { LerNetLog.i(TAG, it) }
            assembled.boostNote?.let { LerNetLog.i(TAG, it) }
            CrashTrail.mark("controller.connect profile=${profile.id} mode=$mode l7Gate=$l7UrlTestEnabled")
            if (assembled.boost == null) LerNetLog.i(TAG, "assembled config mode=$mode outbounds=${assembled.standbyTags.size + 1}")
            LerNetLog.i(TAG, "L7 probe tcp=${pendingEndpoint?.label() ?: "missing"} log=$effectiveLog")
            dispatchLocked(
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
            if (intentEpoch != epoch) return false
            if (replacement == null || replacement.current()) return true
            replacement.reject(withdrawn = true)
            return false
        }

        private fun storageFailed(error: Exception) {
            LerNetLog.e(TAG, "Session intent write failed (${error.javaClass.simpleName})")
            if (intentEpoch == epoch) {
                if (replacement != null) {
                    replacement.storageFailed(profile)
                } else {
                    val cause = ConnectionCause.InvalidConfig(listOf("Не удалось сохранить намерение запуска VPN"))
                    quick?.refuse(cause.labelRu())
                    dispatchLocked(PolicyEvent.EngineFailed(cause))
                }
            }
        }

        /** The controller is serialised. Stop can still revoke this intent at the publication boundary. */
        private suspend fun publishLaunch(commit: SessionCommit, outbound: NormalizedOutbound): Long? {
            if (!stillRequested()) return null
            val previous = replacement?.let { activeRecord(it.previous) }
            var published = false
            val written = try {
                commit.apply { publish ->
                    synchronized(intentLock) {
                        val allowed = intentEpoch == epoch &&
                            (replacement == null || replacement.current() && reserveBackupStart(outbound))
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
            val accepted = synchronized(intentLock) {
                when {
                    !written || intentEpoch != epoch -> null
                    replacement == null -> epoch
                    else -> replacement.admit()
                }
            }
            if (accepted == null && previous != null) {
                if (published) undoReplacement(previous)
                replacement.reject(withdrawn = true)
            }
            return accepted
        }
    }

    private fun reserveBackupStart(outbound: NormalizedOutbound): Boolean =
        outboundKeys[outbound.id]?.let { handshakeBudget.tryTake(it, healthClockMs) } ?: true

    private fun activeRecord(outbound: String): SimpleSessionConfig {
        // The machine has nominated the next outbound. The loaded profile and JSON are still the original.
        val current = machineState.snapshot
        return SimpleSessionConfig(
            requireNotNull(current.activeProfileId), outbound, requireNotNull(current.compiledJson), current.mode,
            pendingLogLevel, pendingDefaults, pendingProxyTag, pendingDnsPolicy,
            pendingBoost, pendingBoostPause, sessionHealthUrl, sourceDigest, routingDigest,
        )
    }

    private suspend fun undoReplacement(previous: SimpleSessionConfig) {
        if (optionalBackup("intent rollback") { persistSessionIntent.write(previous, SessionPublication.Always) } == true) return
        // If storage failed, do not let an unapproved session restart from the journal.
        optionalBackup("intent clear") { persistSessionIntent.write(null, SessionPublication.Always) }
    }

    private fun installSession(
        config: SimpleSessionConfig,
        endpoint: OutboundEndpoint?,
        proxy: LocalProxyAccess?,
        current: NormalizedOutbound?,
    ) {
        pendingEndpoint = endpoint
        pendingOutboundId = config.outboundId
        pendingLogLevel = config.logLevel
        pendingDefaults = config.defaults
        sessionHealthUrl = config.healthUrl
        pendingUserProxy = proxy
        pendingProxyTag = config.proxyTag
        pendingDnsPolicy = config.dnsPolicy
        pendingBoost = config.boost
        pendingBoostPause = config.boostPause
        activeRevision = current
        sourceDigest = config.sourceDigest
        routingDigest = config.routingDigest
        standbyRefused = false
        resetConnectMarkersLocked()
    }

    /** Folder backups the running core carries, so a backup is checked by a real request through it. */
    private suspend fun standbyCandidates(activeOutboundId: String): List<NormalizedOutbound> {
        val window = BackupWindow(policy, activeOutboundId)
        val group = window.group ?: return emptyList()
        val library = backupLibrary ?: return emptyList()
        val candidates = library.candidates(group.outboundIds)
        if (window.issued.folderRevision !== policy.folderRevision) return emptyList()
        val order = recentReadings(group.outboundIds, candidates).order(group.connection, group.outboundIds, activeOutboundId, clock())
        val selected = mutableListOf<NormalizedOutbound>()
        for (id in order) {
            if (selected.size == ConfigAssembler.MAX_STANDBY) break
            val outbound = candidates.profile(id)?.selectedOutbound()?.takeIf { it.id == id } ?: continue
            if (!ConfigAssembler.canStandBy(outbound)) continue
            HandshakeKey.fromOutboundJson(outbound.singBoxJson)?.let { outboundKeys[id] = it }
            selected += outbound.copy(id = id)
        }
        return selected
    }

    suspend fun disconnect() {
        nextIntent("Сеанс остановлен.")
        mutex.withLock {
            clearSessionIntentAndDispatch(PolicyEvent.UserDisconnect)
        }
    }

    /** A delayed UI confirmation must not revoke another session's quick choice or pending restore. */
    suspend fun disconnectIfCurrent(
        expected: SimpleModeOrigin,
        onAccepted: () -> Unit = {},
    ): Boolean = mutex.withLock {
        synchronized(intentLock) {
            if (expected.state != ConnectionState.CONNECTED ||
                expected.cleanup != EngineCleanup.NONE ||
                expected != modeSwitchSource()
            ) {
                return@withLock false
            }
            nextIntent("Сеанс остановлен.")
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
        val epoch = nextIntent()
        pendingRestoreGate = { userIntentEpoch.get() == epoch && stillDesired() }
        installSession(
            config.copy(compiledJson = restored.json, healthUrl = endpoint.url, boost = restored.plan, boostPause = restored.pause),
            config.proxyTag?.let { OutboundEndpoint.fromAssembled(config.compiledJson, it) },
            LocalListeners.userProxy(config.compiledJson), null,
        )
        config.proxyTag?.let { keyFromAssembled(config.compiledJson, it) }?.let { outboundKeys[config.outboundId] = it }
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
        val epoch = synchronized(intentLock) {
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
            nextIntent()
        }
        val point = if (current.state == ConnectionState.CONNECTED &&
            current.compiledJson != null &&
            current.activeProfileId != null &&
            current.activeOutboundId != null
        ) {
            SimpleModeRestorePoint(
                current.activeProfileId, current.activeOutboundId, current.mode, current.compiledJson, epoch,
                pendingEndpoint, pendingLogLevel, pendingDefaults, pendingProxyTag, pendingDnsPolicy,
                pendingBoost, pendingBoostPause, sessionHealthUrl, sourceDigest, routingDigest, activeRevision,
            )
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
        var restorationEpoch: Long? = null
        var restored = false
        try {
            restored = withTimeout(timeoutMs) {
                // A queued old Stop must finish before a restored engine can be started.
                stopJob?.join()
                val accepted = mutex.withLock {
                    if (!stillDesired() ||
                        userIntentEpoch.get() != point.controllerEpoch ||
                        machineState.snapshot.state != ConnectionState.DISCONNECTED
                    ) {
                        return@withLock false
                    }
                    val restoredConfig = restoreBoost(point.compiledJson, point.boost, point.boostPause)
                    if (!stillDesired() || userIntentEpoch.get() != point.controllerEpoch) return@withLock false
                    val epoch = nextIntent()
                    restorationEpoch = epoch
                    pendingRestoreGate = { userIntentEpoch.get() == epoch && stillDesired() }
                    val config = SimpleSessionConfig(
                        point.profileId, point.outboundId, restoredConfig.json, point.mode, point.logLevel, point.defaults,
                        point.proxyTag, point.dnsPolicy, restoredConfig.plan, restoredConfig.pause, point.healthUrl,
                        point.sourceDigest, point.routingDigest,
                    )
                    installSession(config, point.endpoint, LocalListeners.userProxy(point.compiledJson), point.activeRevision)
                    dispatchLocked(
                        PolicyEvent.StartRequested(
                            point.profileId, point.outboundId, point.mode, restoredConfig.json, reason = REASON_RESUME,
                        ),
                    )
                    true
                }
                if (!accepted) return@withTimeout false
                while (stillDesired() && userIntentEpoch.get() == restorationEpoch) {
                    val current = snapshot.value
                    if (current.state == ConnectionState.CONNECTED) {
                        val same =
                            current.activeProfileId == point.profileId &&
                                current.activeOutboundId == point.outboundId &&
                                current.mode == point.mode
                        if (!same) return@withTimeout false
                        val healthy = engine.probeOutbound(point.proxyTag ?: "proxy", point.healthUrl, ACTIVE_PROBE_TIMEOUT_MS).isSuccess
                        return@withTimeout healthy && stillDesired() && userIntentEpoch.get() == restorationEpoch
                    }
                    if (current.state == ConnectionState.FAILED || current.state == ConnectionState.DISCONNECTED) return@withTimeout false
                    delay(25)
                }
                false
            }
            return restored
        } catch (_: TimeoutCancellationException) {
            return false
        } finally {
            if (!restored && restorationEpoch != null) {
                withContext(NonCancellable) {
                    mutex.withLock {
                        if (userIntentEpoch.get() == restorationEpoch) {
                            nextIntent()
                            dispatchLocked(PolicyEvent.UserDisconnect)
                        }
                    }
                }
            }
        }
    }

    private suspend fun restoreBoost(json: String, plan: BoostPlan?, pause: BoostPause?): RestoredBoost =
        if (plan?.automatic == null) {
            prepareRestoredBoost(json, plan, pause)
        } else {
            withContext(Dispatchers.IO) { prepareRestoredBoost(json, plan, pause) }
        }

    suspend fun onPermissionDenied(expectedEpoch: Long? = null) {
        val epoch = synchronized(intentLock) {
            if (expectedEpoch != null && expectedEpoch != intentEpoch) return
            nextIntent()
        }
        mutex.withLock {
            if (intentEpoch == epoch) clearSessionIntentAndDispatch(PolicyEvent.PermissionDenied)
        }
    }

    /** A disk error must never prevent the user's Stop or permission revocation. */
    private suspend fun clearSessionIntentAndDispatch(event: PolicyEvent) {
        try {
            persistSessionIntent.write(null, SessionPublication.Always)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            LerNetLog.e(TAG, "Session intent clear failed (${error.javaClass.simpleName})")
        } finally {
            dispatchLocked(event)
        }
    }

    suspend fun onEngineSignal(cause: ConnectionCause) {
        dispatch(PolicyEvent.EngineFailed(cause))
    }

    /** Dismiss exactly the transition the person saw. A later switch can have identical display names. */
    suspend fun dismissBanner(expected: FailoverBanner) = mutex.withLock {
        val current = machineState.snapshot
        if (current.banner !== expected) return@withLock
        machineState = machineState.copy(snapshot = current.copy(banner = null))
        _snapshot.update { if (it.banner === expected) it.copy(banner = null) else it }
    }

    suspend fun onWatchdogMiss() {
        dispatch(PolicyEvent.WatchdogMiss)
    }

    suspend fun onProbeResult(aliveOutboundIds: Set<String>) {
        dispatch(PolicyEvent.ProbeCompleted(aliveOutboundIds))
    }

    private suspend fun dispatch(event: PolicyEvent) {
        mutex.withLock { dispatchLocked(event) }
    }

    suspend fun onUnderlayLost() = mutex.withLock {
        if (underlayAvailable()) return@withLock
        measurements.clear()
        boostTraffic.clear()
        groupProbeJob?.cancel()
        backupJob?.cancel()
        tunnelHealthJob?.cancel()
        probeJob?.cancel()
        healthJob?.cancel()
        dnsHealthJob?.cancel()
        if (engineReady) cancelConnectTimeout()
        dnsHealth.resetPhaseForReload()
        dnsOkInWindow = false
        dnsOkSession = false
        probeSchedule = null
        hopUp = false
        resetReplyEvidence()
        channel = ChannelHealth.UNKNOWN
        sawDeadline = false
        dropInFlightPath(HopIssue.NETWORK_CHANGED)
        _snapshot.update { current ->
            current.copy(
                networkGeneration = measurements.generation, serverTcpMs = null, tunnelLatencyMs = null, tunnelHttpStatus = null,
                reserveNotBeforeMs = null,
                channel = channel, liveReplies = null, pipeSilentCount = 0, pipeTunnelCount = 0,
                tunnelMeasuredAt = null,
                waitingForNetwork =
                current.state in setOf(ConnectionState.CONNECTED, ConnectionState.CONNECTING, ConnectionState.RECONNECTING),
            )
        }
        updateAppTraffic(networkChanged = true)
        publishReading()
    }

    suspend fun onUnderlayRestored() {
        if (!underlayAvailable()) return
        networkChangedAtMs = healthClockMs
        // A new network may let resting configs through: they may be tried once more (the level stays).
        if (penalties.onNetworkChanged(clock())) LerNetLog.i(TAG, "network changed: resting configs may be tried again")
        // Rounds without an answer counted on the old network say nothing about this one.
        mutex.withLock {
            groupProbeJob?.cancel()
            val interrupted = machineState.checking && machineState.snapshot.state == ConnectionState.RECONNECTING
            measurements.clear()
            boostTraffic.clear()
            // Consume any delta from the old network before the first status on the new path.
            machineState = machineState.copy(proxiedReplies = proxiedReplies.total)
            dnsOkInWindow = false
            dnsOkSession = false
            sawDeadline = false
            rateSampler.reset()
            sessionTrail.interruptSample(networkChanged = true)
            byteGrowth.reset()
            dispatchLocked(PolicyEvent.NetworkChanged)
            if (interrupted && !engineReady) {
                machineState.snapshot.activeOutboundId?.let {
                    execute(PolicyCommand.ScheduleRetry(it, UNDERLAY_RETURN_RETRY_MS, 0, PolicyCommand.REASON_RECHECK))
                }
            }
        }
        // Bytes that stalled while the network was gone say nothing about filters.
        blockingDetector.reset()
        // Results from the previous network say nothing about this one.
        backupRotation.reset()
        if (_snapshot.value.state == ConnectionState.RECONNECTING && retryJob?.isActive == true) {
            // The configs looked unavailable while the phone itself had no network: do not sit
            // out the long random recheck, try again right after the network is back.
            mutex.withLock {
                val waiting = pendingRecheck ?: return@withLock
                if (retryJob?.isActive == true) execute(waiting.copy(delayMs = UNDERLAY_RETURN_RETRY_MS))
            }
        }
        if (!engineReady) return
        val current = _snapshot.value.state
        if (current == ConnectionState.CONNECTED) {
            armTrafficWatch()
            armDnsHealth()
            armTunnelHealth()
        } else if (current in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING) && retryJob?.isActive != true) {
            startOutboundProbe()
            armConnectTimeout()
        }
    }

    /** Snapshot collectors can skip a stop immediately followed by another launch.
     * Publish at the state transition under the controller mutex, including transitions without bytes. */
    private fun recordSession(state: ConnectionSnapshot = snapshot.value, totals: PolicyEvent.EngineStatus? = null) {
        val label = recordedExit?.takeIf { it.first == state.activeProfileId }?.second
        sessionTrail.record(
            state.vpnStatus, state.activeProfileId, nativeStart?.ticket,
            totals?.uplinkTotal, totals?.downlinkTotal, label,
        )
    }

    private fun publishReading(totals: PolicyEvent.EngineStatus? = null) {
        val state = _snapshot.value
        recordSession(state, totals)
        runningQuick?.observe(QuickReading(state.activeProfileId, state.vpnStatus, state.cause?.titleRu()))
    }

    private fun dispatchLocked(
        event: PolicyEvent,
        verifiedBackup: Profile? = null,
        issued: Policy = policy,
        reservedStart: Boolean = false,
    ) {
        val networkFailure = event == PolicyEvent.WatchdogMiss ||
            event == PolicyEvent.DnsHealthTimeout ||
            event == PolicyEvent.ConnectTimeout ||
            event is PolicyEvent.EngineFailed &&
            event.cause.isRetryable()
        if (networkFailure &&
            !underlayAvailable() &&
            (engineReady || event !is PolicyEvent.EngineFailed)
        ) {
            LerNetLog.w(TAG, "Нет исходной сети: сохраняем VPN/TUN и ждём восстановления")
            if (!_snapshot.value.waitingForNetwork) _snapshot.update { it.copy(waitingForNetwork = true) }
            publishReading()
            return
        }
        // A generic start exception while offline can be retried once the underlay returns.
        // Invalid configuration and permission failures keep their terminal classification.
        val effective = if (!underlayAvailable() && event is PolicyEvent.EngineFailed && event.cause is ConnectionCause.EngineStartFailed) {
            PolicyEvent.EngineFailed(ConnectionCause.DialFailure(event.cause.detail))
        } else {
            event
        }
        val (next, commands) = machine.reduce(machineState, issued.machine, effective)
        if (effective is PolicyEvent.ProbeCompleted) {
            val switch = commands.filterIsInstance<PolicyCommand.StartEngine>().singleOrNull()
            val previous = pendingOutboundId
            if (switch != null && previous != null && previous != switch.outboundId) {
                BackupStart(next, switch, previous, issued).prepare(verifiedBackup)
                return
            }
        }
        if (!next.checking || commands.any { it is PolicyCommand.ProbeGroup }) pendingBackup = null
        val repeatCleanup = effective == PolicyEvent.UserDisconnect &&
            _snapshot.value.cleanup == EngineCleanup.UNCONFIRMED &&
            commands.none { it is PolicyCommand.StopEngine }
        val verifiedByTraffic = effective is PolicyEvent.EngineStatus &&
            effective.proxiedReplies != null &&
            effective.proxiedReplies > machineState.proxiedReplies &&
            next.snapshot.reachability == TunnelReachability.VERIFIED
        if (effective == PolicyEvent.TunnelVerified ||
            effective == PolicyEvent.NetworkChanged ||
            next.snapshot.state == ConnectionState.DISCONNECTED ||
            next.snapshot.state == ConnectionState.FAILED
        ) {
            resetReplyEvidence()
            channel = ChannelHealth.UNKNOWN
        }
        if (machineState.checking && !next.checking && effective !is PolicyEvent.ProbeCompleted) groupProbeJob?.cancel()
        machineState = next
        if (effective is PolicyEvent.StartRequested) {
            recordedExit = effective.profileId to SessionTrail.ExitName.of(launchName(effective.profileId))
        } else if (next.snapshot.state == ConnectionState.DISCONNECTED) {
            recordedExit = null
        }
        if (effective == PolicyEvent.NetworkChanged) {
            hopUp = false
            dropInFlightPath(HopIssue.NETWORK_CHANGED)
        }
        _snapshot.update { hops ->
            val retainMeasurement = effective != PolicyEvent.NetworkChanged &&
                next.snapshot.state == ConnectionState.CONNECTED &&
                next.snapshot.activeOutboundId == hops.activeOutboundId &&
                next.snapshot.reachability == TunnelReachability.VERIFIED
            val restoringCounters = hops.restoringCounters &&
                engineReady &&
                effective !is PolicyEvent.EngineStatus &&
                commands.none { it is PolicyCommand.StopEngine || it is PolicyCommand.StartEngine }
            next.snapshot.copy(
                restoringCounters = restoringCounters,
                counterGeneration = nativeStart?.ticket.takeIf { engineReady && next.snapshot.state == ConnectionState.CONNECTED },
                uplinkBps = if (restoringCounters) 0 else next.snapshot.uplinkBps,
                downlinkBps = if (restoringCounters) 0 else next.snapshot.downlinkBps,
                runningSinceEpochMs = if (next.snapshot.state == ConnectionState.CONNECTED) {
                    hops.runningSinceEpochMs?.takeIf {
                        hops.state == ConnectionState.CONNECTED && next.snapshot.activeProfileId == hops.activeProfileId
                    } ?: clock()
                } else {
                    null
                },
                cleanup = if (commands.any { it is PolicyCommand.StopEngine } || repeatCleanup) EngineCleanup.STOPPING else hops.cleanup,
                waitingForNetwork = next.snapshot.state in setOf(
                    ConnectionState.CONNECTED, ConnectionState.CONNECTING, ConnectionState.RECONNECTING,
                ) &&
                    !underlayAvailable(),
                // Cleared only by real evidence that traffic flows again, or by the user's stop: an engine
                // restart on the same dead config is not a recovery.
                tried = hops.tried.takeIf {
                    next.snapshot.state != ConnectionState.DISCONNECTED &&
                        effective != PolicyEvent.TunnelVerified &&
                        !verifiedByTraffic &&
                        effective != PolicyEvent.NetworkChanged &&
                        next.snapshot.activeProfileId == hops.activeProfileId
                },
                networkGeneration = measurements.generation,
                reserveNotBeforeMs = hops.reserveNotBeforeMs.takeIf {
                    next.checking && commands.none { command -> command is PolicyCommand.ProbeGroup }
                },
                tunnelMeasuredAt = hops.tunnelMeasuredAt.takeIf { retainMeasurement },
                tunnelLatencyMs = hops.tunnelLatencyMs.takeIf { retainMeasurement },
                tunnelHttpStatus = hops.tunnelHttpStatus.takeIf { retainMeasurement },
                serverTcpMs = if (effective != PolicyEvent.NetworkChanged &&
                    next.snapshot.activeProfileId == hops.activeProfileId &&
                    next.snapshot.state != ConnectionState.DISCONNECTED &&
                    next.snapshot.state != ConnectionState.FAILED
                ) {
                    hops.serverTcpMs
                } else {
                    null
                },
                channel = channel,
                sessionHost = if (next.snapshot.state in setOf(
                        ConnectionState.CONNECTING, ConnectionState.CONNECTED,
                        ConnectionState.RECONNECTING
                    )
                ) {
                    hops.sessionHost
                } else {
                    ""
                },
                hopIssue = hops.hopIssue,
                hopFinishedAt = hops.hopFinishedAt,
                hops = hops.hops,
                hopHost = hops.hopHost,
                hopTimedOut = hops.hopTimedOut,
                hopChecked = hops.hopChecked,
                hopRunning = hops.hopRunning,
                pipeSilentCount = shownReplies?.unanswered ?: 0,
                pipeTunnelCount = shownReplies?.active ?: 0,
                liveReplies = shownReplies,
            )
        }
        if (effective is PolicyEvent.EngineFailed && next.snapshot.state == ConnectionState.FAILED) {
            runningQuick?.refuse(effective.cause.labelRu())
        }
        publishReading(effective as? PolicyEvent.EngineStatus)
        // LerNET's own requests follow the connection: through VPN, refused, or direct when off.
        updateAppTraffic(networkChanged = effective == PolicyEvent.NetworkChanged)
        commands.forEach { execute(it, issued, reservedStart) }
        if (repeatCleanup) execute(PolicyCommand.StopEngine(ConnectionCause.UserDisconnected))
    }

    private fun updateAppTraffic(networkChanged: Boolean = false) {
        val snapshot = _snapshot.value
        AppTraffic.set(
            if (snapshot.cleanup == EngineCleanup.NONE && !snapshot.waitingForNetwork) {
                AppTrafficRoute.of(snapshot.state, snapshot.compiledJson)
            } else {
                AppTraffic.Route.Closed
            },
            networkChanged = networkChanged,
        )
    }

    /** A probe can spend a slot while recovery is asleep. Reserve once at admission,
     * rechecking the native owner and the physical network after every suspension. */
    private suspend fun awaitAutomaticSlot(start: NativeStart, gate: (() -> Boolean)?): Boolean {
        while (true) {
            val pause = mutex.withLock {
                if (nativeStart != start ||
                    userIntentEpoch.get() != start.epoch ||
                    _snapshot.value.cleanup != EngineCleanup.NONE ||
                    gate?.invoke() == false
                ) {
                    return false
                }
                if (!underlayAvailable()) return@withLock 1_000L
                val key = activeKey() ?: return true
                val now = healthClockMs
                if (handshakeBudget.tryTake(key, now)) return true
                val remaining = handshakeBudget.waitMs(key, now).coerceAtLeast(1L)
                val dueAt = clock() + remaining
                machineState = machineState.copy(snapshot = machineState.snapshot.copy(nextCheckAtMs = dueAt))
                _snapshot.update { it.copy(nextCheckAtMs = dueAt) }
                runningQuick?.deferred(remaining)
                remaining
            }
            delay(pause)
        }
    }

    private var pendingBackup: BackupStart? = null

    /**
     * A probe nominates a candidate. The original intent, native callbacks and counters stay
     * live while the rules are being read and the configuration and journal are prepared.
     * Only the final admission publishes the new outbound and its success banner.
     */
    private inner class BackupStart(
        private val proposal: MachineState,
        private val command: PolicyCommand.StartEngine,
        val previous: String,
        issued: Policy,
    ) {
        private val window = BackupWindow(issued, previous)
        private val original = machineState.snapshot
        private val library = backupLibrary
        private var admittedEpoch: Long? = null

        private fun ownsReview() = pendingBackup === this && machineState.checking && window.sameSession()

        fun current() = ownsReview() && window.permitted()

        fun prepare(verified: Profile?) {
            pendingBackup = this
            failoverSwitchJob?.cancel()
            failoverSwitchJob = scope.launch {
                val target = if (window.permitted() && command.outboundId in window.group?.outboundIds.orEmpty()) {
                    library?.target(command.outboundId, verified)
                } else {
                    null
                }
                mutex.withLock {
                    ensureActive()
                    if (!ownsReview()) return@launch
                    if (target == null || original.activeProfileId == null || !window.permitted()) {
                        reject()
                        return@launch
                    }
                }
                val (profile, nodes) = requireNotNull(target)
                val options = StartOptions(original.mode, pendingLogLevel, pendingDefaults, pendingUserProxy, sessionHealthUrl)
                SimpleStart(profile, options, command.reason, window.epoch, replacement = this@BackupStart).run(nodes)
                admittedEpoch?.let { saveSelection(profile, it) }
            }
        }

        /** Under mutex and intentLock after a successful durable write. */
        fun admit(): Long? {
            if (!current()) return null
            pendingBackup = null
            machineState = proposal
            return nextIntent().also { admittedEpoch = it }
        }

        fun reject(withdrawn: Boolean = !window.permitted()) {
            if (!ownsReview()) return
            pendingBackup = null
            if (withdrawn) {
                dispatchLocked(PolicyEvent.ProbeCompleted(emptySet(), withdrawn = true))
            } else {
                // A genuinely unusable target rests. The transient proposal is never shown.
                machineState = proposal
                engineReady = false
                dispatchLocked(PolicyEvent.SwitchFailed(previous))
            }
        }

        fun storageFailed(profile: Profile) {
            if (!current()) {
                reject(withdrawn = true)
                return
            }
            reject(withdrawn = true)
            val group = window.group ?: return
            val attempt = FailoverAttempt(
                displayName(profile), "Выход ответил, но не удалось сохранить смену. Проверьте свободное место.",
                clock(), profile.id,
            )
            val retry = snapshot.value.nextCheckAtMs?.let { (it - clock()).coerceAtLeast(0L) }?.let(RecheckJitter::label)
            _snapshot.update {
                it.copy(tried = FailoverReport.merge(it.tried, group.name, listOf(attempt), retry, group.id))
            }
            publishReading()
        }

        private suspend fun saveSelection(profile: Profile, epoch: Long) {
            val change = FailoverSelection(
                requireNotNull(original.activeProfileId), profile.id, window.group?.takeIf { it.selectedAsFolder }?.id, original.mode,
            ) {
                val current = snapshot.value
                intentEpoch == epoch &&
                    current.activeProfileId == profile.id &&
                    current.activeOutboundId == command.outboundId &&
                    current.state != ConnectionState.DISCONNECTED &&
                    current.state != ConnectionState.FAILED
            }
            if (change.stillCurrent() && optionalBackup("selection save") { requireNotNull(library).onSelected(change) } == null) {
                markBackupWriteFailure(change)
            }
        }
    }

    private suspend fun markBackupWriteFailure(change: FailoverSelection) = mutex.withLock {
        if (!change.stillCurrent()) return@withLock
        val current = machineState.snapshot
        val previous = current.banner ?: return@withLock
        val notice = previous.copy(selectionWriteFailed = true)
        machineState = machineState.copy(snapshot = current.copy(banner = notice))
        _snapshot.update { if (it.banner === previous) it.copy(banner = notice) else it }
    }

    private fun execute(
        command: PolicyCommand,
        issued: Policy = policy,
        reservedStart: Boolean = false,
    ) {
        LerNetLog.i(TAG, linkDecision(command))
        when (command) {
            is PolicyCommand.StartEngine -> {
                engineReady = false
                nativeStart = null
                probeJob?.cancel()
                boostTraffic.clear()
                boostRuntime?.detach()
                val json = launchConfigJson()
                val mode = machineState.snapshot.mode
                // The path check sends packets past the VPN: it runs only by the user's button (refreshHop/previewHop).
                CrashTrail.mark("controller StartEngine mode=$mode jsonBytes=${json.length}")
                LerNetLog.i(TAG, RestartLog.line(command.reason, machineState.snapshot.attempt, 0L, "outbound=${command.outboundId}"))
                val restoreGate = pendingRestoreGate
                val previousStop = stopJob
                val epoch = userIntentEpoch.get()
                val start = reserveStart(epoch)
                scope.launch {
                    previousStop?.join()
                    if (nativeStart != start ||
                        _snapshot.value.cleanup != EngineCleanup.NONE ||
                        userIntentEpoch.get() != epoch ||
                        restoreGate?.invoke() == false
                    ) {
                        return@launch
                    }
                    if (_snapshot.value.state !in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) return@launch
                    if (!reservedStart) activeKey()?.let { handshakeBudget.record(it, healthClockMs) }
                    armConnectTimeout()
                    runCatching { engine.start(json, mode, start.ticket) }
                        .onFailure { error -> onStartFailed(error, json, "controller.engine.start", start) }
                }
            }
            is PolicyCommand.StopEngine -> {
                engineReady = false
                nativeStart = null
                liveFeed.endSession()
                probeSchedule = null
                boostTraffic.clear()
                boostRuntime?.detach()
                retryJob?.cancel()
                healthJob?.cancel()
                dnsHealthJob?.cancel()
                connectTimeoutJob?.cancel()
                probeJob?.cancel()
                tunnelHealthJob?.cancel()
                backupJob?.cancel()
                groupProbeJob?.cancel()
                failoverSwitchJob?.cancel()
                dropInFlightPath()
                CrashTrail.mark(HardStopReason.crumb(command.reason))
                LerNetLog.i(TAG, HardStopReason.crumb(command.reason))
                if (stopJob?.isActive == true) {
                    return
                }
                val stoppedEpoch = intentEpoch
                stopJob = scope.launch {
                    val cleanup = hardStopEngine()
                    mutex.withLock {
                        stopJob = null
                        if (cleanup == EngineCleanup.NONE && stoppedEpoch == intentEpoch) boostRuntime?.retireRoutes()
                        _snapshot.update { it.copy(cleanup = cleanup) }
                        publishReading()
                        updateAppTraffic()
                    }
                }
            }
            is PolicyCommand.ScheduleRetry -> {
                nativeStart = null
                probeSchedule = null
                probeJob?.cancel()
                boostTraffic.clear()
                boostRuntime?.detach()
                dropInFlightPath()
                retryJob?.cancel()
                healthJob?.cancel()
                tunnelHealthJob?.cancel()
                backupJob?.cancel()
                dnsHealthJob?.cancel()
                connectTimeoutJob?.cancel()
                groupProbeJob?.cancel()
                failoverSwitchJob?.cancel()
                val restoreGate = pendingRestoreGate
                val epoch = userIntentEpoch.get()
                pendingRecheck = command.takeIf { it.delayMs >= RecheckJitter.MIN_MS }
                val start = reserveStart(epoch)
                LerNetLog.i(TAG, RestartLog.line(command.reason, command.attempt, command.delayMs, "outbound=${command.outboundId}"))
                if (pendingRecheck != null) {
                    LerNetLog.i(TAG, "Конфиг недоступен: перепроверка через ${RecheckJitter.label(command.delayMs)}")
                }
                retryJob = scope.launch {
                    delay(command.delayMs)
                    pendingRecheck = null
                    if (!awaitAutomaticSlot(start, restoreGate)) return@launch
                    engineReady = false
                    armConnectTimeout()
                    loggedTunBytes = false
                    dnsOkInWindow = false
                    dnsOkSession = false
                    dnsHealth.resetPhaseForReload()
                    byteGrowth.reset()
                    rateSampler.reset()
                    watchdogMisses = 0
                    val json = launchConfigJson()
                    val mode = machineState.snapshot.mode
                    CrashTrail.mark("controller ScheduleRetry mode=$mode jsonBytes=${json.length}")
                    runCatching { engine.start(json, mode, start.ticket) }
                        .onFailure { error -> onStartFailed(error, json, "controller.engine.retry", start) }
                }
            }
            PolicyCommand.RequestCheck -> probeSchedule?.let { schedule ->
                synchronized(schedule) { schedule.onHint(healthClockMs) }
            }
            is PolicyCommand.HoldCheck -> {
                LerNetLog.i(TAG, "hold: core and live connections kept, next look in ${command.delayMs}ms")
                probeSchedule?.let { schedule -> synchronized(schedule) { schedule.planHold(healthClockMs, command.delayMs) } }
            }
            is PolicyCommand.ProbeGroup -> startGroupCheck(command, issued)
            is PolicyCommand.ShowBanner -> Unit
        }
    }

    private fun startGroupCheck(command: PolicyCommand.ProbeGroup, issued: Policy) {
        connectTimeoutJob?.cancel()
        groupProbeJob?.cancel()
        val window = BackupWindow(issued, _snapshot.value.activeOutboundId)
        groupProbeJob = scope.launch { GroupCheck(window).run(command) }
    }

    private inner class GroupCheck(private val window: BackupWindow) {
        private val checked = mutableSetOf<String>()
        private val attempts = mutableListOf<FailoverAttempt>()
        private var winner: Profile? = null

        suspend fun run(command: PolicyCommand.ProbeGroup) {
            val library = backupLibrary
            val group = window.group
            if (library != null && group != null && window.current()) {
                rememberFailure()
                val candidates = library.candidates(group.outboundIds)
                if (window.current()) {
                    val observed = recentReadings(group.outboundIds, candidates)
                    val ordered = observed.order(group.connection, command.outboundIds, window.previous, clock())
                    for (id in ordered) {
                        if (!window.current() || checkOne(id, group, candidates)) break
                    }
                }
            }
            winner?.selectedOutboundId?.let { awaitSwitchBudget(it) }
            mutex.withLock { finish() }
        }

        /** Keep the current profile, service and durable selection while a verified spare waits.
         * A reply from the primary, a new network or a new selection cancels this job. */
        private suspend fun awaitSwitchBudget(id: String) {
            val key = outboundKeys[id] ?: return
            while (window.current()) {
                val now = healthClockMs
                val wait = handshakeBudget.waitMs(key, now)
                if (wait == 0L) return
                mutex.withLock {
                    if (!window.current() || !machineState.checking) return
                    val dueAt = clock() + wait
                    machineState = machineState.copy(snapshot = machineState.snapshot.copy(nextCheckAtMs = dueAt))
                    _snapshot.update { it.copy(nextCheckAtMs = dueAt, reserveNotBeforeMs = now + wait) }
                    publishReading()
                }
                withTimeoutOrNull(wait) {
                    policies.first { it.folderRevision !== window.issued.folderRevision }
                }
            }
        }

        private fun rememberFailure() {
            val failed = _snapshot.value
            val name = failed.activeProfileId?.let(::launchName) ?: return
            attempts += FailoverAttempt(
                name, failedReason(failed.cause ?: ConnectionCause.TunnelHealthFailed("")), clock(), failed.activeProfileId,
            )
        }

        private suspend fun checkOne(id: String, group: ManualFailoverGroup, candidates: FolderCandidates): Boolean {
            val profile = candidates.profile(id) ?: return false
            val outbound = profile.selectedOutbound()?.takeIf { it.id == id } ?: return false
            val name = group.labels[id] ?: displayName(profile)
            val tag = installedTag(profile, outbound)
            if (engineReady && tag == null) {
                if (attempts.size < 10) {
                    attempts += FailoverAttempt(name, "нет проверяемого выхода в этом сеансе", clock(), profile.id)
                }
                return false
            }
            if (checked.isNotEmpty()) delay(candidateGapMs())
            val ticket = beginMeasurement(outbound)
            val result = checkCandidate(profile, outbound, tag, window::current) ?: return false
            currentCoroutineContext().ensureActive()
            if (!window.current()) return true
            measuredPath(ticket, result.getOrNull())
            checked += id
            profileNames[profile.id] = name
            if (result.isSuccess) {
                winner = profile
            } else {
                attempts += FailoverAttempt(name, candidateFailure(result.exceptionOrNull()), clock(), profile.id)
            }
            return winner != null
        }

        private fun finish() {
            if (!window.sameSession() || !machineState.checking) return
            val latest = policy
            val withdrawn = !window.permitted(latest)
            val chosen = winner?.takeUnless { withdrawn }
            val replies = chosen?.selectedOutboundId?.let(::setOf).orEmpty()
            dispatchLocked(PolicyEvent.ProbeCompleted(replies, checked, withdrawn), chosen, latest)
            if (chosen == null && !withdrawn && attempts.isNotEmpty()) window.group?.let(::report)
        }

        private fun report(group: ManualFailoverGroup) {
            val wait = _snapshot.value.nextCheckAtMs?.let { (it - clock()).coerceAtLeast(0L) }?.let(RecheckJitter::label)
            _snapshot.update {
                it.copy(tried = FailoverReport.merge(it.tried, group.name, attempts, wait, group.id))
            }
            recordSession()
        }
    }

    private suspend fun hardStopEngine(): EngineCleanup {
        val finished = withTimeoutOrNull(hardStopTimeoutMs) {
            runCatching { engine.stop() }
        }
        if (finished?.isSuccess == true) return EngineCleanup.NONE
        val error = finished?.exceptionOrNull()
        LerNetLog.e(
            TAG,
            if (finished == null) {
                "engine.stop timed out after ${hardStopTimeoutMs}ms, aborting"
            } else {
                "engine.stop failed: ${error?.javaClass?.simpleName}"
            },
            error
        )
        return try {
            engine.abort()
            EngineCleanup.NONE
        } catch (failure: Exception) {
            LerNetLog.e(TAG, "engine.abort failed: ${failure.javaClass.simpleName}", failure)
            CrashTrail.recordFailure("controller.engine.abort", failure)
            EngineCleanup.UNCONFIRMED
        }
    }

    /** Re-resolve measured exits so editing a member invalidates its old rank. */
    private suspend fun recentReadings(ids: List<String>, candidates: FolderCandidates): FolderReadings {
        val revisions = measurements.observedIds().intersect(ids.toSet()).associateWith { id ->
            candidates.profile(id)?.selectedOutbound()
        }
        return measurements.read(clock(), revisions::get)
    }

    private fun installedTag(profile: Profile, outbound: NormalizedOutbound): String? {
        if (!engineReady) return null
        pendingBoost?.candidates?.drop(1)?.firstOrNull {
            it.profileId == profile.id && it.matches(outbound)
        }?.let { return it.tag }
        if (standbyRefused) return null
        return ConfigAssembler.installedStandby(snapshot.value.compiledJson ?: return null, outbound, pendingDefaults)
    }

    /** TCP reachability never qualifies a replacement. A skipped probe leaves the member's rating alone. */
    private suspend fun checkCandidate(
        profile: Profile,
        outbound: NormalizedOutbound,
        tag: String?,
        current: () -> Boolean,
    ): Result<Long>? {
        fun allowed() = current() && underlayAvailable() && (engineReady == (tag != null))
        if (!allowed()) return null
        val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson)?.also { outboundKeys[outbound.id] = it }
        if (key != null) {
            val wait = handshakeBudget.waitMs(key, healthClockMs)
            if (wait > CANDIDATE_BUDGET_WAIT_MS) return null
            if (wait > 0L) delay(wait)
            if (!allowed() || !handshakeBudget.tryTake(key, healthClockMs)) return null
        }
        return probeSample {
            val result = if (tag != null) {
                engine.probeOutbound(tag, sessionHealthUrl, CANDIDATE_CHECK_TIMEOUT_MS)
            } else {
                val config = runCatching {
                    ConfigAssembler.diagnostic(outbound, profile.dnsJson, profile.dnsPolicy, pendingDefaults)
                }.getOrNull() ?: return null
                engine.probeIdle(config, sessionHealthUrl, CANDIDATE_CHECK_TIMEOUT_MS, ::allowed) ?: return null
            }
            result.takeIf { allowed() }?.map { it.toLong().coerceAtLeast(1L) }
        }
    }

    private fun candidateFailure(error: Throwable?): String = when (error) {
        is SocketTimeoutException -> "нет ответа · время истекло"
        is UnknownHostException -> "адрес сервера не найден"
        is ConnectException -> "сервер отклонил соединение"
        else -> "сервер не отвечает"
    }

    private fun markRefusedStandby(json: String) {
        if (!standbyRefused && ConfigAssembler.hasStandby(json)) {
            // A backup the core cannot load must never cost the running config: drop the extras.
            standbyRefused = true
            LerNetLog.w(TAG, "core refused the config with standby backups; next start without them")
        }
    }

    private suspend fun onStartFailed(error: Throwable, json: String, crumb: String, start: NativeStart) = mutex.withLock {
        currentCoroutineContext().ensureActive()
        if (userIntentEpoch.get() != start.epoch || nativeStart != start) return@withLock
        nativeStart = null
        engineReady = false
        LerNetLog.e(TAG, "engine.start failed: ${error.message}", error)
        CrashTrail.recordFailure(crumb, error)
        markRefusedStandby(json)
        val cause = ConnectionCause.EngineStartFailed(error.message ?: "unknown")
        runningQuick?.refuse(cause.titleRu())
        dispatchLocked(PolicyEvent.EngineFailed(cause))
    }

    private fun keyFromAssembled(json: String, tag: String): HandshakeKey? = runCatching {
        Json.parseToJsonElement(json).let { root ->
            (root as JsonObject)["outbounds"]
        }.let { it as? JsonArray }
            ?.firstOrNull { (it as? JsonObject)?.get("tag")?.toString()?.trim('"') == tag }
            ?.let { HandshakeKey.fromOutbound(it as JsonObject) }
    }.getOrNull()

    private suspend fun dispatchForIntent(epoch: Long, event: PolicyEvent) = mutex.withLock {
        if (intentEpoch == epoch) dispatchLocked(event)
    }

    private suspend fun outboundReady(epoch: Long, network: Long) = mutex.withLock {
        if (intentEpoch != epoch || network != measurements.generation || !underlayAvailable() || !engineReady) return@withLock
        dispatchLocked(PolicyEvent.OutboundReady)
        cancelConnectTimeout()
        armTrafficWatch()
        armDnsHealth()
        armTunnelHealth()
    }

    private fun armConnectTimeout() {
        val epoch = intentEpoch
        connectTimeoutJob?.cancel()
        val timeoutMs = context.reconnect.connectTimeoutMs
        connectTimeoutJob = scope.launch {
            delay(timeoutMs)
            val snap = _snapshot.value
            if (snap.state == ConnectionState.CONNECTING || snap.state == ConnectionState.RECONNECTING) {
                dispatchForIntent(epoch, PolicyEvent.ConnectTimeout)
            }
        }
    }

    private fun cancelConnectTimeout() {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
    }

    private fun startOutboundProbe() {
        val epoch = intentEpoch
        val network = measurements.generation
        fun current() = intentEpoch == epoch && network == measurements.generation && underlayAvailable() && engineReady
        probeJob?.cancel()
        val tag = pendingProxyTag.orEmpty().ifBlank { "proxy" }
        val target = pendingEndpoint
        val healthUrl = sessionHealthUrl
        probeJob = scope.launch {
            CrashTrail.mark("probe after EngineStarted l7Gate=$l7UrlTestEnabled")
            if (target != null && target.transport != ProbeTransport.UNVERIFIABLE) {
                val kind = target.transport
                CrashTrail.mark("before $kind probe ${target.label()}")
                val startedAt = System.nanoTime()
                val dial = runCatching { outboundDialer.dial(target, probeTimeoutMs) }.getOrElse { Result.failure(it) }
                ensureActive()
                mutex.withLock {
                    if (!current()) return@launch
                    if (dial.isSuccess && kind == ProbeTransport.TCP) {
                        val ms = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
                        _snapshot.update { it.copy(serverTcpMs = ms) }
                    }
                    CrashTrail.mark("after $kind probe ok=${dial.isSuccess}")
                    channel = ChannelWatch.afterProbe(hopUp, dial.isSuccess)
                    hopUp = dial.isSuccess
                    if (dial.isFailure) {
                        val detail = dial.exceptionOrNull()?.message ?: "$kind probe failed"
                        LerNetLog.e(TAG, "$kind probe ${target.label()} failed: $detail")
                        val cause = if (VpnGuard.isRevokeMessage(detail)) {
                            ConnectionCause.ServiceRevoked
                        } else {
                            ConnectionCause.OutboundUnreachable("$kind ${target.label()}: $detail")
                        }
                        dispatchLocked(PolicyEvent.EngineFailed(cause))
                        return@launch
                    }
                    LerNetLog.i(TAG, "$kind probe ${target.label()} ok")
                    if (kind == ProbeTransport.TCP) completePathIfDialOk()
                }
            } else {
                CrashTrail.mark("endpoint probe skipped: no independently verifiable transport")
            }
            val snapBefore = _snapshot.value
            if (snapBefore.state != ConnectionState.CONNECTING && snapBefore.state != ConnectionState.RECONNECTING) {
                return@launch
            }
            if (!l7UrlTestEnabled) {
                CrashTrail.mark("initial URLTest disabled; awaiting tunnel evidence")
                LerNetLog.i(TAG, "Core ready. Waiting for replies through the configured path")
                outboundReady(epoch, network)
                return@launch
            }
            CrashTrail.mark("L7 URLTestOutbound")
            val l7 = runCatching { engine.probeOutbound(tag, healthUrl, probeTimeoutMs) }
                .getOrElse { Result.failure(it) }
            ensureActive()
            if (!current()) return@launch
            val snap = _snapshot.value
            if (snap.state != ConnectionState.CONNECTING && snap.state != ConnectionState.RECONNECTING) {
                return@launch
            }
            if (l7.isSuccess) {
                LerNetLog.i(TAG, "L7 probe ok delayMs=${l7.getOrNull()}")
                outboundReady(epoch, network)
            } else {
                val detail = l7.exceptionOrNull()?.message ?: "L7 probe failed"
                LerNetLog.e(TAG, "L7 probe failed: $detail")
                dispatchForIntent(
                    epoch,
                    PolicyEvent.EngineFailed(
                        ConnectionCause.OutboundUnreachable("L7: $detail"),
                    ),
                )
            }
        }
    }

    /**
     * Tunnel check inside the tunnel, only when there is a reason ([TunnelProbeSchedule]): at
     * start, after a network change, or when our traffic stays unanswered. No fixed beat and no
     * retry burst; the probe reuses an open keep-alive connection (see the app's probe).
     */
    /**
     * While connected, check one folder backup at a time at a random 45 s – 5 min pace, also on
     * mobile data. Dials that backup directly (outside the live tunnel): a CONNECT through the
     * active path would say nothing about it. Uses the *candidate*'s handshake budget, never the
     * active tunnel's. Failover then tries verified backups first.
     */
    private fun armBackupWatch() {
        backupJob?.cancel()
        val probe = backupProbe ?: return
        backupJob = scope.launch {
            while (true) {
                delay(backupDelayMs())
                checkNextBackup(probe)
            }
        }
    }

    private suspend fun checkNextBackup(probe: BackupProbe) {
        val snap = _snapshot.value
        if (snap.state != ConnectionState.CONNECTED) return
        val window = BackupWindow(policy, snap.activeOutboundId)
        val group = window.group ?: return
        val id = backupRotation.next(group.outboundIds, window.previous) ?: return
        val profile = backupLibrary?.candidates(listOf(id))?.profile(id) ?: return
        sampleBackup(probe, profile, window)
    }

    private suspend fun sampleBackup(probe: BackupProbe, profile: Profile, window: BackupWindow) {
        val outbound = profile.selectedOutbound() ?: return
        val endpoint = OutboundEndpoint.parse(outbound.singBoxJson) ?: return
        if (!window.current() || endpoint.transport != ProbeTransport.TCP) return
        val check = beginMeasurement(outbound)
        val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access
        val route = BackupReach.route(tunnelUp = access != null, tcp = true, userAsked = false)
        // Do not spend a connection slot on a skipped or withdrawn check.
        val allowed = when (route) {
            ReachRoute.SKIP -> false
            ReachRoute.TUNNEL -> takeActiveBudget()
            ReachRoute.DIRECT -> {
                val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson)
                key == null || handshakeBudget.tryTake(key, healthClockMs)
            }
        }
        if (allowed && window.current()) {
            val result = optionalBackup("background dial") {
                probe.check(endpoint, if (route == ReachRoute.TUNNEL) access else null, userAsked = false)
            }
            if (result != null && window.current()) {
                measurements.server(check, BackupHealth(result.ok, result.latencyMs, clock(), result.throughTunnel))
                LerNetLog.i(TAG, "backup check ${endpoint.label()} ok=${result.ok} tunnel=${result.throughTunnel}")
            }
        }
    }

    private fun armTunnelHealth() {
        tunnelHealthJob?.cancel()
        armBackupWatch()
        val probe = tunnelHealthProbe ?: run {
            probeSchedule = null
            return
        }
        val profileId = _snapshot.value.activeProfileId
        val outboundId = _snapshot.value.activeOutboundId
        val healthUrl = sessionHealthUrl
        val proxy = LocalListeners.appProxy(_snapshot.value.compiledJson)
        val schedule = tunnelProbeSchedule()
        schedule.onStart(healthClockMs)
        probeSchedule = schedule
        tunnelHealthJob = scope.launch {
            while (true) {
                delay(HEALTH_TICK_MS)
                val before = _snapshot.value
                if (before.state != ConnectionState.CONNECTED ||
                    before.activeProfileId != profileId ||
                    before.activeOutboundId != outboundId
                ) {
                    return@launch
                }
                if (!underlayAvailable()) continue
                val reason = dueWithinBudget(schedule) ?: continue
                val checkedNetwork = measurements.generation
                val ticket = activeRevision?.let(::beginMeasurement)
                val result = probeSample { probe(healthUrl, proxy, checkedNetwork) }
                mutex.withLock {
                    val after = _snapshot.value
                    if (after.state != ConnectionState.CONNECTED ||
                        probeSchedule !== schedule ||
                        after.activeProfileId != profileId ||
                        after.activeOutboundId != outboundId
                    ) {
                        return@launch
                    }
                    if (checkedNetwork != measurements.generation || !underlayAvailable()) return@withLock
                    if (result == null) {
                        val wait = schedule.interruptedPauseMs()
                        runningQuick?.deferred(wait)
                        pathCheck.deferred(schedule, reason, healthClockMs, wait)
                        return@withLock
                    }
                    val verdict = synchronized(schedule) { schedule.onResult(healthClockMs, result.isSuccess) }
                    val reply = result.getOrNull()
                    pathCheck.complete(schedule, clock(), reply?.latencyMs, httpStatus = reply?.httpStatus)
                    when (verdict) {
                        TunnelProbeSchedule.Verdict.HEALTHY -> {
                            ticket?.let { measuredPath(it, reply?.latencyMs) }
                            LerNetLog.i(TAG, "tunnel check ok reason=$reason status=${reply?.httpStatus ?: "unknown"}")
                            dispatchLocked(PolicyEvent.TunnelVerified)
                            _snapshot.update {
                                it.copy(
                                    tunnelLatencyMs = reply?.latencyMs?.coerceAtLeast(1L), tunnelMeasuredAt = clock(),
                                    tunnelHttpStatus = reply?.httpStatus,
                                )
                            }
                        }
                        TunnelProbeSchedule.Verdict.TRAFFIC -> {
                            // Expose the unsuccessful measurement independently. Never replace a live cassette for it.
                            LerNetLog.i(TAG, "HTTPS target missed but user traffic received primary replies")
                            if (after.reachability != TunnelReachability.VERIFIED) {
                                dispatchLocked(PolicyEvent.TunnelVerified)
                            }
                        }
                        TunnelProbeSchedule.Verdict.CONFIRM -> {
                            val detail = result.exceptionOrNull()?.message?.take(160) ?: "HTTPS probe failed"
                            LerNetLog.w(TAG, "tunnel check failed (1/2) reason=$reason: $detail")
                            dispatchLocked(PolicyEvent.TunnelCheckMissed)
                        }
                        TunnelProbeSchedule.Verdict.FAILED -> {
                            ticket?.let { measuredPath(it, null) }
                            val detail = result.exceptionOrNull()?.message?.take(160) ?: "HTTPS probe failed"
                            LerNetLog.w(TAG, "tunnel check failed (2/2) reason=$reason: $detail")
                            // The core keeps running: the machine looks for a checked replacement or holds.
                            dispatchLocked(PolicyEvent.EngineFailed(ConnectionCause.TunnelHealthFailed(detail)))
                        }
                    }
                }
            }
        }
    }

    /**
     * The reason of a tunnel check that is due now and fits the handshake budget (a check opens a
     * connection through the active server); a due check over budget is deferred until it fits.
     */
    private fun dueWithinBudget(schedule: TunnelProbeSchedule): TunnelProbeSchedule.Reason? {
        val reason = pathCheck.takeDue(schedule, healthClockMs) ?: return null
        if (takeActiveBudget()) return reason
        val wait = activeBudgetWaitMs().coerceAtLeast(HEALTH_TICK_MS)
        LerNetLog.i(TAG, "tunnel check reason=$reason deferred ${wait}ms: handshake budget")
        runningQuick?.deferred(wait)
        pathCheck.deferred(schedule, reason, healthClockMs, wait)
        return null
    }

    private fun noteBlocking(sign: BlockingSign?) {
        sign ?: return
        val state = _snapshot.value.state
        if (state != ConnectionState.CONNECTED &&
            state != ConnectionState.CONNECTING &&
            state != ConnectionState.RECONNECTING
        ) {
            return
        }
        LerNetLog.w(TAG, "blocking suspected: $sign")
        dispatchLocked(PolicyEvent.EngineFailed(ConnectionCause.BlockingSuspected(sign)))
    }

    private fun markDnsOk(detail: String) {
        dnsOkInWindow = true
        dnsOkSession = true
        dnsHealth.onDnsOk()
        LerNetLog.i(TAG, detail)
        dispatchLocked(PolicyEvent.DnsPathOk)
    }

    private fun launchConfigJson(): String {
        val compiled = machineState.snapshot.compiledJson.orEmpty()
        return if (standbyRefused) ConfigAssembler.withoutStandby(compiled) else compiled
    }

    private fun armDnsHealth() {
        dnsHealthJob?.cancel()
        dnsHealthJob = scope.launch {
            while (true) {
                delay(dnsHealth.deadlineMs)
                if (_snapshot.value.state != ConnectionState.CONNECTED) {
                    return@launch
                }
                val phase = dnsHealth.phase
                val held = dnsHealth.onDeadline() == DnsHealthAction.Hold
                // Never a restart. Only real DNS failures after a working start ask for a tunnel check;
                // no DNS at all (idle phone, screen off) proves nothing.
                if (!held && phase == DnsHealthPhase.RecoveringFromFail) {
                    CrashTrail.mark("dns health hint phase=$phase")
                    LerNetLog.w(TAG, "dns health: dns failed and no dns query ok for ${dnsHealth.deadlineMs}ms: asking for a tunnel check")
                    dispatch(PolicyEvent.DnsHealthTimeout)
                }
            }
        }
    }

    private fun armTrafficWatch() {
        healthJob?.cancel()
        healthJob = scope.launch {
            while (true) {
                val timeoutMs = context.reconnect.watchdogWindowMs(watchdogMisses)
                delay(timeoutMs)
                val snap = _snapshot.value
                if (snap.state != ConnectionState.CONNECTED) {
                    return@launch
                }
                if (!settleQuietWindow(timeoutMs)) return@launch
            }
        }
    }

    private fun resetConnectMarkersLocked() {
        engineReady = false
        groupProbeJob?.cancel()
        connectTimeoutJob?.cancel()
        probeJob?.cancel()
        healthJob?.cancel()
        dnsHealthJob?.cancel()
        tunnelHealthJob?.cancel()
        probeSchedule = null
        blockingDetector.reset()
        loggedTunBytes = false
        dnsOkInWindow = false
        dnsOkSession = false
        dnsHealth.resetForConnect()
        byteGrowth.reset()
        rateSampler.reset()
        watchdogMisses = 0
        statusTicks = 0
        channel = ChannelHealth.UNKNOWN
        liveReplies.clear()
        shownReplies = null
        dropInFlightPath()
        _snapshot.update {
            it.copy(
                serverTcpMs = null,
                tunnelLatencyMs = null,
                tunnelMeasuredAt = null,
                tunnelHttpStatus = null,
                channel = channel,
                pipeSilentCount = 0,
                liveReplies = null,
                pipeTunnelCount = 0,
                sessionHost = pendingEndpoint?.host.orEmpty(),
                hopHost = "",
                hopIssue = null,
                hopFinishedAt = null,
                hopTimedOut = false,
                hopChecked = false,
                hopRunning = false,
                hops = emptyList(),
            )
        }
        hopUp = false
        sawDeadline = false
        lastConnectionsOut = 0
    }

    private suspend fun settleQuietWindow(timeoutMs: Long): Boolean = mutex.withLock {
        val snap = _snapshot.value
        if (!engineReady || snap.state != ConnectionState.CONNECTED) return@withLock false
        // Missing telemetry, an offline device and an idle handset warrant no network traffic.
        if (snap.restoringCounters || liveFeed.recovering.value || !underlayAvailable()) return@withLock true
        val grew = byteGrowth.observed(
            uplinkBps = snap.uplinkBps,
            downlinkBps = snap.downlinkBps,
            uplinkTotal = snap.uplinkTotal,
            downlinkTotal = snap.downlinkTotal,
        )
        val deadline = sawDeadline
        sawDeadline = false
        val dnsOk = dnsOkInWindow
        dnsOkInWindow = false
        if (grew) {
            watchdogMisses = 0
            return@withLock true
        }
        val delayed = liveReplies.reading(monotonicMs()).delayed
        val pending = deadline || if (connectionFeedSeen) delayed > 0 else lastConnectionsOut > 0
        if (!pending) {
            watchdogMisses = 0
            return@withLock true
        }
        // Use the budgeted tunnel check. A separate direct socket here would neither prove the
        // tunnel works nor respect its cooldown, and a late answer could belong to another path.
        watchdogMisses += 1
        LerNetLog.w(TAG, "watchdog: no growth for ${timeoutMs}ms, late=$delayed deadline=$deadline dnsOk=$dnsOk")
        if (!dnsOk || probeSchedule != null) dispatchLocked(PolicyEvent.WatchdogMiss)
        true
    }

    /** Manual refresh of the Connect path. Not a per-row diagnostics traceroute. */
    fun refreshHop() {
        scheduleTrace()
    }

    /** Inspect the selected server without starting a VPN session. */
    fun previewHop(endpoint: OutboundEndpoint) {
        scheduleTrace(targetOverride = endpoint)
    }

    fun cancelHop() {
        synchronized(pathLock) {
            if (_snapshot.value.hopRunning) dropInFlightPath()
        }
    }

    private fun dropInFlightPath(issue: HopIssue = HopIssue.CANCELLED) = synchronized(pathLock) {
        pathGeneration.incrementAndGet()
        pathJob?.cancel()
        pathJob = null
        pathTraced = false
        _snapshot.update {
            when {
                it.hopRunning -> it.copy(hopRunning = false, hopIssue = issue, hopFinishedAt = clock())
                it.hopChecked && issue == HopIssue.NETWORK_CHANGED -> it.copy(hopIssue = issue)
                else -> it
            }
        }
    }

    /** Always publish the requested host before a very fast Cancel can run. */
    private fun scheduleTrace(targetOverride: OutboundEndpoint? = null): Unit = synchronized(pathLock) {
        val target = targetOverride ?: pendingEndpoint ?: return
        val live = targetOverride == null
        pathTraced = live
        val generation = pathGeneration.incrementAndGet()
        pathJob?.cancel()
        rememberHops(emptyList(), running = true, host = target.host)
        pathJob = scope.launch(pathDispatcher) {
            try {
                val stops = pathTracer.traceLive(target, dialOk = { live && hopUp && target.transport == ProbeTransport.TCP }) { partial ->
                    synchronized(pathLock) {
                        if (generation == pathGeneration.get()) rememberHops(partial, running = true, host = target.host)
                    }
                }
                synchronized(pathLock) {
                    if (generation == pathGeneration.get()) {
                        val issue = when {
                            stops.lastOrNull()?.unreachable == true -> HopIssue.UNREACHABLE
                            stops.isEmpty() -> HopIssue.UNAVAILABLE
                            else -> null
                        }
                        rememberHops(stops, running = false, host = target.host, issue = issue)
                        completePathIfDialOk()
                    }
                }
            } catch (failure: Exception) {
                synchronized(pathLock) {
                    if (generation == pathGeneration.get()) {
                        pathTraced = false
                        val issue = when (failure) {
                            is CancellationException -> HopIssue.CANCELLED
                            is UnknownHostException -> HopIssue.RESOLUTION_FAILED
                            else -> HopIssue.UNAVAILABLE
                        }
                        rememberHops(_snapshot.value.hops, running = false, host = target.host, issue = issue)
                    }
                }
                if (failure is CancellationException) throw failure
            }
        }
    }

    /** An independent TCP result may arrive after the last router or a timeout. Keep the trace timestamp. */
    private fun completePathIfDialOk(): Unit = synchronized(pathLock) {
        val shown = _snapshot.value
        if (!pathTraced || !hopUp || shown.hopRunning || shown.hopIssue != null) return
        val host = pendingEndpoint?.takeIf { it.transport == ProbeTransport.TCP }?.host ?: return
        if (!host.equals(shown.hopHost, ignoreCase = true) || !HopPath.needsTcpDestination(shown.hops)) return
        val destination = HopStop(address = host.removeSurrounding("[", "]"), country = null, timedOut = false, synthetic = true)
        _snapshot.update { if (it.hops === shown.hops) it.copy(hops = it.hops + destination) else it }
    }

    private fun rememberHops(stops: List<HopStop>, running: Boolean, host: String, issue: HopIssue? = null) {
        val finished = if (running) null else clock()
        _snapshot.update {
            it.copy(
                hops = stops,
                hopChecked = true,
                hopTimedOut = stops.any { stop -> stop.timedOut },
                hopRunning = running,
                hopHost = host,
                hopIssue = issue,
                hopFinishedAt = finished,
            )
        }
    }

    private fun LiveConn.usesPrimary(tag: String?): Boolean {
        if (LocalListeners.isAppTraffic(inbound)) return false
        if (via == LiveVia.DIRECT || outbound.startsWith(LiveVia.STANDBY_TAG_PREFIX) && outbound != tag) return false
        if (tag.isNullOrBlank()) return via == LiveVia.PROXY
        if (outbound != tag && tag !in routeChain) return false
        return when (observedRoute(routeChain, outbound)) {
            SiteRoute.DIRECT, SiteRoute.BLOCK -> false
            else -> true
        }
    }

    private fun resetReplyEvidence() {
        liveReplies.rebase()
        shownReplies = null
        if (isSilence(channel)) channel = if (hopUp) ChannelHealth.HOP_UP else ChannelHealth.UNKNOWN
    }

    private fun noteTunnelSilence(baseline: Boolean) {
        // A callback is only a delta. A direct download, an empty reset or NEW+CLOSED in one
        // callback must not erase a sibling, leave a phantom wait, or count one stream twice.
        val open = liveFeed.rows.value.filter { it.usesPrimary(pendingProxyTag) }
        val reading = liveReplies.observe(open, monotonicMs(), baseline)
        shownReplies = reading
        channel = when {
            reading.unanswered == 0 && !isSilence(channel) -> channel
            reading.unanswered == 0 -> if (hopUp) ChannelHealth.HOP_UP else ChannelHealth.UNKNOWN
            reading.unanswered == reading.active -> ChannelHealth.TUNNEL_DEAD
            else -> ChannelHealth.PIPE_SILENT
        }
        _snapshot.update {
            it.copy(
                channel = channel, liveReplies = reading,
                pipeSilentCount = reading.unanswered, pipeTunnelCount = reading.active,
            )
        }
        recordSession()
    }

    private fun linkDecision(command: PolicyCommand): String {
        val (outcome, code, attempt) = when (command) {
            is PolicyCommand.StartEngine -> Triple("start", command.reason, null)
            is PolicyCommand.StopEngine -> Triple("stop", command.reason.javaClass.simpleName, null)
            is PolicyCommand.ScheduleRetry -> Triple("retry", command.reason, command.attempt.toString())
            PolicyCommand.RequestCheck -> Triple("check", null, null)
            is PolicyCommand.HoldCheck -> Triple("hold", null, null)
            is PolicyCommand.ProbeGroup -> Triple("probe", null, null)
            is PolicyCommand.ShowBanner -> Triple("banner", null, null)
        }
        return DiagnosticJournal.wire(
            DiagEvent.LINK_DECISION, DiagKind.EDGE,
            "outcome" to outcome, "code" to code, "attempt" to attempt,
        )
    }

    private fun isSilence(health: ChannelHealth): Boolean =
        health == ChannelHealth.PIPE_SILENT || health == ChannelHealth.TUNNEL_DEAD

    private fun List<RuleNodeRecord>.toRouting(): List<RuleNode> = map { it.toRuleNode() }

    companion object {
        const val HARD_STOP_TIMEOUT_MS = 2_500L
        const val PROBE_TIMEOUT_MS = 30_000
        private const val ACTIVE_PROBE_TIMEOUT_MS = 8_000
        private const val UNDERLAY_RETURN_RETRY_MS = 1_000L

        /** One real check of a folder config: a jammed handshake takes 5–20 s ([TunnelProbeSchedule.CHECK_TIMEOUT_MS]). */
        const val CANDIDATE_CHECK_TIMEOUT_MS = 15_000
        private const val CANDIDATE_BUDGET_WAIT_MS = LinkJudge.CANDIDATE_BUDGET_WAIT_MS
        private const val REASON_RESUME = "resume"
        const val DEFAULT_L7_URL_TEST_ENABLED = false
        private const val STATUS_LOG_EVERY = 5
        private const val HEALTH_TICK_MS = 1_000L
        private const val TAG = "LerNet.Engine"
    }

    private fun failedReason(cause: ConnectionCause?): String = when (cause) {
        is ConnectionCause.TunnelHealthFailed -> "сервер отвечает, но трафик через него не идёт"
        is ConnectionCause.BlockingSuspected -> "похоже на блокировку в этой сети"
        is ConnectionCause.DialTimeout, is ConnectionCause.ConnectTimeout -> "нет ответа · время истекло"
        is ConnectionCause.TlsFailure, is ConnectionCause.HandshakeFailure -> "рукопожатие с сервером не прошло"
        is ConnectionCause.ConnectionReset -> "соединение сбрасывается"
        is ConnectionCause.WatchdogTimeout -> "трафик перестал идти"
        is ConnectionCause.DnsStalled, is ConnectionCause.DnsUnreachable -> "нет успешных ответов DNS"
        is ConnectionCause.ReconnectExhausted -> failedReason(cause.last)
        else -> "перестал отвечать"
    }
}
