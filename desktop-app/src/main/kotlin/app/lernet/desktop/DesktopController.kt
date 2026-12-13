package app.lernet.desktop

import app.lernet.config.model.DnsPolicy
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.OkHttpTextFetcher
import app.lernet.config.parse.GuessedMode
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportHint
import app.lernet.config.parse.ImportResult
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.subscription.SubscriptionUpdater
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.protection.SimpleGuardStatus
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.prepareRestoredBoost
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.OutboundPatch
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.BackupReach
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.site.SiteProbeTraffic
import app.lernet.engine.policy.BlockingSign
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.FlowSample
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.LinkDecision
import app.lernet.engine.policy.LinkFailure
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.ProxiedTraffic
import app.lernet.engine.policy.ReachRoute
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.RestartLog
import app.lernet.engine.policy.SilentNetworkBackoff
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.QuickReading
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.QuickAttempt
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RouteElse
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.PolicyCanvasPoint
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class ConnectionError(val message: String, val routeOwnerId: String? = null)

/** The applied Simple launch, rather than a later selection or edited profile. Never serialize this object. */
internal class WindowsSimpleConnection(
    val launch: WindowsLaunchSnapshot,
    val profileId: String,
    val mode: RunMode,
    val desiredSnapshot: StoredState,
    val intentGeneration: Long,
    val nativeAttempt: Long,
    val boost: BoostPlan? = null,
    val boostPause: BoostPause? = null,
) {
    val launchedAtMs = System.currentTimeMillis()
}

internal class WindowsSimpleRestoreLease private constructor(
    val connection: WindowsSimpleConnection,
    private val reservationGeneration: Long,
) {
    fun permitsRestore(generation: Long, saved: StoredState, ownedProcessAlive: Boolean): Boolean =
        generation == reservationGeneration && saved == connection.desiredSnapshot && !ownedProcessAlive

    companion object {
        fun capture(connection: WindowsSimpleConnection?, running: WindowsLaunchSnapshot?, desired: Boolean,
                    generation: Long, reservationGeneration: Long, saved: StoredState): WindowsSimpleRestoreLease? =
            connection?.takeIf {
                desired && running === it.launch && generation == it.intentGeneration && saved == it.desiredSnapshot &&
                    saved.selectedProfileId == it.profileId
            }?.let { WindowsSimpleRestoreLease(it, reservationGeneration) }
    }
}

data class DesktopUiState(
    val saved: StoredState = StoredState(),
    val busy: Boolean = false,
    val message: String = "",
    val connectionError: ConnectionError? = null,
    val networkWarning: String = "",
    val probes: Map<String, ProbeResult> = emptyMap(),
    val healthMessage: String = "",
    val reachability: TunnelReachability = TunnelReachability.UNCHECKED,
    val recoveryPending: Boolean = false,
    val waitingForNetwork: Boolean = false,
    /** HTTP response time measured by sing-box through the selected outbound. */
    val tunnelLatencyMs: Long? = null,
    /** Shown only when the VPN-mode guard could not close Windows outside LerNET. */
    val guardProblem: String? = null,
    /** Proxy mode: login and password the running local proxy requires. */
    val localProxy: LocalProxyAccess? = null,
    /** Honest failover report: which configs were tried, why they failed and when the next attempt is. */
    val tried: FailoverReport? = null,
    /** The connection is held without a restart: replies are jammed, or no server answers at all. */
    val hold: LinkHold? = null,
    val changingConnection: Boolean = false,
)

typealias FailoverAttempt = app.lernet.engine.policy.FailoverAttempt
typealias FailoverReport = app.lernet.engine.policy.FailoverReport

class DesktopController internal constructor(
    private val store: DesktopStore = DesktopStore(),
    private val simpleGuard: SimpleTunnelGuard = SimpleTunnelGuard(),
    process: WindowsBoxProcess = WindowsBoxProcess(store.workDirectory()),
    private val coreApi: LocalCoreApi = LocalCoreApi(),
    private val readDiagnostics: () -> CoreDiagnostics = coreApi::poll,
    private val measureTunnel: (String, RunMode, LocalProxyAccess?) -> TunnelHealthResult =
        { url, mode, proxy -> WindowsTunnelHealth.check(url, mode, proxyAccess = proxy) },
    private val coreExecutable: (Path) -> Path = BundledCore::install,
) : AutoCloseable {
    @Volatile internal var simpleModeRestriction: (() -> String?)? = null

    private fun simpleRestriction(): String? = try {
        simpleModeRestriction?.invoke()
    } catch (_: Exception) {
        "Не удалось проверить системную защиту. Откройте Эксперт и проверьте раздел «Защита»."
    }
    init {
        // Raw exception text goes to the journal only; the screen gets UserText sentences.
        app.lernet.engine.text.UserText.logger = { context, error ->
            runCatching { tunnel.logDiagnostic("$context: " + app.lernet.config.redact.SecretRedactor.redact("${error.javaClass.simpleName}: ${error.message.orEmpty()}")) }
        }
    }
    private val loaded = runCatching { store.load() }
    internal val sessionMarks = DesktopSessionMarks(store.workDirectory())
    private val opened = loaded.getOrDefault(StoredState()).withValidSource().withExplicitDns().let { state ->
        if (loaded.isFailure) state else DesktopSubscriptions.adoptAll(state).also { adopted ->
            if (adopted != state) runCatching { store.save(adopted) }
        }
    }.also { DiagnosticLevels.apply(it.logLevel) }
    private val mutable = MutableStateFlow(
        DesktopUiState(
            saved = opened,
            message = loaded.exceptionOrNull()?.let { app.lernet.engine.text.UserText.withReason("Не удалось прочитать конфиги", it) }
                ?: if (store.recoveredFromBackup) "Конфиги восстановлены из резервной копии"
                else if (sessionMarks.previousSessionCrashed) DesktopSessionMarks.CRASH_NOTICE else "",
        ),
    )
    val state: StateFlow<DesktopUiState> = mutable
    /** Passive block detector: ordinary traffic and core log lines only, no test downloads. */
    private val blockingDetector = BlockingDetector()
    private val pendingBlockingSign = java.util.concurrent.atomic.AtomicReference<BlockingSign?>(null)

    val tunnel = process.also { process ->
        process.lineListener = { line ->
            if (!SiteProbeTraffic.isLogLine(line)) {
                synchronized(blockingDetector) { blockingDetector.onLogLine(System.currentTimeMillis(), line) }
                    ?.let { pendingBlockingSign.set(it) }
            }
        }
        process.lifecycle = object : TunnelLifecycle {
            override fun coreRunning() {
                WindowsTunnelHealth.drop()
                if (!simpleGuard.isEngaged()) return
                thread(name = "lernet-windows-guard", isDaemon = true) { showGuard(simpleGuard.permitAdapter()) }
            }

            // Only a terminal failure gives the network back; otherwise it stays closed until the retry or Stop.
            override fun tunnelFailed() {
                if (SimpleRecovery.releasesGuard(process.state.value.failure)) releaseGuard()
            }
        }
    }
    init {
        desktopDiagnostic = { line -> runCatching { tunnel.logDiagnostic(line) } }
    }
    val tracer = WindowsTracer()
    private val mutableDiagnostics = MutableStateFlow(CoreDiagnostics())
    val diagnostics: StateFlow<CoreDiagnostics> = mutableDiagnostics
    internal val sessionTrail = app.lernet.engine.policy.SessionTrail()
    private val observedConnections = LinkedHashMap<String, LiveConnection>()
    private val mutableHistory = MutableStateFlow<List<LiveConnection>>(emptyList())
    val connectionHistory: StateFlow<List<LiveConnection>> = mutableHistory

    /** Configs that died rest 2 → 10 → 30 min; kept in the work folder, so the list survives a restart. */
    internal val penalties = ConfigPenalties().also { list ->
        val file = store.workDirectory().resolve(PENALTIES_FILE)
        list.decode(runCatching { Files.readString(file) }.getOrNull(), System.currentTimeMillis())
        list.onChange = { encoded ->
            runCatching { Files.writeString(file, encoded) }
                .onFailure { tunnel.logDiagnostic("Не удалось сохранить список отдыхающих конфигов: ${it.javaClass.simpleName}") }
        }
    }

    /** LerNET's own new connections per server+SNI: at most 3 per minute ([HandshakeBudget]). */
    private val handshakeBudget = HandshakeBudget()

    /** Rounds in a row in which neither the active config nor any folder config answered. */
    private val silentRounds = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile private var lastRestartAt = 0L

    /** When the pending recovery retry starts; a network change brings it forward. */
    private val recoveryTimer = RecoveryTimer()

    /** Asks the monitor loop for one tunnel check (within its cooldown). */
    private val hintRequest = AtomicBoolean(false)

    /** Asks the monitor loop to hold and look again after this many ms; -1 = none. */
    private val holdRequest = AtomicLong(-1L)
    private val failoverRunner = FailoverRunner()
    @Volatile private var desiredConnection = false
    private val expertReserved = AtomicBoolean(false)
    private val connectLock = Any()
    private val connectGeneration = AtomicLong()
    private val boostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val boostRuntime = BoostRuntime(boostScope, BoostJournal(store.workDirectory().resolve("boost-measurements.jsonl")))
    @Volatile private var boostNetwork: BoostNetwork? = null
    private var pendingQuick: QuickAttempt? = null
    private var activeSimpleConnection: WindowsSimpleConnection? = null
    private val siteProcessName by lazy {
        runCatching { ProcessHandle.current().info().command().orElse(null)?.let { Path.of(it).fileName.toString() } }.getOrNull()
    }

    internal fun siteContext(underlay: app.lernet.routing.ConnectionNetworkFacts?): app.lernet.engine.site.SiteContext? = synchronized(connectLock) {
        val running = activeSimpleConnection ?: return@synchronized null
        val state = tunnel.state.value
        if (state.status != TunnelStatus.RUNNING || state.attemptId != running.nativeAttempt ||
            !wantsSession(running.intentGeneration)) return@synchronized null
        val network = boostNetwork ?: return@synchronized null
        val label = underlay?.asSelector()?.caption()?.takeIf(String::isNotBlank)
        app.lernet.engine.site.SiteContext(running.nativeAttempt, label?.let { network.copy(label = it) } ?: network, networkChangedAt, underlay)
    }

    internal fun siteProbeSession(underlay: () -> app.lernet.routing.ConnectionNetworkFacts?): app.lernet.engine.site.SiteProbeSession? {
        val (running, context) = synchronized(connectLock) {
            val active = activeSimpleConnection ?: return null
            active to (siteContext(underlay()) ?: return null)
        }
        val primary = running.desiredSnapshot.profiles.firstOrNull { it.id == running.profileId } ?: return null
        val tag = primary.selectedOutbound?.tag ?: return null
        val activePlan = running.boost
        val saved = state.value.saved
        val enabled = activePlan?.takeIf { plan ->
            saved.selectedFolderId == plan.folderId && saved.groups.any { it.id == plan.folderId && it.connection.boost.enabled }
        }
        val labels = enabled?.candidates.orEmpty().mapNotNull { candidate ->
            saved.profiles.firstOrNull { it.id == candidate.profileId && it.groupId == enabled?.folderId }
                ?.takeIf { candidate.matches(it.selectedOutbound) }?.let { it.id to it.name }
        }.toMap()
        val candidates = enabled?.candidates.orEmpty().associateBy { it.profileId }
        val primaryExit = app.lernet.engine.site.SiteExit(primary.id, primary.name)
        return app.lernet.engine.site.SiteProbeSession.installed(running.launch.config, running.mode, tag, context, primaryExit,
            activePlan, labels, isStillCurrent = { id ->
                siteContext(underlay()) == context && (id == primary.id || enabled != null && state.value.saved.let { current ->
                    current.selectedFolderId == enabled.folderId && current.groups.any { it.id == enabled.folderId && it.connection.boost.enabled } &&
                        candidates[id]?.matches(current.profiles.firstOrNull { it.id == id && it.groupId == enabled.folderId }?.selectedOutbound) == true
                })
            }, takeBudget = { key -> handshakeBudget.tryTake(key, System.currentTimeMillis()) }, processName = siteProcessName)
    }

    internal fun siteExitNames(): app.lernet.engine.site.SiteExitNames? = synchronized(connectLock) {
        val running = activeSimpleConnection ?: return@synchronized null
        if (tunnel.state.value.attemptId != running.nativeAttempt || !wantsSession(running.intentGeneration)) return@synchronized null
        val profiles = running.desiredSnapshot.profiles.associateBy { it.id }
        val main = profiles[running.profileId] ?: return@synchronized null
        val tag = main.selectedOutbound?.tag ?: return@synchronized null
        val names = running.boost?.candidates.orEmpty().mapNotNull { candidate ->
            profiles[candidate.profileId]?.name?.let { candidate.tag to it }
        }.toMap()
        app.lernet.engine.site.SiteExitNames(running.launchedAtMs, tag, main.name, names)
    }
    private var simpleRestoreLease: WindowsSimpleRestoreLease? = null
    @Volatile private var monitorOpen = true
    /** When the physical network last changed; a fresh network gets a few seconds to settle. */
    @Volatile private var networkChangedAt = 0L
    private val backupRotation = BackupRotation()
    /** What background checks learned about folder backups; valid for the current network only. */
    private val backupHealth = ConcurrentHashMap<String, BackupHealth>()
    private val memberHealth = ConcurrentHashMap<String, app.lernet.config.model.MemberMeasurement>()
    @Volatile private var nextBackupAt = 0L
    private val backupChecking = AtomicBoolean(false)
    private val monitorThread = thread(name = "lernet-windows-diagnostics", isDaemon = true) {
        var lastStatus = TunnelStatus.STOPPED
        var lastNativeAttempt = -1L
        var handledFailureAttempt = -1L
        // Checks only with a reason (start, network change, unanswered traffic); no fixed beat.
        var schedule = TunnelProbeSchedule()
        val traffic = ProxiedTraffic()
        var failedChecks = 0
        var lastNetwork = runCatching { WindowsTunnelHealth.networkSignature() }.getOrDefault("")
        var lastNetworkScanAt = 0L
        var lastReplies = 0L
        while (monitorOpen) {
            val observedTunnel = tunnel.state.value
            val status = observedTunnel.status
            val sample = synchronized(connectLock) {
                activeSimpleConnection?.takeIf {
                    it.nativeAttempt == observedTunnel.attemptId && it.intentGeneration == connectGeneration.get()
                }
            }
            // Also while a wanted connection is down and waits for its retry: a new network cuts that pause.
            var networkMoved = false
            val scanAt = System.currentTimeMillis()
            if ((status == TunnelStatus.RUNNING || desiredConnection) && scanAt - lastNetworkScanAt >= 3_000) {
                lastNetworkScanAt = scanAt
                runCatching { WindowsTunnelHealth.networkSignature() }.onSuccess { signature ->
                    if (boostNetwork == null || signature != lastNetwork) {
                        boostNetwork = signature.takeIf(String::isNotBlank)?.let {
                            val identity = BoostNetwork.identify(it, "Сеть Windows")
                            identity.copy(label = "Сеть Windows · ${identity.id.take(6).uppercase(java.util.Locale.ROOT)}")
                        }
                    }
                    if (signature != lastNetwork) {
                        lastNetwork = signature
                        networkMoved = true
                        onNetworkChanged(scanAt, running = status == TunnelStatus.RUNNING)
                    }
                }
            }
            if (status != TunnelStatus.RUNNING || sample == null) {
                sessionTrail.record(state.value.vpnStatus(observedTunnel), null)
            }
            if (status == TunnelStatus.RUNNING && sample != null) {
                val saved = sample.desiredSnapshot
                val profile = saved.profiles.firstOrNull { it.id == sample.profileId }
                val activeTag = profile?.selectedOutbound?.tag
                mutableDiagnostics.value = runCatching {
                    val received = readDiagnostics()
                    received.copy(connections = received.connections.filterNot { SiteProbeTraffic.isConnection(it.inbound, chain = it.chains) }
                        .map { row -> if (!activeTag.isNullOrBlank() && activeTag in row.chains) row.copy(primaryViaVpn = true) else row })
                }
                    .getOrElse { previous -> CoreDiagnostics(error = previous.message ?: "Нет данных от ядра") }
                if (mutableDiagnostics.value.error.isEmpty()) recordConnections(mutableDiagnostics.value.connections)
                if (tunnel.state.value.attemptId == sample.nativeAttempt && sample.intentGeneration == connectGeneration.get()) {
                    val counters = mutableDiagnostics.value.takeIf { it.error.isEmpty() }
                    sessionTrail.record(state.value.vpnStatus(observedTunnel), sample.profileId, sample.nativeAttempt,
                        counters?.uploadTotal, counters?.downloadTotal)
                }
                val flows = mutableDiagnostics.value.connections.map { row ->
                    FlowSample(row.id, row.primaryViaVpn, row.upload, row.download, row.active)
                }
                if (lastStatus != TunnelStatus.RUNNING || lastNativeAttempt != sample.nativeAttempt) {
                    startBoost(sample)
                    // A started core is no proof the config works: failures reset only on a verified reply.
                    schedule = TunnelProbeSchedule().also { it.onStart(System.currentTimeMillis()) }
                    traffic.clear()
                    lastReplies = traffic.replies
                    synchronized(blockingDetector) { blockingDetector.reset() }
                    pendingBlockingSign.set(null)
                    failedChecks = 0
                    mutable.update { it.copy(message = "", healthMessage = "Проверяем соединение", reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null) }
                }
                val now = System.currentTimeMillis()
                traffic.observe(flows)
                schedule.onTraffic(now, traffic.uplink, traffic.replies)
                val sign = synchronized(blockingDetector) { blockingDetector.onFlows(now, flows) }
                    ?: pendingBlockingSign.getAndSet(null)
                if (sign != null) onBlockingSuspected(sign)
                if (hintRequest.getAndSet(false)) schedule.onHint(now)
                holdRequest.getAndSet(-1L).takeIf { it >= 0L }?.let { schedule.planHold(now, it) }
                if (networkMoved) {
                    lastReplies = traffic.replies
                    schedule.onNetworkChanged(now)
                    mutable.update { it.copy(healthMessage = "Сеть изменилась · проверяем VPN", waitingForNetwork = false,
                        reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null) }
                }
                // Replies through the VPN exit: the config works, whatever was suspected (same as Android).
                if (traffic.replies > lastReplies) {
                    lastReplies = traffic.replies
                    if (state.value.reachability != TunnelReachability.VERIFIED || silentRounds.get() > 0 || state.value.hold != null) {
                        recordHealth(sample, TunnelReachability.VERIFIED, "Получен ответ через VPN")
                    }
                }
                if (nextBackupAt == 0L) nextBackupAt = now + BackupRotation.nextDelayMs()
                if (now >= nextBackupAt) {
                    nextBackupAt = now + BackupRotation.nextDelayMs()
                    if (backupChecking.compareAndSet(false, true)) {
                        probePool.submit { try { checkOneBackup() } finally { backupChecking.set(false) } }
                    }
                }
                val dueReason = schedule.takeDue(now)
                if (dueReason != null && !takeActiveBudget()) {
                    // A check is one more connection through the active server: it must fit the budget.
                    schedule.defer(dueReason, now + activeBudgetWait().coerceAtLeast(1_200L))
                } else if (dueReason != null) {
                    val tag = activeTag
                    if (tag != null) {
                        val ticket = sample.intentGeneration
                        val health = measureTunnel(saved.healthUrl, sample.mode, state.value.localProxy)
                        if (ticket == connectGeneration.get() && tunnel.state.value.status == TunnelStatus.RUNNING) {
                            val verdict = health.updateSchedule(schedule, System.currentTimeMillis())
                            if (health.routeConflict) {
                                failedChecks = 0
                                recordHealth(sample, TunnelReachability.NO_REPLY, health.error)
                            } else if (health.latencyMs != null) {
                                failedChecks = 0
                                recordHealth(sample, TunnelReachability.VERIFIED, "VPN отвечает · ${health.latencyMs} мс", health.latencyMs)
                            } else {
                                val evidence = if (verdict == TunnelProbeSchedule.Verdict.FAILED) TunnelReachability.NO_REPLY else TunnelReachability.RETRYING
                                recordHealth(sample, evidence, health.error)
                                // One more request through the node: it opens a connection, so it is budgeted too.
                                val nodeAlive = if (takeActiveBudget()) {
                                    runCatching {
                                        coreApi.delay(tag, saved.healthUrl, TunnelProbeSchedule.CHECK_TIMEOUT_MS.toInt())
                                    }.isSuccess
                                } else null
                                if (ticket == connectGeneration.get() && tunnel.state.value.status == TunnelStatus.RUNNING) {
                                    failedChecks = if (verdict == TunnelProbeSchedule.Verdict.FAILED) 2 else 1
                                    val reason = when (nodeAlive) {
                                        true -> "Узел отвечает, но путь Windows через VPN не работает"
                                        false -> "Трафик через VPN не проходит"
                                        null -> "Нет ответа на проверку через VPN"
                                    }
                                    mutable.update { it.copy(healthMessage = "$reason · ${health.error}") }
                                    if (failedChecks >= 2 && desiredConnection && nodeAlive != null) {
                                        val failedId = profile.id
                                        val error = health.error
                                        // A live node with a dead Windows path is not proof the config died.
                                        val failure = if (nodeAlive) LinkFailure.ENGINE_ERROR else LinkFailure.TUNNEL_DEAD
                                        // Off the loop: a silent neighbour can take up to a minute to probe.
                                        val failures = failedChecks
                                        failoverRunner.launch { actOnLinkFailure(ticket, failedId, failure, failures, "$reason · $error") }
                                        failedChecks = 0
                                    }
                                }
                            }
                        } else {
                            // The connection changed under the check: its result means nothing.
                            schedule.onResult(System.currentTimeMillis(), ok = true)
                        }
                    } else {
                        // Nothing to check without a config: drop this reason.
                        schedule.onResult(System.currentTimeMillis(), ok = true)
                    }
                }
                sample.launch.quick?.takeIf { it.result.isActive }?.let { quick ->
                    synchronized(connectLock) {
                        if (wantsSession(sample.intentGeneration) && tunnel.captureRunningLaunch() === sample.launch) {
                            val ui = state.value
                            val held = ui.vpnStatus(tunnel.state.value)
                            if (held in setOf(VpnStatus.WAITING_NETWORK, VpnStatus.NO_CONFIG, VpnStatus.ALL_SILENT, VpnStatus.JAMMED))
                                quick.observe(QuickReading(sample.profileId, held))
                        }
                    }
                }
            } else if (mutableDiagnostics.value != CoreDiagnostics()) {
                mutableDiagnostics.value = CoreDiagnostics()
                recordConnections(emptyList())
            }
            if (status == TunnelStatus.FAILED && sample != null && observedTunnel.attemptId != handledFailureAttempt) {
                handledFailureAttempt = observedTunnel.attemptId
                val permissionFailure = observedTunnel.failure == TunnelFailure.TUN_PERMISSION
                if (permissionFailure) synchronized(connectLock) {
                    if (sample.intentGeneration == connectGeneration.get()) desiredConnection = false
                }
                val failure = observedTunnel.failure
                val failMessage = observedTunnel.message
                val failedId = sample.profileId
                val ticket = sample.intentGeneration
                val search = search@ {
                    if (!wantsSession(ticket) || SimpleRecovery.isTerminal(failure)) return@search
                    // Same rule as Android: the core is started again after a pause; the second failure in a
                    // row (or the end of the quick tries) looks for a checked replacement in the folder.
                    val attempt = recoveryAttempt.get() + 1
                    val switch = coreFailureSwitches(failedId, attempt)
                    if (switch) {
                        penalties.fail(failedId, System.currentTimeMillis())
                    } else if (attempt > SimpleRecovery.QUICK_ATTEMPTS) {
                        penalties.fail(failedId, System.currentTimeMillis())
                        silentRounds.incrementAndGet()
                    }
                    val swapped = switch && tryFailover(failedId, ticket)
                    if (!wantsSession(ticket)) return@search
                    if (switch && !swapped) silentRounds.incrementAndGet()
                    // The old code waited for a "попытки исчерпаны" message nobody produced: a failed tunnel stayed off.
                    if (SimpleRecovery.retries(desiredConnection, failure, swapped)) {
                        scheduleRecovery(failMessage, ticket)
                    }
                }
                // Off the loop; if a search is already running, it owns the outcome.
                if (!failoverRunner.launch(search) && SimpleRecovery.retries(desiredConnection, failure, swapped = false)) {
                    scheduleRecovery(failMessage, ticket)
                }
            }
            if (status == TunnelStatus.STOPPED && lastStatus != TunnelStatus.STOPPED) {
                mutable.update { it.copy(healthMessage = "", reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null, tried = null) }
            }
            lastNativeAttempt = observedTunnel.attemptId
            lastStatus = status
            updateAppTraffic()
            try { Thread.sleep(1_200) } catch (_: InterruptedException) { break }
        }
    }
    /** Login/password of the internal listener for LerNET's own requests in the running launch. */
    @Volatile private var activeAppProxy: LocalProxyAccess? = null

    /**
     * LerNET's own requests: through the running connection, refused while it is wanted but not
     * running (starting, recovering, waiting for a retry), direct only when it is off.
     */
    private fun recordHealth(connection: WindowsSimpleConnection, evidence: TunnelReachability, detail: String,
                             latency: Long? = null) = synchronized(connectLock) {
        if (!wantsSession(connection.intentGeneration) || tunnel.captureRunningLaunch() !== connection.launch)
            return@synchronized
        if (evidence == TunnelReachability.VERIFIED || evidence == TunnelReachability.NO_REPLY)
            recordMember(connection.profileId, latency)
        if (state.value.reachability != evidence) {
            tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                "stage" to "tunnel", "outcome" to evidence.name.lowercase(), "session" to connection.intentGeneration.toString()))
        }
        if (evidence == TunnelReachability.VERIFIED) onConfigWorks(connection.profileId)
        mutable.update { it.copy(reachability = evidence, healthMessage = detail, tunnelLatencyMs = latency,
            tried = it.tried.takeUnless { evidence == TunnelReachability.VERIFIED }) }
        connection.launch.quick?.observe(QuickReading(connection.profileId, VpnStatus.running(evidence), detail))
        Unit
    }

    private fun updateAppTraffic() {
        val access = activeAppProxy
        AppTraffic.set(when {
            access != null && tunnel.state.value.status == TunnelStatus.RUNNING -> AppTraffic.Route.Through(access)
            desiredConnection || tunnel.state.value.status == TunnelStatus.STOPPING ||
                tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED -> AppTraffic.Route.Closed
            else -> AppTraffic.Route.Direct
        })
    }

    private val importer = ImportCoordinator(OkHttpTextFetcher())
    // The address of a subscription is a secret: it stays in %APPDATA%\LerNET, like state.json.
    // One book instance: @Synchronized on the book only works within that object.
    private val subscriptionBook by lazy {
        app.lernet.config.subscription.SubscriptionBook(store.workDirectory().resolve("subscriptions.json"))
    }
    internal fun subscriptionEntry(url: String) = subscriptionBook.entry(url)
    private val subscriptionUpdater by lazy {
        app.lernet.config.subscription.SubscriptionUpdater(importer, subscriptionBook)
    }
    private val subscriptionLock = Any()
    @Volatile private var subscriptionSchedule: Thread? = null
    private val connectBusy = AtomicBoolean(false)
    private val switchBusy = AtomicBoolean(false)
    private val probeSequence = AtomicLong()
    private val probeTickets = ConcurrentHashMap<String, Long>()
    private val coreInstallLock = Any()

    internal fun connectionInfoExecutable(): Path = BundledCore.installForInspection(store.workDirectory())
    private val probePool = Executors.newFixedThreadPool(3) { task ->
        Thread(task, "lernet-windows-probe").apply { isDaemon = true }
    }

    private fun recordConnections(active: List<LiveConnection>) {
        val now = System.currentTimeMillis()
        val activeIds = active.mapTo(HashSet()) { it.id }
        observedConnections.replaceAll { id, row -> if (id in activeIds) row else row.copy(active = false) }
        active.forEach { row ->
            if (row.id.isNotBlank()) observedConnections[row.id] = row.copy(lastSeenAt = now)
        }
        while (observedConnections.size > 500) {
            observedConnections.remove(observedConnections.keys.first())
        }
        mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
    }

    fun probe(profileIds: Collection<String>, intensity: LinkCheck.Intensity = LinkCheck.Intensity.GENTLE) {
        val saved = state.value.saved
        val profiles = saved.profiles.filter { it.id in profileIds }
        if (profiles.isEmpty()) return
        val runningMember = runningProfileId()
        val tickets = profiles.associate { profile ->
            val ticket = probeSequence.incrementAndGet()
            probeTickets[profile.id] = ticket
            mutable.update { it.copy(probes = it.probes + (profile.id to ProbeResult(
                message = "Ждёт очереди", checking = true,
                tunnelMessage = ProbeResult.WAITING, serverProtocol = EndpointProbe.protocol(profile),
                latencyIsEndToEnd = intensity == LinkCheck.Intensity.FULL || profile.id == runningMember,
                directCheckUnavailable = !EndpointProbe.isTcp(profile),
            ))) }
            profile.id to ticket
        }
        // One by one with a random pause, not a burst of parallel handshakes to every server.
        // Non-active configs: «До сервера» is a direct dial (outside the tunnel); «Через VPN» only via FULL.
        probePool.submit {
            profiles.forEachIndexed { index, profile ->
                val ticket = tickets.getValue(profile.id)
                if (probeTickets[profile.id] != ticket) return@forEachIndexed
                if (index > 0) runCatching { Thread.sleep(BackupRotation.buttonGapMs()) }
                val running = tunnel.state.value.status == TunnelStatus.RUNNING
                val active = running && profile.id == runningProfileId()
                val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access?.takeIf { running }
                val tcp = EndpointProbe.isTcp(profile)
                val plan = LinkCheck.plan(active, running, tcp, intensity)
                mutable.update { it.copy(probes = it.probes + (profile.id to ProbeResult(
                    message = "Проверяем…", checking = true,
                    tunnelMessage = ProbeResult.WAITING, serverProtocol = EndpointProbe.protocol(profile),
                    latencyIsEndToEnd = plan.server == LinkCheck.Server.LIVE || plan.fullPath == LinkCheck.FullPath.DIAGNOSTIC,
                    directCheckUnavailable = !tcp,
                ))) }
                // One algorithm with Android (LinkCheck): budget first, one by one; FULL may open a temp core.
                // vpnRunning for plan = tunnel is up (active uses LIVE; others dial direct / DIAGNOSTIC).
                when (plan.server) {
                    LinkCheck.Server.LIVE -> {
                        // The running config: one fresh request through the VPN, budgeted like any connection.
                        if (!awaitBudgetShowing(profile.id, ticket, null)) return@forEachIndexed
                        val health = WindowsTunnelHealth.check(saved.healthUrl, effectiveMode(profile), proxyAccess = state.value.localProxy)
                        if (probeTickets[profile.id] != ticket) return@forEachIndexed
                        recordMember(profile.id, health.latencyMs)
                        mutable.update { it.copy(probes = it.probes + (profile.id to ProbeResult(
                            latencyIsEndToEnd = true,
                            latencyMs = health.latencyMs, message = "Подключён сейчас",
                            tunnelLatencyMs = health.latencyMs,
                            tunnelMessage = if (health.latencyMs != null) "Работает" else health.error.ifBlank { "Не удалось проверить связь через VPN" },
                            serverProtocol = EndpointProbe.protocol(profile),
                        ))) }
                    }
                    LinkCheck.Server.THROUGH_VPN -> {
                        // Legacy path (no longer chosen by LinkCheck.plan). Kept so an old call cannot NPE.
                        if (access == null) {
                            probeDirect(profile, ticket, plan)
                            return@forEachIndexed
                        }
                        if (!awaitBudgetShowing(profile.id, ticket, null)) return@forEachIndexed
                        val result = EndpointProbe.checkThroughTunnel(profile, access, timeoutMs = LinkCheck.TIMEOUT_MS)
                        if (probeTickets[profile.id] != ticket) return@forEachIndexed
                        mutable.update { it.copy(probes = it.probes + (profile.id to result.copy(
                            tunnelMessage = LinkCheck.notMeasured(plan.fullPath).orEmpty(),
                        ))) }
                    }
                    LinkCheck.Server.DIRECT -> {
                        if (plan.fullPath == LinkCheck.FullPath.DIAGNOSTIC) {
                            // Осознанная полная проверка: временное ядро, полный путь (лишнее рукопожатие).
                            if (keyOf(profile) != null && !awaitBudgetShowing(profile.id, ticket, keyOf(profile))) return@forEachIndexed
                            val full = checkOutbound(profile, state.value.saved)
                            if (probeTickets[profile.id] != ticket) return@forEachIndexed
                            recordMember(profile.id, full.latencyMs)
                            mutable.update { it.copy(probes = it.probes + (profile.id to ProbeResult(
                                latencyIsEndToEnd = true,
                                latencyMs = full.latencyMs,
                                message = if (full.latencyMs != null) "Сервер отвечает" else full.message,
                                tunnelLatencyMs = full.latencyMs,
                                tunnelMessage = if (full.latencyMs != null) "Полная проверка · работает" else full.message.ifBlank { "Полная проверка не удалась" },
                                serverProtocol = EndpointProbe.protocol(profile),
                            ))) }
                        } else {
                            probeDirect(profile, ticket, plan)
                        }
                    }
                }
            }
        }
    }

    /** «Проверить» straight to the server: one budgeted TCP connection; the full path waits for connect/switch. */
    private fun probeDirect(profile: StoredProfile, ticket: Long, plan: LinkCheck.Plan) {
        val later = LinkCheck.notMeasured(plan.fullPath).orEmpty()
        if (!EndpointProbe.isTcp(profile)) {
            // A silent UDP server cannot be told from a dead one in advance (same as Android); a TCP connect would always fail.
            mutable.update { it.copy(probes = it.probes + (profile.id to ProbeResult(
                message = "UDP-конфиг заранее не проверить", tunnelMessage = later, serverProtocol = EndpointProbe.protocol(profile),
                directCheckUnavailable = true,
            ))) }
            return
        }
        val key = keyOf(profile)
        if (key != null && !awaitBudgetShowing(profile.id, ticket, key)) return
        val tcp = EndpointProbe.check(profile, timeoutMs = LinkCheck.TIMEOUT_MS, tlsHandshake = false)
        if (probeTickets[profile.id] != ticket) return
        mutable.update { it.copy(probes = it.probes + (profile.id to tcp.copy(tunnelMessage = later))) }
    }

    private fun checkOutbound(profile: StoredProfile, saved: StoredState): OutboundProbeResult {
        observeEndpointRoute(profile)
        val result = runCatching {
            val executable = synchronized(coreInstallLock) { BundledCore.install(store.workDirectory()) }
            OutboundProbe.check(profile, saved, executable, store.workDirectory())
        }.getOrElse { OutboundProbeResult(message = app.lernet.engine.text.UserText.of(it, "Не удалось проверить связь через VPN")) }
        if (result.latencyMs == null) {
            tunnel.logDiagnostic(DiagnosticJournal.wire(
                DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                "outcome" to "fail", "stage" to result.stage,
            ))
            tunnel.logDiagnostic("Конфиг «${profile.name}»: ${result.message}")
            result.diagnostics.forEach(tunnel::logDiagnostic)
        } else {
            tunnel.logDiagnostic(DiagnosticJournal.wire(
                DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                "outcome" to "ok", "stage" to result.stage,
            ))
        }
        return result
    }

    private fun observeEndpointRoute(profile: StoredProfile?) {
        val endpoint = runCatching { profile?.selectedOutbound?.singBoxJson?.let { OutboundPatch.read(it).server } }.getOrNull().orEmpty()
        val route = EndpointRouteObservation.read(endpoint)
        if (route.detail.isNotBlank()) tunnel.logDiagnostic("event=hop_check " + route.detail, keepAddress = true)
        mutable.update { current ->
            if (current.saved.selectedProfileId == profile?.id) current.copy(networkWarning = route.warning) else current
        }
    }

    fun exportBundle(groupId: String? = null): String = DesktopTransfer.export(state.value.saved, groupId)

    fun exportTo(path: Path, groupId: String? = null) {
        mutable.update { it.copy(busy = true, message = "Создаём архив LerNET") }
        thread(name = "lernet-windows-export", isDaemon = true) {
            runCatching {
                val raw = exportBundle(groupId)
                val temp = path.resolveSibling(path.fileName.toString() + ".tmp")
                Files.writeString(temp, raw)
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING)
            }.onSuccess { mutable.update { it.copy(busy = false, message = "Архив сохранён: $path") } }
                .onFailure { error -> mutable.update { it.copy(busy = false, message = app.lernet.engine.text.UserText.withReason("Экспорт не выполнен", error)) } }
        }
    }

    fun importFrom(path: Path) {
        thread(name = "lernet-windows-read-transfer", isDaemon = true) {
            runCatching {
                check(Files.size(path) <= 20_000_000) { "Архив больше 20 МБ" }
                Files.readString(path)
            }.onSuccess(::importBundle)
                .onFailure { error -> mutable.update { it.copy(message = app.lernet.engine.text.UserText.withReason("Не удалось прочитать архив", error)) } }
        }
    }

    fun importBundle(raw: String) {
        mutable.update { it.copy(busy = true, message = "Импортируем архив LerNET") }
        thread(name = "lernet-windows-transfer", isDaemon = true) {
            runCatching {
                val bundle = app.lernet.config.transfer.TransferCodec.decode(raw)
                check(change { DesktopTransfer.merge(it, raw) }) { "Не удалось сохранить импортированные данные" }
                bundle.profiles.size to
                    "Добавлено папок: ${bundle.groups.size}, конфигов: ${bundle.profiles.size}, правил: ${bundle.rules.size}"
            }.onSuccess { (count, summary) ->
                tunnel.logDiagnostic(DiagnosticJournal.wire(
                    DiagEvent.IMPORT_RESULT, DiagKind.EDGE, "outcome" to "ok", "code" to count.toString(),
                ))
                mutable.update { it.copy(busy = false, message = summary) }
            }
                .onFailure { error ->
                    tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.IMPORT_RESULT, DiagKind.EDGE, "outcome" to "fail"))
                    mutable.update { it.copy(busy = false, message = app.lernet.engine.text.UserText.withReason("Импорт не выполнен", error)) }
                }
        }
    }

    fun traceServer(server: String) {
        if (server.isNotBlank()) tracer.trace(server)
    }

    /** Subscriptions refresh on their schedule while LerNET runs; requests go through the VPN when it is on. */
    fun startSubscriptionSchedule() {
        if (subscriptionSchedule != null) return
        subscriptionSchedule = thread(name = "lernet-windows-subscriptions", isDaemon = true) {
            while (monitorOpen) {
                runCatching {
                    val saved = state.value.saved
                    val urls = saved.profiles.mapNotNullTo(mutableSetOf()) { it.subscriptionUrl?.takeIf(String::isNotBlank) }
                    subscriptionBook.retain(urls)
                    subscriptionUpdater.due(urls).forEach { url ->
                        val message = refreshSubscriptionNow(url)
                        mutable.update { it.copy(message = message) }
                    }
                }
                try {
                    Thread.sleep(app.lernet.config.subscription.SubscriptionSchedule.TICK_MS)
                } catch (_: InterruptedException) {
                    return@thread
                }
            }
        }
    }

    /** «Обновить подписку»: the change takes effect at the next connect, the running VPN is not restarted. */
    fun refreshSubscription(url: String) {
        if (url.isBlank()) return
        mutable.update { it.copy(busy = true, message = "Обновляем подписку") }
        thread(name = "lernet-windows-subscription", isDaemon = true) {
            val message = refreshSubscriptionNow(url)
            mutable.update { it.copy(busy = false, message = message) }
        }
    }

    internal fun refreshSubscriptionNow(url: String): String = synchronized(subscriptionLock) {
        val prepared = runCatching {
            subscriptionUpdater.prepare(url, DesktopSubscriptions.configs(state.value.saved, url))
        }.getOrElse { return "Подписку не удалось обновить: " + app.lernet.engine.text.UserText.of(it, "ошибка чтения") }
        when (prepared) {
            is app.lernet.config.subscription.SubscriptionUpdater.Prepared.Failed -> {
                tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.SUB_REFRESH, DiagKind.EDGE, "outcome" to "fail"))
                prepared.message
            }
            is app.lernet.config.subscription.SubscriptionUpdater.Prepared.Ready -> {
                var added = emptyList<String>()
                val ok = change { saved ->
                    DesktopSubscriptions.apply(saved, url, prepared.plan).also { added = it.second }.first
                }
                if (ok) {
                    subscriptionUpdater.applied(prepared, added)
                    tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.SUB_REFRESH, DiagKind.EDGE, "outcome" to "ok"))
                    prepared.message
                } else {
                    tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.SUB_REFRESH, DiagKind.EDGE, "outcome" to "fail"))
                    "Подписку не удалось сохранить".also { subscriptionUpdater.failedToSave(url, it) }
                }
            }
        }
    }

    fun import(text: String, groupId: String? = null, displayName: String? = null, forcedMode: GuessedMode? = null) {
        if (text.isBlank()) return
        if (loaded.isFailure) {
            mutable.update { it.copy(message = "Файл конфигов повреждён. Импорт не сохранён.") }
            return
        }
        if (app.lernet.config.transfer.TransferCodec.isTransfer(text)) {
            importBundle(text)
            return
        }
        mutable.update { it.copy(busy = true, message = "Загружаем конфигурацию") }
        thread(name = "lernet-windows-import", isDaemon = true) {
            val result = runCatching {
                val mode = forcedMode ?: ImportHint.detect(text).mode
                when (mode) {
                    GuessedMode.VLESS -> importer.importVless(text)
                    GuessedMode.JSON_PASTE -> importer.importPastedJson(text)
                    GuessedMode.JSON_URL -> importer.importJsonUrl(text)
                    GuessedMode.SUBSCRIPTION -> {
                        if (ImportHint.isHttpUrl(text)) importer.importSubscription(text) else importer.importSubscriptionDocument(text)
                    }
                    null -> if (ImportHint.isHttpUrl(text)) importer.importUrl(text) else importer.importSubscriptionDocument(text)
                }
            }.getOrElse { ImportResult.Failure(listOf(app.lernet.config.parse.FieldError("import", app.lernet.engine.text.UserText.of(it, "Не удалось прочитать конфиг")))) }
            when (result) {
                is ImportResult.Success -> {
                    var added = emptyList<StoredProfile>()
                    var installed: DesktopSubscriptions.Installed? = null
                    val url = result.drafts.firstOrNull()?.subscriptionUrl?.takeIf(String::isNotBlank)
                    val ok = change { saved ->
                        if (url != null) {
                            val origins = subscriptionBook.entry(url)?.origins.orEmpty()
                            DesktopSubscriptions.install(saved, result.drafts, url, origins).also { installed = it }.state
                        } else {
                            added = result.drafts.map {
                                val base = StoredProfile.fromDraft(it).copy(groupId = groupId, dnsPolicy = saved.defaultDnsPolicy)
                                val named = displayName?.trim()?.takeIf { n -> n.isNotEmpty() }
                                if (named != null) base.copy(name = named) else base
                            }
                            saved.copy(
                                profiles = saved.profiles + added,
                                selectedProfileId = saved.selectedProfileId ?: added.firstOrNull()?.id,
                            )
                        }
                    }
                    val recorded = installed
                    if (ok && url != null && recorded != null) {
                        if (recorded.refreshed && recorded.plan != null) {
                            subscriptionUpdater.applied(SubscriptionUpdater.Prepared.Ready(url, recorded.plan, result), recorded.addedIds)
                        } else {
                            runCatching { subscriptionUpdater.imported(url, result, recorded.addedIds) }
                        }
                    }
                    val subscriptionMessage = recorded?.plan?.let { plan ->
                        if (url != null) SubscriptionUpdater.Prepared.Ready(url, plan, result).message else null
                    }
                    mutable.update {
                        it.copy(busy = false, message = subscriptionMessage ?: importMessage(result.drafts.size, result.unusedParts,
                            app.lernet.config.parse.ImportReport.skipped(result.skipped)))
                    }
                }
                is ImportResult.Failure -> mutable.update {
                    it.copy(busy = false, message = result.errors.joinToString("; ") { error -> error.message })
                }
            }
        }
    }

    fun select(profileId: String) {
        val saved = state.value.saved
        if (saved.profiles.none { it.id == profileId }) return
        if (saved.selectedProfileId == profileId) {
            if (saved.selectedFolderId != null) change { it.copy(selectedFolderId = null) }
        } else reconfigureConnection { it.copy(selectedProfileId = profileId, selectedFolderId = null) }
    }

    fun selectFolder(id: String) {
        val saved = state.value.saved
        val next = folderMember(saved, id) ?: return
        val entersBoost = saved.selectedFolderId != id && saved.groups.any { it.id == id && it.connection.boost.enabled }
        if (saved.selectedProfileId == next && !entersBoost) change { it.copy(selectedFolderId = id) }
        else reconfigureConnection { it.copy(selectedProfileId = next, selectedFolderId = id) }
    }

    private fun folderMember(saved: StoredState, id: String): String? {
        val folder = saved.groups.firstOrNull { it.id == id } ?: return null
        val members = saved.profiles.filter { it.groupId == id }.map { it.id }
        val current = saved.selectedProfileId?.takeIf { it in members && desiredConnection }
        return current ?: folder.connection.ranked(members, samples = memberHealth, nowMs = System.currentTimeMillis()).firstOrNull()
    }

    internal suspend fun quickSelect(id: String, folder: Boolean): QuickResult {
        val expected = connectGeneration.get()
        val ui = state.value
        val saved = ui.saved
        val member = if (folder) folderMember(saved, id) else saved.profiles.firstOrNull { it.id == id }?.id
        if (member == null) return QuickResult.Refused("Источник больше не доступен.")
        if (expertReserved.get()) return QuickResult.Refused("Выходами управляет Эксперт.")
        val initial = tunnel.state.value
        val status = ui.vpnStatus(initial)
        if (status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED) return QuickResult.Refused(status.text)
        if (switchBusy.get() || connectBusy.get()) return QuickResult.Refused("Уже выполняется переключение.")
        val folderId = id.takeIf { folder }
        val same = if (status == VpnStatus.OFF) saved.selectedProfileId == member else runningProfileId() == member
        if (same && saved.selectedFolderId == folderId) return QuickResult.Current
        val updated: (StoredState) -> StoredState = { it.copy(selectedProfileId = member, selectedFolderId = folderId) }
        val entersBoost = saved.groups.any { it.id == folderId && it.connection.boost.enabled }
        if ((same && !entersBoost) || status == VpnStatus.OFF) {
            return if (change(updated)) QuickResult.Selected else QuickResult.Refused(state.value.message)
        }
        simpleRestriction()?.let { return QuickResult.Refused(it) }
        val target = saved.profiles.first { it.id == member }
        if (DesktopStartup.needsElevation(updated(saved), WindowsElevation.isElevated) &&
            (target.modeOverride == RunMode.FULL_VPN.name || !DesktopStartup.needsElevation(saved, elevated = false))) {
            return QuickResult.Refused("Для VPN этого конфига нужны права администратора. Откройте настройки подключения LerNET и выберите режим VPN.")
        }
        val attempt = QuickAttempt(member)
        if (!reconfigureConnection(attempt, expected, updated))
            attempt.refuse("Не удалось начать переключение.")
        return attempt.await()
    }

    private fun recordMember(id: String, latencyMs: Long?) {
        val now = System.currentTimeMillis()
        memberHealth.compute(id) { _, last ->
            val streak = if (latencyMs == null) 0 else (last?.consecutiveSuccesses ?: 0) + 1
            app.lernet.config.model.MemberMeasurement(now, latencyMs, streak)
        }
    }

    fun switchMode(profile: StoredProfile?, mode: RunMode) {
        reconfigureConnection { saved ->
            saved.withMode(profile, mode)
        }
    }

    /** Persist the requested VPN mode before UAC starts a second process. */
    fun prepareVpnElevation(profile: StoredProfile?): Boolean = synchronized(connectLock) {
        advanceIntent()
        change { it.withMode(profile, RunMode.FULL_VPN) }
    }

    private fun StoredState.withMode(profile: StoredProfile?, mode: RunMode): StoredState =
        if (profile?.modeOverride != null && !SubscriptionFolders.owned(profile.subscriptionUrl)) copy(profiles = profiles.map {
            if (it.id == profile.id) it.copy(modeOverride = mode.name) else it
        }) else copy(mode = mode.name)

    fun clearModeOverride(profileId: String) {
        val profile = state.value.saved.profiles.firstOrNull { it.id == profileId } ?: return
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        reconfigureConnection { saved -> saved.copy(profiles = saved.profiles.map {
            if (it.id == profileId) it.copy(modeOverride = null) else it
        }) }
    }

    private fun reconfigureConnection(
        quick: QuickAttempt? = null, expected: Long? = null, update: (StoredState) -> StoredState,
    ): Boolean {
        if (!switchBusy.compareAndSet(false, true)) return false
        val ticket: Long
        val restart: Boolean
        synchronized(connectLock) {
            if (expected != null && connectGeneration.get() != expected) {
                switchBusy.set(false)
                quick?.refuse("Состояние сеанса изменилось.")
                return false
            }
            ticket = advanceIntent(quick)
            restart = !expertReserved.get() && tunnel.state.value.status in
                setOf(TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING)
        }

        fun applySelection() = synchronized(connectLock) {
            if (connectGeneration.get() != ticket) return@synchronized false
            if (restart) {
                desiredConnection = false
                check(tunnel.stop(waitForExit = true)) { "Не удалось остановить предыдущее подключение" }
            }
            if (!change(update)) {
                val reason = state.value.message.ifBlank { "Не удалось сохранить выбранный источник" }
                if (restart) error(reason)
                quick?.refuse(reason)
                return@synchronized false
            }
            if (restart || quick != null) connectInternal(resetFailover = true, quick = quick)
            true
        }

        if (!restart) {
            try { return applySelection() } finally { switchBusy.set(false) }
        }
        mutable.update { it.copy(busy = true, changingConnection = true, connectionError = null, message = "Переключаем подключение") }
        thread(name = "lernet-windows-switch", isDaemon = true) {
            try {
                applySelection()
            } catch (error: Exception) {
                val reason = app.lernet.engine.text.UserText.of(error, "Не удалось переключить подключение")
                quick?.refuse(reason)
                synchronized(connectLock) {
                    if (ticket == connectGeneration.get()) {
                        desiredConnection = false
                        releaseGuard()
                        reportConnectionError(reason)
                    }
                }
            } finally {
                switchBusy.set(false)
                if (!connectBusy.get()) mutable.update { it.copy(busy = false, changingConnection = false) }
            }
        }
        return true
    }

    fun rename(profileId: String, name: String) = change { saved ->
        val profile = saved.profiles.firstOrNull { it.id == profileId } ?: return@change saved
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@change saved
        saved.copy(profiles = saved.profiles.map { if (it.id == profileId) it.copy(name = name.trim()) else it })
    }

    fun moveProfile(profileId: String, delta: Int) = change { saved ->
        val profile = saved.profiles.firstOrNull { it.id == profileId } ?: return@change saved
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@change saved
        val indexes = saved.profiles.indices.filter { saved.profiles[it].groupId == profile.groupId }
        val current = indexes.indexOfFirst { saved.profiles[it].id == profileId }
        val target = current + delta
        if (current < 0 || target !in indexes.indices) return@change saved
        val list = saved.profiles.toMutableList()
        val from = indexes[current]
        val to = indexes[target]
        list[from] = saved.profiles[to]
        list[to] = saved.profiles[from]
        saved.copy(profiles = list)
    }

    fun dropProfile(profileId: String, targetProfileId: String?, targetGroupId: String?, afterTarget: Boolean) = change { saved ->
        val source = saved.profiles.firstOrNull { it.id == profileId } ?: return@change saved
        if (SubscriptionFolders.owned(source.subscriptionUrl) ||
            SubscriptionFolders.owned(saved.groups.firstOrNull { it.id == source.groupId }?.subscriptionUrl)) return@change saved
        val target = targetProfileId?.let { id ->
            saved.profiles.firstOrNull { it.id == id && it.id != profileId && !SubscriptionFolders.owned(it.subscriptionUrl) }
                ?: return@change saved
        }
        if (target == null && targetGroupId != null && saved.groups.none { it.id == targetGroupId }) return@change saved
        if (target != null && targetGroupId != null && target.groupId != targetGroupId) return@change saved
        val groupId = if (target != null) target.groupId else targetGroupId
        if (SubscriptionFolders.owned(saved.groups.firstOrNull { it.id == groupId }?.subscriptionUrl)) return@change saved
        val reordered = saved.profiles.filterNot { it.id == profileId }.toMutableList()
        val targetIndex = if (target != null) {
            reordered.indexOfFirst { it.id == target.id }.let { it + if (afterTarget) 1 else 0 }
        } else {
            reordered.indexOfLast { it.groupId == groupId }.let { if (it < 0) reordered.size else it + 1 }
        }
        reordered.add(targetIndex.coerceIn(0, reordered.size), source.copy(groupId = groupId))
        saved.copy(profiles = reordered)
    }

    fun duplicateProfile(profileId: String) = change { saved ->
        val source = saved.profiles.firstOrNull { it.id == profileId } ?: return@change saved
        val copyId = UUID.randomUUID().toString()
        val originalRules = saved.rules.filter { it.profileId == profileId }
        val ids = originalRules.associate { it.id to UUID.randomUUID().toString() }
        val copiedRules = originalRules.map { rule ->
            rule.copy(id = ids.getValue(rule.id), profileId = copyId,
                parentId = app.lernet.config.transfer.TransferCodec.remapParentId(rule.parentId, ids))
        }
        val owned = SubscriptionFolders.owned(source.subscriptionUrl)
        saved.copy(
            // The copy is the user's own config: a subscription refresh must never touch or remove it.
            profiles = saved.profiles + source.copy(id = copyId, name = source.name + " (копия)", subscriptionUrl = null,
                groupId = if (owned) null else source.groupId,
                canvasLayout = app.lernet.config.transfer.TransferCodec.remapCanvasLayout(source.canvasLayout, ids)),
            rules = saved.rules + copiedRules,
            rulePositions = saved.rulePositions + ids.mapNotNull { (old, fresh) ->
                saved.rulePositions[old]?.let { fresh to it }
            }.toMap(),
        )
    }

    /** Audit N14: the last deleted config can be brought back with «Отменить», as on Android. */
    data class DeletedProfile(
        val profile: StoredProfile,
        val index: Int,
        val rules: List<StoredRule>,
        val positions: Map<String, RulePosition>,
        val wasSelected: Boolean,
    )
    private val lastDeleted = MutableStateFlow<DeletedProfile?>(null)
    val deleted: StateFlow<DeletedProfile?> = lastDeleted

    fun undoDelete() {
        val item = lastDeleted.value ?: return
        lastDeleted.value = null
        change { saved ->
            if (saved.profiles.any { it.id == item.profile.id }) return@change saved
            val profiles = saved.profiles.toMutableList().apply { add(item.index.coerceIn(0, size), item.profile) }
            saved.copy(
                profiles = profiles,
                rules = saved.rules + item.rules,
                rulePositions = saved.rulePositions + item.positions,
                selectedProfileId = if (item.wasSelected) item.profile.id else saved.selectedProfileId,
            )
        }
    }

    fun dismissDeleted() { lastDeleted.value = null }

    fun delete(profileId: String) {
        val before = state.value.saved
        if (SubscriptionFolders.owned(before.profiles.firstOrNull { it.id == profileId }?.subscriptionUrl)) return
        before.profiles.indexOfFirst { it.id == profileId }.takeIf { it >= 0 }?.let { index ->
            val rules = before.rules.filter { it.profileId == profileId }
            val ids = rules.mapTo(HashSet()) { it.id }
            lastDeleted.value = DeletedProfile(before.profiles[index], index, rules,
                before.rulePositions.filterKeys { it in ids }, before.selectedProfileId == profileId)
        }
        if (state.value.saved.selectedProfileId == profileId) disconnect()
        change { saved ->
            val remaining = saved.profiles.filterNot { it.id == profileId }
            val removedIds = saved.rules.filter { it.profileId == profileId }.mapTo(HashSet()) { it.id }
            saved.copy(
                profiles = remaining,
                rules = saved.rules.filterNot { it.profileId == profileId },
                rulePositions = saved.rulePositions.filterKeys { it !in removedIds },
                selectedProfileId = if (saved.selectedProfileId == profileId) remaining.firstOrNull()?.id else saved.selectedProfileId,
            )
        }
    }

    fun setMode(mode: RunMode) = switchMode(null, mode)
    fun effectiveMode(profile: StoredProfile? = null): RunMode = DesktopRunMode.effective(
        profile?.modeOverride ?: state.value.saved.mode, WindowsElevation.isElevated,
    )
    fun showMessage(message: String) { mutable.update { it.copy(message = message) } }

    /** «Сохранить журнал»: both journal segments into one file the user chose; nothing is sent anywhere. */
    fun saveJournal(target: Path) {
        thread(name = "lernet-windows-save-journal", isDaemon = true) {
            runCatching {
                val temp = target.resolveSibling(target.fileName.toString() + ".tmp")
                Files.writeString(temp, tunnel.journalText(journalHeader()))
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }.onSuccess { mutable.update { it.copy(message = "Журнал сохранён: $target") } }
                .onFailure { error -> mutable.update { it.copy(message = app.lernet.engine.text.UserText.withReason("Не удалось сохранить журнал", error)) } }
        }
    }

    /** «Скопировать»: the lines shown on screen (already without secrets), with the same header. */
    fun journalForClipboard(): String =
        journalHeader() + "\n\n" + app.lernet.config.redact.SecretRedactor.redact(tunnel.state.value.logs.joinToString("\n"))

    private fun appVersion(): String = runCatching {
        DesktopController::class.java.getResourceAsStream("/lernet-version.txt")!!.bufferedReader().use { it.readText().trim() }
    }.getOrDefault("?")

    private fun journalHeader(): String =
        "LerNET ${appVersion()} для Windows · ядро sing-box-lx ${WindowsBoxProcess.PINNED_CORE_VERSION} · " +
            "${System.getProperty("os.name")} ${System.getProperty("os.version")} · ${java.time.OffsetDateTime.now()}"
    fun dismissConnectionError() { mutable.update { it.copy(connectionError = null) } }
    fun setHealthUrl(url: String) = change { it.copy(healthUrl = url.trim()) }
    fun setStrictRoute(enabled: Boolean) = change { it.copy(strictRoute = enabled) }

    /** Empty pair returns to random credentials; applies on the next connection. */
    fun setProxyCredentials(username: String, password: String): Boolean {
        val user = username.trim()
        val cleared = user.isEmpty() && password.isEmpty()
        if (!cleared && (!LocalProxyAccess.valid(user) || !LocalProxyAccess.valid(password))) return false
        val ok = change {
            it.copy(proxyUsername = if (cleared) "" else user, proxyPassword = if (cleared) "" else password)
        }
        if (ok) {
            tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.PROXY_CRED, DiagKind.EDGE, "outcome" to if (cleared) "cleared" else "set"))
        }
        return ok
    }
    fun setCrashGuard(enabled: Boolean) = change { it.copy(crashGuard = enabled) }

    /** «Запускать при входе в систему»; Windows' task follows the setting, a refusal is said on screen. */
    fun setAutostart(enabled: Boolean) = setAutostartForTest(enabled) { WindowsAutostart.sync(it) }
    fun setInterfaceScale(percent: Int) { change { it.copy(interfaceScale = percent.coerceIn(85, 150)) } }
    fun setReduceMotion(reduced: Boolean) { change { it.copy(reduceMotion = reduced) } }
    fun setEdgeAlert(enabled: Boolean) { change { it.copy(edgeAlert = enabled) } }

    internal fun setAutostartForTest(enabled: Boolean, sync: (Boolean) -> WindowsAutostart.Outcome) {
        if (!change { it.copy(autostart = enabled) }) return
        syncAutostart(sync)
    }

    /** At start and after the setting changes: make the Task Scheduler entry match. */
    fun syncAutostart(sync: (Boolean) -> WindowsAutostart.Outcome = { WindowsAutostart.sync(it) }) {
        val enabled = state.value.saved.autostart
        thread(name = "lernet-windows-autostart", isDaemon = true) {
            val outcome = sync(enabled)
            if (outcome is WindowsAutostart.Outcome.Failed) mutable.update { it.copy(message = outcome.message) }
        }
    }
    fun setDefaultDnsPolicy(policy: DnsPolicy) = change { it.copy(defaultDnsPolicy = policy.name) }
    fun setTlsRecordFragment(enabled: Boolean) = change { it.copy(tlsRecordFragment = enabled) }
    fun setRealityKeyShare(value: app.lernet.engine.compile.RealityKeyShare) = change { it.copy(realityKeyShare = value.storage) }
    /** Audit R3: names are kept as typed (Windows compares program names without case), sorted, no repeats. */
    fun setBypassApps(names: Collection<String>) = change { state ->
        state.copy(bypassApps = names.map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase).sortedBy(String::lowercase))
    }
    fun setJournalMaxMb(value: Int) = change { it.copy(journalMaxMb = value.coerceIn(1, 500)) }
    fun setTunMtu(value: Int) = change { it.copy(tunMtu = value.coerceIn(1280, 9000)) }
    fun setDirectDnsServer(value: String) = change { it.copy(directDnsServer = value.trim()) }
    fun setLogLevel(level: String) = change { it.copy(logLevel = level) }

    /** «Один канал»: XHTTP carries everything over one connection instead of two. */
    fun setXmuxSingleChannel(enabled: Boolean) = change {
        it.copy(xmuxChannels = if (enabled) XhttpMode.SINGLE_CHANNEL else XhttpMode.DEFAULT_CHANNELS)
    }

    fun updateProfile(profile: StoredProfile, expected: StoredProfile? = null): Boolean = synchronized(this) {
        val current = mutable.value.saved.profiles.firstOrNull { it.id == profile.id }
        val error = when {
            current == null -> "Конфиг уже удалён."
            SubscriptionFolders.owned(current.subscriptionUrl) -> "Конфиг подписки доступен для чтения."
            expected != null && current.withEditorFields(expected) != current ->
                "Конфиг изменился во время редактирования. Откройте его заново."
            else -> null
        }
        if (error != null) {
            mutable.update { it.copy(message = error) }
            false
        } else change { saved ->
            saved.copy(profiles = saved.profiles.map { if (it.id == profile.id) it.withEditorFields(profile) else it })
        }
    }

    private fun StoredProfile.withEditorFields(other: StoredProfile) = copy(
        name = other.name, outbounds = other.outbounds, selectedOutboundId = other.selectedOutboundId,
        dnsJson = other.dnsJson, extensionsJson = other.extensionsJson, dnsPolicy = other.dnsPolicy,
        modeOverride = other.modeOverride,
    )

    fun addGroup(name: String) = change {
        it.copy(groups = it.groups + StoredGroup(UUID.randomUUID().toString(), name.trim()))
    }
    fun setGroup(profileId: String, groupId: String?) = dropProfile(profileId, null, groupId, false)
    fun reorderGroup(groupId: String, targetId: String, after: Boolean) = change { saved ->
        val source = saved.groups.firstOrNull { it.id == groupId } ?: return@change saved
        val target = saved.groups.firstOrNull { it.id == targetId && it.id != groupId } ?: return@change saved
        val reordered = saved.groups.filterNot { it.id == source.id }.toMutableList()
        val index = reordered.indexOfFirst { it.id == target.id }
        reordered.add((index + if (after) 1 else 0).coerceIn(0, reordered.size), source)
        saved.copy(groups = reordered)
    }
    fun setGroupSwap(groupId: String, enabled: Boolean) = change { saved ->
        saved.copy(groups = saved.groups.map { if (it.id == groupId) it.copy(autoSwap = enabled) else it })
    }
    fun setFolderConnection(id: String, autoSwap: Boolean, policy: app.lernet.config.model.FolderConnection) = change { saved ->
        saved.copy(groups = saved.groups.map { if (it.id == id) it.copy(autoSwap = autoSwap, connection = policy) else it })
    }
    fun renameGroup(groupId: String, name: String) = change { saved ->
        saved.copy(groups = saved.groups.map { if (it.id == groupId) it.copy(name = name.trim()) else it })
    }
    fun deleteGroup(groupId: String) {
        val group = state.value.saved.groups.firstOrNull { it.id == groupId }
        val owned = SubscriptionFolders.owned(group?.subscriptionUrl)
        if (owned) {
            val memberIds = state.value.saved.profiles.filter {
                it.groupId == groupId || it.subscriptionUrl == group?.subscriptionUrl
            }.map { it.id }.toSet()
            if (state.value.saved.selectedProfileId in memberIds) disconnect()
        }
        val removed = change { saved ->
            val current = saved.groups.firstOrNull { it.id == groupId } ?: return@change saved
            if (SubscriptionFolders.owned(current.subscriptionUrl)) {
                val memberIds = saved.profiles.filter {
                    it.groupId == groupId || it.subscriptionUrl == current.subscriptionUrl
                }.map { it.id }.toSet()
                val removedRuleIds = saved.rules.filter { it.profileId in memberIds || it.profileId == "grp_$groupId" }
                    .mapTo(HashSet()) { it.id }
                saved.copy(
                    groups = saved.groups.filterNot { it.id == groupId },
                    profiles = saved.profiles.filterNot { it.id in memberIds },
                    rules = saved.rules.filterNot { it.id in removedRuleIds },
                    rulePositions = saved.rulePositions.filterKeys { it !in removedRuleIds },
                    selectedProfileId = if (saved.selectedProfileId in memberIds) {
                        saved.profiles.firstOrNull { it.id !in memberIds }?.id
                    } else {
                        saved.selectedProfileId
                    },
                )
            } else {
                val removedIds = saved.rules.filter { it.profileId == "grp_$groupId" }.mapTo(HashSet()) { it.id }
                saved.copy(
                    groups = saved.groups.filterNot { it.id == groupId },
                    profiles = saved.profiles.map { if (it.groupId == groupId) it.copy(groupId = null) else it },
                    rules = saved.rules.filterNot { it.id in removedIds },
                    rulePositions = saved.rulePositions.filterKeys { it !in removedIds },
                )
            }
        }
        if (removed && owned) {
            group?.subscriptionUrl?.takeIf(SubscriptionFolders::owned)?.let { subscriptionBook.forget(it) }
        }
    }

    data class RuleDraft(
        val baseline: List<StoredRule>, val rules: List<StoredRule>,
        val baselineLayout: Map<String, PolicyCanvasPoint>, val layout: Map<String, PolicyCanvasPoint>,
        val baselineExtras: Map<String, PolicyCanvasPoint> = emptyMap(), val extras: Map<String, PolicyCanvasPoint> = baselineExtras,
    ) {
        val dirty get() = rules != baseline || layout != baselineLayout || extras != baselineExtras
    }
    private val routeDrafts = mutableMapOf<String, RuleDraft>()
    fun routeDraft(ownerId: String): RuleDraft = synchronized(routeDrafts) {
        routeDrafts[ownerId] ?: run {
            val saved = state.value.saved
            val rules = saved.rules.filter { it.profileId == ownerId }
            val layout = VpnRuleLayout.read(saved, ownerId)
            RuleDraft(rules, rules, layout, layout, VpnRuleLayout.extras(saved, ownerId))
        }
    }
    fun keepRuleDraft(ownerId: String, draft: RuleDraft) {
        synchronized(routeDrafts) { if (draft.dirty) routeDrafts[ownerId] = draft else routeDrafts.remove(ownerId) }
    }
    fun clearRuleDraft(ownerId: String) {
        synchronized(routeDrafts) { routeDrafts.remove(ownerId) }
    }
    fun commitRuleDraft(ownerId: String, edit: RuleDraft): Boolean {
        synchronized(this) {
            val saved = state.value.saved
            if (saved.profiles.none { it.id == ownerId } && saved.groups.none { "grp_" + it.id == ownerId }) {
                mutable.update { it.copy(message = "Конфиг или папка удалены. Маршруты не сохранены.") }
                return false
            }
            val current = saved.rules.filter { it.profileId == ownerId }
            val layoutChanged = edit.layout != edit.baselineLayout
            val extrasChanged = edit.extras != edit.baselineExtras
            if (current != edit.baseline || (layoutChanged && VpnRuleLayout.read(saved, ownerId) != edit.baselineLayout) ||
                (extrasChanged && VpnRuleLayout.extras(saved, ownerId) != edit.baselineExtras)) {
                mutable.update { it.copy(message = "Маршруты изменились в другом окне. Черновик не сохранён.") }
                return false
            }
            val draft = edit.rules
            if (draft.any { it.profileId != ownerId } || draft.map { it.id }.distinct().size != draft.size) {
                mutable.update { it.copy(message = "Черновик содержит некорректные правила.") }
                return false
            }
            return change { saved ->
                val all = saved.rules.filterNot { it.profileId == ownerId } + draft
                val result = saved.copy(rules = all, rulePositions = saved.rulePositions.filterKeys { id -> all.any { it.id == id } })
                if (layoutChanged || extrasChanged) VpnRuleLayout.write(result, ownerId, edit.layout, edit.extras.takeIf { extrasChanged }) else result
            }
        }
    }

    fun preview(profileId: String? = state.value.saved.selectedProfileId, draftProfile: StoredProfile? = null,
                draftRules: List<StoredRule>? = null, draftOwnerId: String? = null): AssembledConfig =
        previewSaved(state.value.saved, profileId, draftProfile, draftRules, draftOwnerId)

    private fun previewSaved(source: StoredState, profileId: String?, draftProfile: StoredProfile? = null,
                             draftRules: List<StoredRule>? = null, draftOwnerId: String? = null,
                             userProxy: LocalProxyAccess? = null, appProxy: LocalProxyAccess? = null,
                             allowBoost: Boolean = true): AssembledConfig {
        val saved = if (draftRules != null && draftOwnerId != null) source.copy(
            rules = source.rules.filterNot { it.profileId == draftOwnerId } + draftRules
        ) else source
        val profile = draftProfile ?: saved.profiles.firstOrNull { it.id == profileId }
            ?: return AssembledConfig("", "", listOf("Выберите конфиг"))
        val outbound = profile.selectedOutbound
            ?: return AssembledConfig("", "", listOf("В конфиге нет подходящего сервера"))
        val rules = DesktopRouteTree.executableRules(routingRules(saved, profile), "else-${profile.id}")
        val compiled = RouteCompiler.compile(rules, RoutePlatform.WINDOWS)
        val ruleSetDir = store.workDirectory().resolve("rule-set")
        val boost = saved.groups.firstOrNull {
            allowBoost && it.id == saved.selectedFolderId && it.id == profile.groupId && it.connection.boost.enabled
        }?.let { folder ->
            val members = saved.profiles.filter { it.groupId == folder.id }.mapNotNull { member ->
                member.selectedOutbound?.let { BoostMember(member.id, it) }
            }
            BoostRequest(folder.id, folder.connection.boost, folder.connection.countries, profile.id, members,
                store.workDirectory().resolve("boost-routes").toString())
        }
        val assembled = ConfigAssembler.assemble(
            outbound = outbound,
            compiledRoute = compiled,
            mode = DesktopRunMode.effective(profile.modeOverride ?: saved.mode, WindowsElevation.isElevated),
            logLevel = saved.logLevel,
            dnsJson = profile.dnsJson,
            dnsPolicy = runCatching {
                DnsPolicy.valueOf(if (profile.dnsPolicy == "SYSTEM") saved.defaultDnsPolicy else profile.dnsPolicy)
            }.getOrDefault(DnsPolicy.DEFAULT),
            ruleSetDirectory = ruleSetDir.toString(),
            defaults = saved.engineDefaults(),
            platform = EnginePlatform.WINDOWS,
            userProxy = userProxy,
            appProxy = appProxy,
            boost = boost,
        )
        return if (assembled.isValid) assembled.copy(json = coreApi.inject(assembled.json),
            guardedSiteJson = assembled.guardedSiteJson?.let(coreApi::inject)) else assembled
    }

    private fun ruleMatch(rule: StoredRule) = RuleMatch(
        apps = rule.apps,
        domains = rule.domains,
        domainSuffixes = rule.domainSuffixes,
        ipCidrs = rule.cidrs,
        geoip = rule.countries,
        processes = rule.processes,
    )

    private fun routingRules(saved: StoredState, profile: StoredProfile): List<StoredRule> {
        val groupOwner = profile.groupId?.let { "grp_$it" }
        return saved.rules.filter { it.profileId == (groupOwner ?: profile.id) }
    }

    fun connect() {
        val saved = state.value.saved
        val folder = saved.groups.firstOrNull { it.id == saved.selectedFolderId }
        if (folder != null && !desiredConnection) {
            val eligible = saved.profiles.filter { it.groupId == folder.id }.map { it.id }
            val next = folder.connection.ranked(eligible, samples = memberHealth, nowMs = System.currentTimeMillis()).firstOrNull()
            if (next == null) { reportConnectionError("В выбранной папке нет конфигов"); return }
            if (next != saved.selectedProfileId && !change { it.copy(selectedProfileId = next) }) return
        }
        sessionMarks.vpnWanted()
        synchronized(connectLock) {
            if (expertReserved.get()) advanceIntent()
        }
        connectInternal(resetFailover = true)
    }

    /** All intent changes share connectLock with stop, launch admission, and the health acknowledgement. */
    private fun advanceIntent(quick: QuickAttempt? = null, reason: String = "Состояние сеанса изменилось."): Long {
        if (pendingQuick !== quick) pendingQuick?.refuse(reason)
        pendingQuick = quick
        boostRuntime.detach()
        return connectGeneration.incrementAndGet()
    }

    private fun startBoost(connection: WindowsSimpleConnection) {
        connection.boostPause?.let {
            boostRuntime.reportPaused(it)
            return
        }
        val plan = connection.boost ?: return
        fun owns(): Boolean {
            val observed = tunnel.state.value
            return wantsSession(connection.intentGeneration) && observed.status == TunnelStatus.RUNNING &&
                observed.attemptId == connection.nativeAttempt
        }
        boostRuntime.attach(connection, plan, BoostAccess(
            ownsSession = ::owns,
            enabled = {
                val saved = state.value.saved
                saved.selectedFolderId == plan.folderId && saved.groups.any { it.id == plan.folderId && it.connection.boost.enabled }
            },
            network = { boostNetwork },
            probe = { candidate, url ->
                if (!owns() || candidate.handshake?.let { handshakeBudget.tryTake(it, System.currentTimeMillis()) } == false) null
                else coreApi.probeBoost(candidate.tag, url, 5_000)
            },
            select = { selector, tag -> synchronized(connectLock) { owns() && coreApi.selectBoost(selector, tag) } },
            traffic = {
                if (diagnostics.value.error.isNotEmpty()) emptyList()
                else mutableHistory.value.mapNotNull { flow ->
                    val outbound = flow.chains.singleOrNull() ?: return@mapNotNull null
                    BoostTraffic.userHttps(flow.id, flow.host, flow.port, flow.network, flow.inbound, outbound,
                        flow.startedAt, flow.lastSeenAt.takeUnless { flow.active }, flow.upload, flow.download)
                }
            },
        ))
    }

    private fun wantsSession(ticket: Long) = desiredConnection && !expertReserved.get() && connectGeneration.get() == ticket

    private fun connectInternal(resetFailover: Boolean, holdOnError: Boolean = false, expectedGeneration: Long? = null,
                                quick: QuickAttempt? = null) {
        fun reject(reason: String) {
            quick?.refuse(reason)
            reportConnectionError(reason)
        }
        simpleRestriction()?.let { reject(it); return }
        if (expertReserved.get()) {
            reject("Устройством управляет Эксперт. Остановите его перед включением обычного VPN.")
            return
        }
        if (loaded.isFailure) {
            reject("Файл конфигов повреждён. Сохранение отключено до восстановления данных.")
            return
        }
        if (!connectBusy.compareAndSet(false, true)) {
            quick?.refuse("Уже выполняется подключение.")
            return
        }
        if (tunnel.state.value.status in setOf(TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING, TunnelStatus.STOPPING) ||
            tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED) {
            quick?.refuse("Предыдущее подключение ещё не остановлено.")
            connectBusy.set(false)
            return
        }
        if (resetFailover) {
            // The user's own start: a fresh series. Resting configs stay resting (they are not the user's pick).
            recoveryAttempt.set(0)
            silentRounds.set(0)
        }
        val ticket = synchronized(connectLock) {
            if (expectedGeneration != null && !wantsSession(expectedGeneration)) {
                connectBusy.set(false)
                return
            }
            if (expertReserved.get()) {
                connectBusy.set(false)
                reject("Устройством управляет Эксперт. Остановите его перед включением обычного VPN.")
                return
            }
            desiredConnection = true
            advanceIntent(quick)
        }
        updateAppTraffic()
        val savedAtStart = state.value.saved
        val profileAtStart = savedAtStart.profiles.firstOrNull { it.id == savedAtStart.selectedProfileId }
        mutable.update { it.copy(busy = true, changingConnection = true, recoveryPending = false, waitingForNetwork = false, message = "Готовим подключение",
            reachability = TunnelReachability.UNCHECKED, healthMessage = "", tunnelLatencyMs = null, connectionError = null,
            tried = it.tried.takeUnless { resetFailover }, hold = it.hold.takeUnless { resetFailover }) }
        thread(name = "lernet-windows-connect", isDaemon = true) {
            var routeErrorOwner: String? = null
            try {
                val userProxy = LocalProxyAccess.forUserProxy(savedAtStart.proxyUsername, savedAtStart.proxyPassword)
                val appProxy = LocalProxyAccess.random(freeLoopbackPort())
                fun assemble(allowBoost: Boolean) = previewSaved(savedAtStart, profileAtStart?.id,
                    userProxy = userProxy, appProxy = appProxy, allowBoost = allowBoost)
                val proposed = assemble(true)
                if (!proposed.isValid) {
                    routeErrorOwner = profileAtStart?.groupId?.let { "grp_$it" } ?: profileAtStart?.id
                }
                check(proposed.isValid) { proposed.errors.joinToString("; ") }
                observeEndpointRoute(profileAtStart)
                // The path check sends packets past the VPN: only the «Проверить путь» button starts it.
                prepareRuleSets()
                tunnel.journalMaxMb = savedAtStart.journalMaxMb
                val path = synchronized(coreInstallLock) { coreExecutable(store.workDirectory()) }
                val assembled = proposed.checkOptionalRoutes({
                    proposed.boost?.prepareAutomaticRoutes() != false
                }, { tunnel.acceptsCompiledConfig(path, it) }) { assemble(false) }
                check(assembled.isValid) { assembled.errors.joinToString("; ") }
                assembled.notes.forEach(tunnel::logDiagnostic)
                assembled.boostNote?.let(tunnel::logDiagnostic)
                synchronized(connectLock) {
                    synchronized(this) {
                        if (connectGeneration.get() != ticket || expertReserved.get()) return@thread
                        simpleRestriction()?.let { error(it) }
                        check(state.value.saved == savedAtStart) { "Настройки изменились во время подготовки. Повторите подключение." }
                        check(tunnel.stop(waitForExit = true)) { "Не удалось остановить предыдущее подключение" }
                        val launch = WindowsLaunchSnapshot(path, assembled.json, quick)
                        val profile = checkNotNull(profileAtStart)
                        val runMode = DesktopRunMode.effective(profile.modeOverride ?: savedAtStart.mode, WindowsElevation.isElevated)
                        // Close Windows outside LerNET before the core exists, and keep it closed across restarts.
                        if (runMode == RunMode.FULL_VPN && savedAtStart.crashGuard) {
                            showGuard(simpleGuard.engage(path.toAbsolutePath().toString()))
                        } else {
                            releaseGuard()
                        }
                        mutable.update { it.copy(localProxy = assembled.userProxy.takeIf { runMode == RunMode.PROXY }) }
                        activeAppProxy = assembled.appProxy
                        updateAppTraffic()
                        keyOf(profile)?.let { handshakeBudget.record(it, System.currentTimeMillis()) }
                        lastRestartAt = System.currentTimeMillis()
                        val nativeAttempt = tunnel.start(launch)
                        activeSimpleConnection = WindowsSimpleConnection(launch, profile.id, runMode, savedAtStart, ticket, nativeAttempt,
                            assembled.boost, assembled.boostPause)
                    }
                }
                mutable.update { it.copy(message = "Запускаем VPN") }
            } catch (error: Exception) {
                if (connectGeneration.get() == ticket) {
                    val reason = app.lernet.engine.text.UserText.of(error, "Не удалось запустить VPN")
                    quick?.refuse(reason)
                    if (holdOnError && desiredConnection && !expertReserved.get()) {
                        // A recovery/failover start failed while the VPN is wanted: keep Windows closed and retry.
                        tunnel.logDiagnostic("Повторный запуск не удался: $reason")
                        scheduleRecovery(reason, ticket)
                    } else {
                        desiredConnection = false
                        activeAppProxy = null
                        releaseGuard()
                        updateAppTraffic()
                        reportConnectionError(reason, routeErrorOwner)
                    }
                }
            } finally {
                connectBusy.set(false)
                mutable.update { it.copy(busy = false, changingConnection = false) }
            }
        }
    }

    private val recoveryAttempt = java.util.concurrent.atomic.AtomicInteger()

    /** Retries the wanted connection after a growing random pause; the guard (if on) keeps the network closed meanwhile. */
    private fun scheduleRecovery(reason: String, ticket: Long) {
        if (!wantsSession(ticket)) return
        val timer = recoveryTimer.reserve(ticket) ?: return
        val attempt = recoveryAttempt.incrementAndGet()
        val rounds = silentRounds.get()
        val pause = SimpleRecovery.pauseMs(attempt, rounds, activeBudgetWait())
        val tag = if (attempt > SimpleRecovery.QUICK_ATTEMPTS || rounds > 0) "recheck" else "core-failed"
        tunnel.logDiagnostic(RestartLog.line(tag, attempt, pause))
        val hold = if (rounds >= SimpleRecovery.ALL_SILENT_ROUNDS) LinkHold.ALL_SILENT else null
        mutable.update {
            it.copy(
                message = hold?.let { h -> LinkJudge.holdMessage(h, RecheckJitter.label(pause)) }
                    ?: SimpleRecovery.message(simpleGuard.isEngaged(), pause, reason),
                hold = hold, recoveryPending = true,
            )
        }
        timer.dueAt.updateAndGet { minOf(it, System.currentTimeMillis() + pause) }
        thread(name = "lernet-windows-retry", isDaemon = true) {
            // Sleeps in short steps: a network change may bring the retry forward (see onNetworkChanged).
            while (wantsSession(ticket) && System.currentTimeMillis() < timer.dueAt.get()) {
                try {
                    Thread.sleep((timer.dueAt.get() - System.currentTimeMillis()).coerceIn(1L, 500L))
                } catch (_: InterruptedException) {
                    return@thread
                }
            }
            if (recoveryTimer.consume(timer) && wantsSession(ticket) &&
                tunnel.state.value.status in setOf(TunnelStatus.FAILED, TunnelStatus.STOPPED)) {
                connectInternal(resetFailover = false, holdOnError = true, expectedGeneration = ticket)
            }
        }
    }

    private fun releaseGuard() {
        simpleGuard.release()
        mutable.update { it.copy(guardProblem = null, localProxy = null) }
    }

    private fun showGuard(status: SimpleGuardStatus) {
        guardProblemText(status)?.let { shown ->
            // The technical reason goes only to the journal; the screen gets a plain sentence.
            tunnel.logDiagnostic(SecurityTexts.GUARD_JOURNAL_PREFIX + (status as SimpleGuardStatus.Unavailable).reason)
            mutable.update { it.copy(guardProblem = shown) }
        } ?: mutable.update { it.copy(guardProblem = null) }
    }

    private fun reportConnectionError(message: String, routeOwnerId: String? = null) {
        tunnel.logDiagnostic("Подключение не запущено: $message")
        mutable.update { it.copy(message = message, connectionError = ConnectionError(message, routeOwnerId)) }
    }

    /** The block detector proves nothing: hold the connection and ask for one tunnel check (same as Android). */
    private fun onBlockingSuspected(sign: BlockingSign) {
        tunnel.logDiagnostic(BlockingDetector.message(sign))
        if (!desiredConnection) return
        holdJammed()
        hintRequest.set(true)
    }

    private fun holdJammed() {
        mutable.update {
            if (it.hold == LinkHold.ALL_SILENT) {
                it
            } else {
                it.copy(
                    healthMessage = LinkJudge.holdMessage(LinkHold.JAMMED), hold = LinkHold.JAMMED,
                )
            }
        }
    }

    /**
     * The physical network changed (same as Android): resting configs may be tried again, rounds counted
     * on the old network are forgotten, and a retry that waits out a long pause starts in a second.
     */
    private fun onNetworkChanged(now: Long, running: Boolean) {
        WindowsTunnelHealth.drop()
        networkChangedAt = now
        penalties.onNetworkChanged(now)
        backupHealth.clear()
        memberHealth.clear()
        backupRotation.reset()
        synchronized(blockingDetector) { blockingDetector.reset() }
        silentRounds.set(0)
        mutable.update { it.copy(hold = null, waitingForNetwork = false) }
        val due = recoveryTimer.pending?.dueAt ?: return
        if (running) return
        due.updateAndGet { minOf(it, now + NETWORK_RETURN_RETRY_MS) }
        mutable.update { it.copy(message = "Сеть изменилась · переподключаемся") }
    }

    /** Replies came back through the config: it works, whatever was suspected before. */
    private fun onConfigWorks(profileId: String) {
        recoveryAttempt.set(0)
        silentRounds.set(0)
        penalties.clear(profileId)
        mutable.update { it.copy(hold = null) }
    }

    private fun keyOf(profile: StoredProfile?): HandshakeKey? =
        profile?.selectedOutbound?.singBoxJson?.let(HandshakeKey::fromOutboundJson)

    private fun activeProfileKey(): HandshakeKey? = state.value.saved.let { saved ->
        keyOf(saved.profiles.firstOrNull { it.id == saved.selectedProfileId })
    }

    private fun takeActiveBudget(): Boolean =
        activeProfileKey()?.let { handshakeBudget.tryTake(it, System.currentTimeMillis()) } ?: true

    /**
     * Waits until the handshake budget allows one more connection ([key]'s server, or the active one
     * when null) and takes it. Meanwhile the check of [profileId] says how long, refreshed every second
     * (see BudgetNotice). False when the check was replaced by a newer one or the wait was interrupted.
     */
    private fun awaitBudgetShowing(profileId: String, ticket: Long, key: HandshakeKey?): Boolean {
        fun show(waitMs: Long?) = mutable.update { ui ->
            val probe = ui.probes[profileId]
            if (probe != null &&
                probeTickets[profileId] == ticket
            ) {
                ui.copy(probes = ui.probes + (profileId to probe.copy(budgetWaitMs = waitMs)))
            } else {
                ui
            }
        }
        var taken = false
        while (!taken) {
            val budgetKey = key ?: activeProfileKey()
            val now = System.currentTimeMillis()
            taken = budgetKey == null || handshakeBudget.tryTake(budgetKey, now)
            if (!taken) {
                if (probeTickets[profileId] != ticket) return false
                val wait = handshakeBudget.waitMs(checkNotNull(budgetKey), now)
                show(wait)
                try {
                    Thread.sleep(wait.coerceIn(200L, 1_000L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }
        show(null)
        return true
    }

    private fun activeBudgetWait(): Long =
        activeProfileKey()?.let { handshakeBudget.waitMs(it, System.currentTimeMillis()) } ?: 0L

    /** Folder configs that may be tried now: same folder with auto-switch, not this one, not resting. */
    private fun freeCandidates(saved: StoredState, failedId: String): List<StoredProfile> {
        val failed = saved.profiles.firstOrNull { it.id == failedId } ?: return emptyList()
        val folder = saved.groups.firstOrNull { it.id == failed.groupId && it.autoSwap } ?: return emptyList()
        val now = System.currentTimeMillis()
        val eligible = saved.profiles.filter { it.groupId == failed.groupId && !penalties.isResting(it.id, now) }.associateBy { it.id }
        return folder.connection.ranked(eligible.keys.toList(), failedId, memberHealth, now).mapNotNull(eligible::get)
    }

    private fun msSinceNetworkChange(): Long =
        networkChangedAt.let { if (it == 0L) Long.MAX_VALUE else System.currentTimeMillis() - it }

    /** Same rule as Android: a failed core switches on its second failure in a row, or after the quick tries. */
    private fun coreFailureSwitches(failedId: String, attempt: Int): Boolean {
        val hasFree = freeCandidates(state.value.saved, failedId).isNotEmpty()
        if (!hasFree) return false
        if (attempt > SimpleRecovery.QUICK_ATTEMPTS) return true
        val networkUp = runCatching { WindowsPhysicalNetwork.select() }.isSuccess
        return LinkJudge.decide(networkUp, LinkFailure.ENGINE_ERROR, attempt, msSinceNetworkChange(), hasFree) == LinkDecision.SWITCH_NOW
    }

    /** Nothing answered this round while the core runs: hold, count the round, look again later (same as Android). */
    private fun silentRound(failedId: String, detail: String, ticket: Long) {
        if (!wantsSession(ticket)) return
        val rounds = silentRounds.incrementAndGet()
        val hold = if (rounds >= LinkJudge.ALL_SILENT_ROUNDS) LinkHold.ALL_SILENT else LinkHold.JAMMED
        val now = System.currentTimeMillis()
        if (rounds == LinkJudge.STALE_CORE_ROUND && now - lastRestartAt >= LinkJudge.STALE_CORE_GAP_MS && desiredConnection) {
            // A core that kept a broken pool is started once more, at most every 10 min.
            tunnel.logDiagnostic(RestartLog.line("stale-core", rounds, 0L, "profile=$failedId"))
            mutable.update { it.copy(hold = hold, healthMessage = LinkJudge.holdMessage(hold)) }
            val next = synchronized(connectLock) {
                if (!wantsSession(ticket)) return
                if (!tunnel.stop(waitForExit = true)) return
                advanceIntent()
            }
            connectInternal(resetFailover = false, holdOnError = true, expectedGeneration = next)
            return
        }
        val delay = SilentNetworkBackoff.delayMs(rounds)
        tunnel.logDiagnostic("hold: core and live connections kept, next look in ${delay}ms · $detail")
        holdRequest.set(delay)
        mutable.update { it.copy(hold = hold, healthMessage = LinkJudge.holdMessage(hold, RecheckJitter.label(delay))) }
    }

    /**
     * Same rule as Android (shared LinkJudge): no network → keep the tunnel and wait;
     * live network and a dead config → switch at once; otherwise let the next check retry.
     */
    private fun actOnLinkFailure(ticket: Long, failedId: String, failure: LinkFailure, failures: Int, detail: String) {
        if (!wantsSession(ticket)) return
        val saved = state.value.saved
        val profile = saved.profiles.firstOrNull { it.id == failedId } ?: return
        val hasAlternative = freeCandidates(saved, profile.id).isNotEmpty()
        val networkUp = runCatching { WindowsPhysicalNetwork.select() }.isSuccess
        if (!wantsSession(ticket)) return
        val since = msSinceNetworkChange()
        when (LinkJudge.decide(networkUp, failure, failures, since, hasAlternative)) {
            LinkDecision.WAIT_FOR_NETWORK ->
                // A failed probe is not evidence that ingress is dead: keep the guard and routes.
                mutable.update { it.copy(healthMessage = LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK), waitingForNetwork = true) }
            LinkDecision.HOLD -> if (since in 0 until LinkJudge.SETTLE_MS) {
                // The network appeared a moment ago: nothing is blamed on the config yet.
                holdJammed()
                holdRequest.set(LinkJudge.SETTLE_RECHECK_MS)
            } else {
                penalties.fail(failedId, System.currentTimeMillis())
                silentRound(failedId, detail, ticket)
            }
            LinkDecision.SWITCH_NOW -> {
                // The core and its live connections stay until a checked replacement answered.
                penalties.fail(failedId, System.currentTimeMillis())
                holdJammed()
                mutable.update { it.copy(healthMessage = LinkJudge.message(LinkDecision.SWITCH_NOW)) }
                if (!tryFailover(failedId, ticket)) silentRound(failedId, "$detail · другой рабочий конфиг в папке не найден", ticket)
            }
            LinkDecision.RETRY_SAME ->
                mutable.update { it.copy(healthMessage = "$detail · повторим проверку соединения") }
        }
    }

    /**
     * One folder backup per random 45 s – 5 min. Dials that backup directly (outside the live
     * tunnel): a CONNECT through the active path would say nothing about it. Uses the candidate's
     * handshake budget, never the active tunnel's.
     */
    private fun checkOneBackup() {
        if (tunnel.state.value.status != TunnelStatus.RUNNING) return
        val saved = state.value.saved
        val current = saved.profiles.firstOrNull { it.id == saved.selectedProfileId } ?: return
        if (saved.groups.none { it.id == current.groupId && it.autoSwap }) return
        val members = saved.profiles.filter { it.groupId == current.groupId }.map { it.id }
        val id = backupRotation.next(members, current.id) ?: return
        val profile = saved.profiles.firstOrNull { it.id == id } ?: return
        val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access
        val route = BackupReach.route(access != null, EndpointProbe.isTcp(profile), userAsked = false)
        when (route) {
            ReachRoute.SKIP -> return // Must not takeActiveBudget() on a no-op.
            ReachRoute.TUNNEL -> {
                // Legacy: BackupReach no longer returns TUNNEL. Kept so a wrong call cannot NPE.
                if (access == null || !takeActiveBudget()) return
                val result = EndpointProbe.checkThroughTunnel(profile, access, timeoutMs = 8_000)
                backupHealth[id] = BackupHealth(result.latencyMs != null, result.latencyMs, System.currentTimeMillis(), throughTunnel = true)
            }
            ReachRoute.DIRECT -> {
                if (!takeCandidateBudget(profile)) return
                // Plain TCP reachability (same gentle «До сервера» as LinkCheck), not a live-tunnel CONNECT.
                val result = EndpointProbe.check(profile, timeoutMs = 8_000, tlsHandshake = false)
                backupHealth[id] = BackupHealth(result.latencyMs != null, result.latencyMs, System.currentTimeMillis(), throughTunnel = false)
            }
        }
    }

    /**
     * Looks for a folder config that passes a real check (a second core makes a request through it), one at a
     * time with a random gap and within each server's handshake budget. Resting configs are skipped; a candidate
     * that did not answer rests. The caller has already marked [failedProfileId] as failed.
     */
    private fun tryFailover(failedProfileId: String, ticket: Long): Boolean {
        val saved = state.value.saved
        val failed = saved.profiles.firstOrNull { it.id == failedProfileId } ?: return false
        val group = saved.groups.firstOrNull { it.id == failed.groupId && it.autoSwap } ?: return false
        val unordered = freeCandidates(saved, failedProfileId)
        // Backups verified by the background checks go first: the switch takes seconds.
        val nowForSelection = System.currentTimeMillis()
        val verifiedOrder = BackupHealth.order(unordered.map { it.id }, backupHealth, nowForSelection)
        val order = if (group.connection == app.lernet.config.model.FolderConnection()) verifiedOrder
            else group.connection.ranked(unordered.map { it.id }, failedProfileId, memberHealth, nowForSelection)
        val candidates = order.mapNotNull { id -> unordered.firstOrNull { it.id == id } }
        val attempts = mutableListOf(
            FailoverAttempt(failed.name, state.value.probes[failed.id]?.let(::attemptReason) ?: "нет ответа", System.currentTimeMillis()),
        )
        for ((index, candidate) in candidates.withIndex()) {
            // Sequential with a random pause, the same rule as on Android: no burst of handshakes.
            if (index > 0) runCatching { Thread.sleep(LinkJudge.candidateGapMs()) }
            if (!wantsSession(ticket)) return false
            if (!takeCandidateBudget(candidate)) continue
            // One TLS handshake per budget slot, as on Android: a plain TCP connect (no SNI) to see the server,
            // then the one real handshake — a request through it by the second core.
            val tcp = EndpointProbe.check(candidate, timeoutMs = LinkCheck.TIMEOUT_MS, tlsHandshake = false)
            if (!wantsSession(ticket)) return false
            val outbound = checkOutbound(candidate, saved)
            if (!wantsSession(ticket)) return false
            val probe = tcp.copy(tunnelLatencyMs = outbound.latencyMs, tunnelMessage = outbound.message)
            recordMember(candidate.id, outbound.latencyMs)
            mutable.update { it.copy(probes = it.probes + (candidate.id to probe)) }
            if (probe.tunnelLatencyMs != null) {
                val next = synchronized(connectLock) {
                    if (!wantsSession(ticket) || state.value.saved != saved) return false
                    if (!tunnel.stop(waitForExit = true)) return false
                    if (!change { it.copy(selectedProfileId = candidate.id) }) {
                        scheduleRecovery("Не удалось сохранить выбранный запасной конфиг", ticket)
                        return false
                    }
                    advanceIntent()
                }
                tunnel.logDiagnostic(RestartLog.line("switch", 0, 0L, "from=${failed.id} to=${candidate.id}"))
                silentRounds.set(0)
                recoveryAttempt.set(0)
                mutable.update { it.copy(message = "Переключаемся на ${candidate.name} из папки «${group.name}»", hold = null) }
                // The guard stays engaged across stop → start; a failed switch keeps it closed and retries.
                connectInternal(resetFailover = false, holdOnError = true, expectedGeneration = next)
                return true
            }
            penalties.fail(candidate.id, System.currentTimeMillis())
            attempts += FailoverAttempt(candidate.name, attemptReason(probe), System.currentTimeMillis())
        }
        val now = System.currentTimeMillis()
        val members = saved.profiles.filter { it.groupId == group.id }.map { it.id }
        val wait = (penalties.nextFreeAt(members, now) ?: now) - now
        val label = RecheckJitter.label(wait.coerceAtLeast(RecheckJitter.MIN_MS))
        mutable.update {
            it.copy(
                message = "В папке «${group.name}» нет доступной замены · запасные снова проверим через $label",
                tried = FailoverReport.merge(it.tried, group.name, attempts, label),
            )
        }
        return false
    }

    /** A candidate check fits its server's budget now or after a short wait (≤ CANDIDATE_BUDGET_WAIT_MS), else it is skipped. */
    private fun takeCandidateBudget(candidate: StoredProfile): Boolean {
        val key = keyOf(candidate) ?: return true
        val wait = handshakeBudget.waitMs(key, System.currentTimeMillis())
        if (wait > LinkJudge.CANDIDATE_BUDGET_WAIT_MS) {
            tunnel.logDiagnostic("Конфиг «${candidate.name}» пропущен: лимит новых соединений к серверу")
            return false
        }
        if (wait > 0L) runCatching { Thread.sleep(wait) }
        handshakeBudget.record(key, System.currentTimeMillis())
        return true
    }

    private fun attemptReason(probe: ProbeResult): String = when {
        probe.latencyMs == null -> probe.message.ifBlank { "сервер не отвечает" }
        else -> probe.tunnelMessage.ifBlank { "сервер отвечает, но трафик через него не идёт" }
    }


    private fun prepareRuleSets() {
        val saved = state.value.saved
        val profile = saved.profiles.firstOrNull { it.id == saved.selectedProfileId } ?: return
        val rules = routingRules(saved, profile)
        val inactive = DesktopRouteTree.platformInactiveIds(rules)
        val tokens = rules.filterNot { it.id in inactive }.flatMap { rule ->
            rule.countries + ConditionCodec.decode(rule.blocksJson, ruleMatch(rule)).blocks
                .filter { it.kind == ConditionKind.GEOIP }.flatMap { it.values }
        }
        val directory = store.workDirectory().resolve("rule-set")
        GeoRuleSets.tags(tokens).forEach { tag ->
            val target = directory.resolve("$tag.srs")
            if (Files.exists(target)) return@forEach
            Files.createDirectories(directory)
            val source = javaClass.getResourceAsStream("/rule-set/$tag.srs")
                ?: error("Нет файла страны: $tag")
            source.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        }
    }

    fun disconnect() {
        sessionMarks.vpnStopped()
        tunnel.noteUserStop()
        synchronized(connectLock) {
            desiredConnection = false
            advanceIntent(reason = "Сеанс остановлен.")
            recoveryTimer.cancel()
            tunnel.stop()
            // Stop means normal connectivity right away, with nothing left blocked.
            releaseGuard()
            activeAppProxy = null
            updateAppTraffic()
        }
        mutable.update { it.copy(message = "", tried = null, hold = null, connectionError = null, recoveryPending = false, waitingForNetwork = false,
            changingConnection = false, reachability = TunnelReachability.UNCHECKED, healthMessage = "", tunnelLatencyMs = null) }
    }

    internal fun runningProfileId(): String? {
        if (state.value.changingConnection || tunnel.state.value.status != TunnelStatus.RUNNING) return null
        return synchronized(connectLock) {
            val connection = activeSimpleConnection ?: return@synchronized null
            connection.profileId.takeIf { desiredConnection && tunnel.captureRunningLaunch() === connection.launch }
        }
    }

    /** Report only a running VPN whose profile/settings still match the applied launch. */
    fun connectedVpnProfileId(): String? = synchronized(connectLock) {
        val connection = activeSimpleConnection ?: return@synchronized null
        connection.profileId.takeIf {
            connection.mode == RunMode.FULL_VPN && desiredConnection &&
                tunnel.captureRunningLaunch() === connection.launch &&
                connectGeneration.get() == connection.intentGeneration && state.value.saved == connection.desiredSnapshot
        }
    }

    /** Cancels pending Simple starts before the Expert host is allowed to acquire TUN. */
    fun reserveExpertMode() {
        synchronized(connectLock) {
            check(expertReserved.compareAndSet(false, true)) { "Эксперт уже запускается" }
            val oldGeneration = connectGeneration.get()
            val nextGeneration = advanceIntent()
            simpleRestoreLease = WindowsSimpleRestoreLease.capture(activeSimpleConnection, tunnel.captureRunningLaunch(),
                desiredConnection, oldGeneration, nextGeneration, state.value.saved)
            desiredConnection = false
            try {
                check(tunnel.stop(waitForExit = true)) {
                    "Предыдущее подключение ещё работает. Эксперт не запущен."
                }
                // Expert owns the VPN now: the next sign-in must not bring the basic VPN back instead.
                sessionMarks.vpnStopped()
                releaseGuard()
            } catch (error: Exception) {
                simpleRestoreLease = null
                expertReserved.set(false)
                throw error
            }
        }
    }

    /** Only call after the Expert host confirms shutdown or its owned process has exited. */
    fun releaseExpertMode(restorePrevious: Boolean = false) {
        synchronized(connectLock) {
            if (!expertReserved.getAndSet(false)) return
            val lease = simpleRestoreLease
            simpleRestoreLease = null
            synchronized(this) restore@ {
                if (restorePrevious && lease?.permitsRestore(connectGeneration.get(), state.value.saved,
                        tunnel.hasOwnedProcess()) == true) {
                    simpleRestriction()?.let { restriction ->
                        desiredConnection = false
                        reportConnectionError(restriction)
                        return@restore
                    }
                    val previous = lease.connection
                    val ticket = advanceIntent()
                    desiredConnection = true
                    sessionMarks.vpnWanted()
                    try {
                        val restored = prepareRestoredBoost(previous.launch.config, previous.boost, previous.boostPause)
                        val launch = WindowsLaunchSnapshot(previous.launch.executable, restored.json)
                        val nativeAttempt = tunnel.start(launch)
                        activeSimpleConnection = WindowsSimpleConnection(launch, previous.profileId, previous.mode,
                            previous.desiredSnapshot, ticket, nativeAttempt, restored.plan, restored.pause)
                        mutable.update { it.copy(message = "Эксперт не запущен · восстанавливаем предыдущее подключение") }
                    } catch (error: Exception) {
                        desiredConnection = false
                        reportConnectionError(app.lernet.engine.text.UserText.withReason("Не удалось восстановить предыдущее подключение", error))
                    }
                }
            }
        }
    }

    fun workspaceDirectory(): Path = store.workDirectory()

    /** A form must not overwrite a concurrent import, profile edit or selection. */
    fun commitWorkspaceInventoryIfUnchanged(before: TransferBundle, after: TransferBundle) {
        check(change { saved ->
            check(TransferCodec.decode(DesktopTransfer.export(saved)) == before) {
                "Список конфигов изменился. Обновите форму перед сохранением."
            }
            DesktopTransfer.materializeWorkspace(saved, after)
        }) { "Не удалось сохранить внешний выход" }
    }

    private fun change(block: (StoredState) -> StoredState): Boolean {
        synchronized(this) {
            if (loaded.isFailure) {
                mutable.update { it.copy(message = "Файл конфигов повреждён. Изменения не сохранены.") }
                return false
            }
            val next = block(mutable.value.saved).withValidSource().withExplicitDns()
            runCatching { store.save(next) }.onFailure { error ->
                mutable.update { it.copy(message = app.lernet.engine.text.UserText.withReason("Не удалось сохранить", error)) }
                return false
            }
            mutable.update { current -> current.copy(saved = next,
                networkWarning = if (current.saved.selectedProfileId != next.selectedProfileId) "" else current.networkWarning) }
            DiagnosticLevels.apply(next.logLevel)
            return true
        }
    }

    override fun close() {
        val stopped = synchronized(connectLock) {
            desiredConnection = false
            advanceIntent()
            val confirmed = tunnel.stop(waitForExit = true)
            releaseGuard()
            confirmed
        }
        if (stopped) sessionMarks.closedCleanly() else tunnel.logDiagnostic("Остановка ядра при выходе не подтверждена")
        monitorOpen = false
        boostScope.cancel()
        monitorThread.interrupt()
        subscriptionSchedule?.interrupt()
        tracer.close()
        probePool.shutdownNow()
    }
}

/** Resting configs ([ConfigPenalties]) in the work folder, one line per config. */
private const val PENALTIES_FILE = "config-penalties.txt"

/** A recovery retry that waited out a long pause starts this soon after the network changes (as on Android). */
private const val NETWORK_RETURN_RETRY_MS = 1_000L

/** A free loopback port for the internal listener; sing-box binds it right after. */
internal fun freeLoopbackPort(): Int =
    java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }

/** What the main screen says about the leak guard; null while it simply works. */
internal fun guardProblemText(status: SimpleGuardStatus): String? = when (status) {
    is SimpleGuardStatus.Unavailable ->
        if (status.networkClosed) SecurityTexts.GUARD_NETWORK_CLOSED else SecurityTexts.GUARD_PROBLEM
    else -> null
}

/**
 * Every config carries its own DNS choice, as on Android. Older Windows builds stored «SYSTEM» (follow the global
 * setting): it becomes the global value once, so changing the global setting later cannot silently move every
 * config's DNS outside the VPN, and an archive taken to Android keeps the same DNS.
 */
internal fun StoredState.withExplicitDns(): StoredState =
    if (profiles.none { it.dnsPolicy == "SYSTEM" }) this
    else copy(profiles = profiles.map { if (it.dnsPolicy == "SYSTEM") it.copy(dnsPolicy = defaultDnsPolicy) else it })

/** Import result line; unused parts of the config are named on screen, not only in the journal. */
internal fun importMessage(added: Int, unusedParts: List<String>, skipped: String? = null): String = listOfNotNull(
    "Добавлено конфигов: $added",
    unusedParts.takeIf { it.isNotEmpty() }?.let { "Эти части конфига не используются: ${it.joinToString("; ")}" },
    skipped,
).joinToString(". ")
