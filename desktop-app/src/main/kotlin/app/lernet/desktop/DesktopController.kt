package app.lernet.desktop

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.OkHttpTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.parse.ImportReport
import app.lernet.config.parse.ImportResult
import app.lernet.config.parse.ImportText
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.redact.SecretRedactor
import app.lernet.config.subscription.RefreshInProgress
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.config.subscription.SubscriptionUpdater
import app.lernet.config.subscription.SubscriptionWatch
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.ArchiveReview
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.protection.SimpleGuardStatus
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostOmissions
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.boost.prepareRestoredBoost
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.compile.OutboundPatch
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.BackupReach
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.policy.BlockingSign
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.FailoverAttempt as SharedFailoverAttempt
import app.lernet.engine.policy.FailoverReport as SharedFailoverReport
import app.lernet.engine.policy.FlowSample
import app.lernet.engine.policy.FolderMeasurements
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.LinkDecision
import app.lernet.engine.policy.LinkFailure
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.LivePathCheck
import app.lernet.engine.policy.ProxiedTraffic
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickModeGate
import app.lernet.engine.policy.QuickReading
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.ReachRoute
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.RestartLog
import app.lernet.engine.policy.SessionSource
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.SilentNetworkBackoff
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteExitNames
import app.lernet.engine.site.SiteProbeSession
import app.lernet.engine.site.SiteProbeTraffic
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.JournalCopy
import app.lernet.engine.text.JournalWords
import app.lernet.engine.text.UserText
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RouteHistory
import app.lernet.routing.RoutePatterns
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteSteps
import app.lernet.routing.RuleMatch
import app.lernet.routing.policy.PolicyCanvasPoint
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException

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

    // Bind names to the immutable launch, just like its per-run selector tags.
    val names = desiredSnapshot.libraryLabels().profiles
    val meterName = SessionTrail.ExitName.of(names[profileId])
    val boostNames = boost?.candidates.orEmpty().mapNotNull { item ->
        names[item.profileId]?.let { item.tag to it }
    }.toMap()
    val healthHost = HealthEndpoint.saved(desiredSnapshot.healthUrl)?.host
}

internal class WindowsSimpleRestoreLease private constructor(
    val connection: WindowsSimpleConnection,
    private val reservationGeneration: Long,
) {
    fun permitsRestore(generation: Long, saved: StoredState, ownedProcessAlive: Boolean): Boolean =
        generation == reservationGeneration && saved == connection.desiredSnapshot && !ownedProcessAlive

    companion object {
        fun capture(
            connection: WindowsSimpleConnection?,
            running: WindowsLaunchSnapshot?,
            desired: Boolean,
            generation: Long,
            reservationGeneration: Long,
            saved: StoredState
        ): WindowsSimpleRestoreLease? =
            connection?.takeIf {
                desired &&
                    running === it.launch &&
                    generation == it.intentGeneration &&
                    saved == it.desiredSnapshot &&
                    saved.selectedProfileId == it.profileId
            }?.let { WindowsSimpleRestoreLease(it, reservationGeneration) }
    }
}

class DesktopArchive internal constructor(
    val review: ArchiveReview,
    val expert: Boolean,
    internal val approval: DesktopArchiveOffer? = null,
)

internal sealed interface DesktopImportResult {
    data object Saved : DesktopImportResult
    data class Refused(val reason: String, val refreshReview: Boolean = false) : DesktopImportResult
}

internal typealias WorkspaceImport = suspend (String, Boolean) -> Unit

enum class ConnectionWork { IDLE, PREPARING, STOPPING }

internal enum class ProfileWrite { SAVED, PROFILE_CHANGED, PATH_CHANGED, FAILED }

/** A second action can finish with the same words while the first close event is queued. */
class DesktopFeedback internal constructor(internal val text: String)

/** Labels belong to the change, even if a subscription later renames these entries. */
class DesktopReplacement internal constructor(
    val profileId: String,
    val fromName: String,
    val toName: String,
    val groupName: String,
)

data class DesktopUiState(
    val saved: StoredState = StoredState(),
    val archiveBusy: Boolean = false,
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
    val connectionWork: ConnectionWork = ConnectionWork.IDLE,
    val archive: DesktopArchive? = null,
    val startup: WindowsAutostart.Feedback? = null,
    val resumeIssue: ResumeIssue? = null,
    val reserveNotBeforeMs: Long? = null,
    val replacement: DesktopReplacement? = null,
    private val feedback: DesktopFeedback? = null,
) {
    override fun toString(): String = "DesktopUiState(work=$connectionWork, busy=$busy)"

    internal val action: DesktopFeedback? get() = feedback?.takeIf { it.text == message }

    internal fun report(text: String): DesktopUiState = copy(
        message = text,
        feedback = text.takeIf(String::isNotBlank)?.let(::DesktopFeedback)
    )

    val resumeWarning: String? get() = resumeIssue?.message
    val changingConnection: Boolean get() = connectionWork != ConnectionWork.IDLE
    val busy: Boolean get() = changingConnection || archiveBusy
}

typealias FailoverAttempt = SharedFailoverAttempt
typealias FailoverReport = SharedFailoverReport

class DesktopController internal constructor(
    private val store: DesktopStore = DesktopStore(),
    private val simpleGuard: SimpleTunnelGuard = SimpleTunnelGuard(),
    process: WindowsBoxProcess = WindowsBoxProcess(store.workDirectory()),
    private val coreApi: LocalCoreApi = LocalCoreApi(),
    private val readDiagnostics: () -> CoreDiagnostics = coreApi::poll,
    private val measureTunnel: (String, RunMode, LocalProxyAccess?) -> TunnelHealthResult =
        { url, mode, proxy -> WindowsTunnelHealth.check(url, mode, proxyAccess = proxy) },
    private val coreExecutable: (Path) -> Path = BundledCore::install,
    private val networkSignature: () -> String = WindowsTunnelHealth::networkSignature,
    private val physicalConnected: () -> Boolean? = WindowsPhysicalNetwork::connected,
    private val importer: ImportCoordinator = ImportCoordinator(OkHttpTextFetcher()),
    initialLibrary: LibraryAccess.Open? = null,
    private val probeScheduleFactory: () -> TunnelProbeSchedule = { TunnelProbeSchedule() },
    private val diagnosticCheck: ((StoredProfile, StoredState) -> OutboundProbeResult)? = null,
    private val handshakeBudget: HandshakeBudget = HandshakeBudget(),
    private val signInSync: (Boolean) -> WindowsAutostart.Outcome = { WindowsAutostart.sync(it) },
    /** Keep live deadlines independent of corrections to the system date and time. */
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val stopDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    @Volatile internal var simpleModeRestriction: (() -> String?)? = null

    @Volatile internal var expertLibrary: (() -> ExpertRuntimeState?)? = null

    @Volatile internal var archiveOffer: ((StoredState) -> DesktopArchiveOffer)? = null

    private fun simpleRestriction(): String? = try {
        simpleModeRestriction?.invoke()
    } catch (_: Exception) {
        "Не удалось проверить системную защиту. Откройте Эксперт и проверьте раздел «Защита»."
    }
    init {
        // Raw exception text goes to the journal only; the screen gets UserText sentences.
        UserText.logger = { context, error ->
            runCatching {
                tunnel.logDiagnostic(
                    "$context: " +
                        SecretRedactor.redact("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                )
            }
        }
    }
    private val loaded = runCatching { initialLibrary?.saved ?: store.load() }
    internal val sessionMarks = DesktopSessionMarks(store.workDirectory())
    private val opened = loaded.getOrDefault(StoredState()).withValidSource().withExplicitDns().let { state ->
        if (loaded.isFailure) {
            state
        } else {
            DesktopSubscriptions.adoptAll(state).also { adopted ->
                if (adopted != state) runCatching { store.save(adopted) }
            }
        }
    }.also { DiagnosticLevels.apply(it.logLevel) }
    private val mutable = MutableStateFlow(
        DesktopUiState(
            saved = opened,
            message = loaded.exceptionOrNull()?.let { UserText.withReason("Не удалось прочитать конфиги", it) }
                ?: if (store.recoveredFromBackup) {
                    "Конфиги восстановлены из резервной копии"
                } else if (sessionMarks.previousSessionCrashed) {
                    DesktopSessionMarks.CRASH_NOTICE
                } else if (store.recoveredHealthUrl) {
                    "Адрес проверки повреждён. Восстановлен адрес по умолчанию. Проверьте раздел " +
                        "«Проверки и восстановление»."
                } else {
                    ""
                },
        ),
    )
    val state: StateFlow<DesktopUiState> = mutable
    private val pendingStart = MutableStateFlow<WindowsSelection?>(null)
    internal val startRequest: StateFlow<WindowsSelection?> = pendingStart

    @Volatile private var boostSource = opened.boostSource()

    private fun StoredState.boostSource(): BoostSource? {
        val folder = groups.firstOrNull { it.id == selectedFolderId && it.connection.boost.enabled } ?: return null
        val members = profiles.mapNotNull { profile ->
            if (profile.groupId == folder.id) profile.selectedOutbound?.let { BoostMember(profile.id, it) } else null
        }
        return BoostSource(folder.id, folder.connection.boost, members)
    }

    private fun boostPauseReason(plan: BoostPlan): String? {
        val source = boostSource ?: return BoostSource.OFF
        return source.pauseReason(plan)
    }

    /** Passive block detector: ordinary traffic and core log lines only, no test downloads. */
    private val blockingDetector = BlockingDetector()
    private val pendingBlockingSign = AtomicReference<BlockingSign?>(null)

    val tunnel = process.also { process ->
        if (loaded.isSuccess) process.setJournalLimit(opened.journalMaxMb)
        process.lineListener = { line ->
            if (!SiteProbeTraffic.isLogLine(line)) {
                synchronized(blockingDetector) { blockingDetector.onLogLine(elapsedMs(), line) }
                    ?.let { pendingBlockingSign.set(it) }
            }
        }
        process.lifecycle = object : TunnelLifecycle {
            override fun coreRunning() {
                WindowsTunnelHealth.cancelActive()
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
    internal val sessionTrail = SessionTrail()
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

    /** Rounds in a row in which neither the active config nor any folder config answered. */
    private val silentRounds = AtomicInteger(0)

    @Volatile private var lastRestartAt = 0L

    /** When the pending recovery retry starts; a network change brings it forward. */
    private val recoveryTimer = RecoveryTimer()

    /** Asks the monitor loop for one tunnel check (within its cooldown). */
    private val hintRequest = AtomicBoolean(false)

    /** Asks the monitor loop to hold and look again after this many ms; -1 = none. */
    private val holdRequest = AtomicLong(-1L)
    private val failoverRunner = FailoverRunner()

    @Volatile private var desiredConnection = false
    private val expertReserved = MutableStateFlow(false)
    internal val expertOwnership = expertReserved.asStateFlow()
    private val connectLock = Any()
    private val connectGeneration = AtomicLong()
    private var pendingStop: Long? = null
    private val boostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val boostRuntime =
        BoostRuntime(
            boostScope, BoostJournal.openAsync(boostScope, store.workDirectory().resolve("boost-measurements.jsonl")),
            ruleDirectory = store.workDirectory().resolve("boost-routes")
        )

    @Volatile private var boostNetwork: BoostNetwork? = null
    private val boostTraffic = BoostTrafficWindow()
    private var pendingQuick: QuickAttempt? = null

    @Volatile private var activeSimpleConnection: WindowsSimpleConnection? = null
    private val siteProcessName by lazy {
        runCatching { ProcessHandle.current().info().command().orElse(null)?.let { Path.of(it).fileName.toString() } }.getOrNull()
    }

    internal fun siteContext(
        underlay: ConnectionNetworkFacts?
    ): SiteContext? = synchronized(connectLock) {
        val running = activeSimpleConnection ?: return@synchronized null
        val state = tunnel.state.value
        if (state.status != TunnelStatus.RUNNING ||
            state.attemptId != running.nativeAttempt ||
            !wantsSession(running.intentGeneration)
        ) {
            return@synchronized null
        }
        val network = boostNetwork ?: return@synchronized null
        val label = underlay?.asSelector()?.caption()?.takeIf(String::isNotBlank)
        SiteContext(
            running.nativeAttempt,
            label?.let { network.copy(label = it) } ?: network,
            measurements.generation,
            underlay
        )
    }

    internal fun siteProbeSession(underlay: () -> ConnectionNetworkFacts?): SiteProbeSession? {
        val (running, context) = synchronized(connectLock) {
            val active = activeSimpleConnection ?: return null
            active to (siteContext(underlay()) ?: return null)
        }
        val primary = running.desiredSnapshot.profiles.firstOrNull { it.id == running.profileId } ?: return null
        val tag = primary.selectedOutbound?.tag ?: return null
        val activePlan = running.boost
        val saved = state.value.saved
        val enabled = activePlan?.takeIf { plan ->
            boostPauseReason(plan) == null
        }
        val labels = enabled?.candidates.orEmpty().mapNotNull { candidate ->
            saved.profiles.firstOrNull { it.id == candidate.profileId && it.groupId == enabled?.folderId }
                ?.takeIf { candidate.matches(it.selectedOutbound) }?.let { it.id to running.names.getValue(it.id) }
        }.toMap()
        val candidates = enabled?.candidates.orEmpty().associateBy { it.profileId }
        val primaryExit = SiteExit(primary.id, running.names.getValue(primary.id))
        return SiteProbeSession.installed(
            running.launch.config, running.mode, tag, context, primaryExit,
            activePlan, labels, isStillCurrent = { id ->
                siteContext(underlay()) == context &&
                    (
                        id == primary.id ||
                            enabled != null &&
                            state.value.saved.let { current ->
                                boostPauseReason(enabled) == null &&
                                    candidates[id]?.matches(
                                        current.profiles.firstOrNull { it.id == id && it.groupId == enabled.folderId }?.selectedOutbound
                                    ) == true
                            }
                        )
            }, takeBudget = { key -> handshakeBudget.tryTake(key, elapsedMs()) }, processName = siteProcessName
        )
    }

    internal fun siteExitNames(): SiteExitNames? = synchronized(connectLock) {
        val running = activeSimpleConnection ?: return@synchronized null
        if (tunnel.state.value.attemptId != running.nativeAttempt || !wantsSession(running.intentGeneration)) return@synchronized null
        val main = running.desiredSnapshot.profiles.firstOrNull { it.id == running.profileId } ?: return@synchronized null
        val tag = main.selectedOutbound?.tag ?: return@synchronized null
        SiteExitNames(running.launchedAtMs, tag, running.names.getValue(main.id), running.boostNames)
    }
    private var simpleRestoreLease: WindowsSimpleRestoreLease? = null

    @Volatile private var monitorOpen = true

    /** When the physical network last changed; a fresh network gets a few seconds to settle. */
    @Volatile private var networkChangedAt: Long? = null

    @Volatile private var currentLink: String? = null
    private val proofRevision = AtomicLong()

    // Returning to the same settings after withdrawing automatic switching cannot revive an earlier request.
    private val libraryRevision = AtomicLong()

    private inner class ReserveCheck(val ticket: Long, val proof: Long? = null) {
        private val source = synchronized(this@DesktopController) { libraryRevision.get() to state.value.saved }
        private val network = measurements.generation
        val saved = source.second

        fun sameSession() = wantsSession(ticket) &&
            network == measurements.generation &&
            (proof == null || proof == proofRevision.get())

        fun unchanged() = source.first == libraryRevision.get()

        fun current() = unchanged() && sameSession() && stillOnLink() && sameSession() && unchanged()
    }
    private val pathCheck = LivePathCheck()
    val pathReading = pathCheck.reading
    fun checkPathNow() {
        if (tunnel.state.value.status == TunnelStatus.RUNNING && !state.value.waitingForNetwork) pathCheck.request()
    }
    private val backupRotation = BackupRotation()

    /** What background checks learned about folder backups; valid for the current network only. */
    private val measurements = FolderMeasurements()

    @Volatile private var nextBackupAt = 0L
    private val backupChecking = AtomicBoolean(false)
    private val pathWorker = WindowsProbeWorker()
    private val monitorThread = thread(name = "lernet-windows-diagnostics", isDaemon = true) {
        var lastStatus = TunnelStatus.STOPPED
        var lastNativeAttempt = -1L
        var handledFailureAttempt = -1L
        // Checks only with a reason (start, network change, unanswered traffic); no fixed beat.
        var schedule = TunnelProbeSchedule()
        val traffic = ProxiedTraffic()
        var lastCheckNetwork = -1L
        var lastNetworkScanAt: Long? = null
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
            val scanAt = elapsedMs()
            if ((status == TunnelStatus.RUNNING || desiredConnection) && lastNetworkScanAt?.let { scanAt - it >= 3_000 } != false) {
                lastNetworkScanAt = scanAt
                networkMoved = scanLink(System.currentTimeMillis(), running = status == TunnelStatus.RUNNING)
            }
            if (status != TunnelStatus.RUNNING) {
                synchronized(connectLock) {
                    // A slow link scan can outlive Stop and a new process. Do not write a stale
                    // status into that session or detach its freshly installed path check.
                    if (tunnel.state.value == observedTunnel) {
                        pathWorker.cancel()
                        pathCheck.attach(null)
                        sessionTrail.record(state.value.vpnStatus(observedTunnel), null)
                    }
                }
            }
            if (status == TunnelStatus.RUNNING && sample != null) {
                val saved = sample.desiredSnapshot
                val profile = saved.profiles.firstOrNull { it.id == sample.profileId }
                val activeTag = profile?.selectedOutbound?.tag
                val polled = runCatching {
                    val received = readDiagnostics()
                    received.copy(
                        connections = received.connections
                            .filterNot { SiteProbeTraffic.isConnection(it.inbound, chain = it.chains) }
                            .map { it.atLaunch(sample, activeTag) }
                    )
                }.getOrElse { CoreDiagnostics(error = "Нет данных от ядра") }
                val starting = lastStatus != TunnelStatus.RUNNING || lastNativeAttempt != sample.nativeAttempt
                val accepted = synchronized(connectLock) {
                    if (activeSimpleConnection !== sample ||
                        !wantsSession(sample.intentGeneration) ||
                        tunnel.state.value.attemptId != sample.nativeAttempt ||
                        tunnel.captureRunningLaunch() !== sample.launch
                    ) {
                        return@synchronized false
                    }
                    if (starting) {
                        rememberRunning(sample)
                        endObservation()
                        startBoost(sample)
                    }
                    mutableDiagnostics.value = polled
                    val counters = polled.takeIf { it.error.isEmpty() }
                    if (counters != null) {
                        recordConnections(polled.connections, sample.boost)
                    } else {
                        boostTraffic.interrupt()
                        sessionTrail.interruptSample()
                        endObservation(clearDiagnostics = false)
                    }
                    sessionTrail.record(
                        state.value.vpnStatus(observedTunnel), sample.profileId, sample.nativeAttempt,
                        counters?.uploadTotal, counters?.downloadTotal, sample.meterName
                    )
                    true
                }
                if (!accepted) continue
                val flows = polled.connections.map { row ->
                    // A check's own TCP/TLS exchange is not independent proof of a user's request.
                    val control = sample.healthHost?.equals(row.host.removeSuffix("."), ignoreCase = true) == true
                    FlowSample(row.id, row.primaryViaVpn && !control, row.upload, row.download, row.active, row.startedAt)
                }
                if (starting) {
                    pathWorker.cancel()
                    holdRequest.set(-1L)
                    hintRequest.set(false)
                    // A started core is no proof the config works: failures reset only on a verified reply.
                    schedule = probeScheduleFactory().also { it.onStart(elapsedMs()) }
                    pathCheck.attach(schedule.takeUnless { state.value.waitingForNetwork })
                    traffic.clear()
                    lastReplies = traffic.replies
                    synchronized(blockingDetector) { blockingDetector.reset() }
                    pendingBlockingSign.set(null)
                    mutable.update {
                        it.copy(
                            message = "",
                            healthMessage = "Проверяем соединение",
                            reachability = TunnelReachability.UNCHECKED,
                            tunnelLatencyMs = null
                        )
                    }
                }
                val now = elapsedMs()
                val network = measurements.generation
                val online = !state.value.waitingForNetwork
                if (!starting && lastCheckNetwork != network) networkMoved = true
                lastCheckNetwork = network
                if (polled.error.isEmpty()) {
                    traffic.observe(flows, baseline = networkMoved || !online)
                    schedule.onTraffic(now, traffic.uplink, traffic.replies)
                } else {
                    traffic.interrupt()
                    schedule.onFeedInterrupted()
                }
                if (online) {
                    val sign = synchronized(blockingDetector) {
                        if (polled.error.isEmpty()) {
                            blockingDetector.onFlows(elapsedMs(), flows)
                        } else {
                            blockingDetector.interruptFlows()
                            null
                        }
                    }
                        ?: pendingBlockingSign.getAndSet(null)
                    if (sign != null) onBlockingSuspected(sign)
                } else {
                    pendingBlockingSign.set(null)
                }
                if (hintRequest.getAndSet(false)) schedule.onHint(now)
                holdRequest.getAndSet(-1L).takeIf { it >= 0L }?.let { schedule.planHold(now, it) }
                if (networkMoved) {
                    pathWorker.cancel()
                    lastReplies = traffic.replies
                    schedule.onNetworkChanged(now)
                    pathCheck.attach(schedule.takeIf { online })
                }
                if (!online) {
                    lastReplies = traffic.replies
                    mutable.update {
                        it.copy(
                            healthMessage = LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK),
                            reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null
                        )
                    }
                }
                // Replies through the VPN exit: the config works, whatever was suspected (same as Android).
                if (online && traffic.replies > lastReplies) {
                    lastReplies = traffic.replies
                    schedule.onPrimaryReply(now)
                    if (state.value.reachability != TunnelReachability.VERIFIED || silentRounds.get() > 0 || state.value.hold != null) {
                        recordHealth(sample, TunnelReachability.VERIFIED, "Получен ответ через VPN")
                    }
                }
                if (nextBackupAt == 0L) nextBackupAt = now + BackupRotation.nextDelayMs()
                if (online && now >= nextBackupAt) {
                    nextBackupAt = now + BackupRotation.nextDelayMs()
                    if (backupChecking.compareAndSet(false, true)) {
                        val request = ReserveCheck(sample.intentGeneration)
                        probePool.submit {
                            try {
                                checkOneBackup(request, sample.profileId)
                            } finally {
                                backupChecking.set(false)
                            }
                        }
                    }
                }
                // The reader owns the schedule. A 20 s HTTP timeout must not freeze this loop,
                // passive recovery, the network change detector, or Boost's 1 s windows.
                val finished = pathWorker.take(sample, network)
                if (finished != null) {
                    if (finished == WindowsProbeWorker.Interrupted || !stillOnLink()) {
                        schedule.onNetworkChanged(now)
                        pathCheck.attach(schedule.takeIf { online && wantsSession(sample.intentGeneration) })
                        lastNetworkScanAt = null
                    } else {
                        finishPathCheck(sample, network, schedule, finished, activeTag)
                    }
                }
                if (online && !pathWorker.busy) {
                    synchronized(connectLock) {
                        if (ownsPath(sample, network)) {
                            val due = pathCheck.takeDue(schedule, now)
                            if (due != null && !takeActiveBudget()) {
                                val wait = activeBudgetWait().coerceAtLeast(1_200L)
                                sample.launch.quick?.deferred(wait)
                                pathCheck.deferred(schedule, due, now, wait)
                            } else if (due != null && activeTag != null) {
                                val check = beginCheck(profile)
                                val proxy = state.value.localProxy
                                val started = pathWorker.start(sample, network) {
                                    if (!ownsPath(sample, network)) return@start WindowsProbeWorker.Interrupted
                                    val health = try {
                                        measureTunnel(saved.healthUrl, sample.mode, proxy)
                                    } catch (_: InterruptedException) {
                                        Thread.currentThread().interrupt()
                                        return@start WindowsProbeWorker.Interrupted
                                    } catch (_: Exception) {
                                        TunnelHealthResult(error = "Не удалось выполнить проверку")
                                    }
                                    WindowsProbeWorker.Path(health, check, System.currentTimeMillis())
                                }
                                if (!started) pathCheck.deferred(schedule, due, now, 1_200L)
                            } else if (due != null) {
                                schedule.onResult(now, ok = true)
                                pathCheck.attach(null)
                            }
                        }
                    }
                }
                sample.launch.quick?.takeIf { it.result.isActive }?.let { quick ->
                    synchronized(connectLock) {
                        if (wantsSession(sample.intentGeneration) && tunnel.captureRunningLaunch() === sample.launch) {
                            val ui = state.value
                            val held = ui.vpnStatus(tunnel.state.value)
                            if (held in setOf(
                                    VpnStatus.WAITING_NETWORK, VpnStatus.NO_CONFIG, VpnStatus.RESERVE_WAIT,
                                    VpnStatus.ALL_SILENT, VpnStatus.JAMMED
                                )
                            ) {
                                quick.observe(QuickReading(sample.profileId, held))
                            }
                        }
                    }
                }
            } else if (mutableDiagnostics.value != CoreDiagnostics()) {
                synchronized(connectLock) { endObservation() }
            }
            if (status == TunnelStatus.FAILED && sample != null && observedTunnel.attemptId != handledFailureAttempt) {
                handledFailureAttempt = observedTunnel.attemptId
                val permissionFailure = observedTunnel.failure == TunnelFailure.TUN_PERMISSION
                if (permissionFailure) {
                    synchronized(connectLock) {
                        if (sample.intentGeneration == connectGeneration.get()) desiredConnection = false
                    }
                }
                val failure = observedTunnel.failure
                val failMessage = observedTunnel.message
                val failedId = sample.profileId
                val ticket = sample.intentGeneration
                val search = search@{
                    if (!wantsSession(ticket) || SimpleRecovery.isTerminal(failure)) return@search
                    if (pauseIfOffline(ticket)) {
                        scheduleRecovery(failMessage, ticket)
                        return@search
                    }
                    // Same rule as Android: the core is started again after a pause; the second failure in a
                    // row (or the end of the quick tries) looks for a checked replacement in the folder.
                    val attempt = recoveryAttempt.get() + 1
                    val review = ReserveCheck(ticket, proofRevision.get())
                    val switch = coreFailureSwitches(failedId, attempt)
                    if (switch) {
                        penalties.fail(failedId, System.currentTimeMillis())
                    } else if (SimpleRecovery.exhausted(attempt, state.value.saved.quickAttempts)) {
                        penalties.fail(failedId, System.currentTimeMillis())
                        silentRounds.incrementAndGet()
                    }
                    val swapped = switch && tryFailover(failedId, review)
                    if (!wantsSession(ticket)) return@search
                    if (switch && !swapped && review.current()) silentRounds.incrementAndGet()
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
                mutable.update {
                    it.copy(healthMessage = "", reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null, tried = null)
                }
            }
            lastNativeAttempt = observedTunnel.attemptId
            lastStatus = status
            updateAppTraffic()
            try {
                Thread.sleep(1_200)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    /** Login/password of the internal listener for LerNET's own requests in the running launch. */
    @Volatile private var activeAppProxy: LocalProxyAccess? = null

    private fun ownsPath(sample: WindowsSimpleConnection, network: Long): Boolean =
        monitorOpen &&
            wantsSession(sample.intentGeneration) &&
            activeSimpleConnection === sample &&
            measurements.generation == network &&
            !state.value.waitingForNetwork &&
            tunnel.state.value.status == TunnelStatus.RUNNING &&
            tunnel.state.value.attemptId == sample.nativeAttempt

    /** Called after the current frame has had a chance to prove the primary path recovered. */
    private fun finishPathCheck(
        sample: WindowsSimpleConnection,
        network: Long,
        schedule: TunnelProbeSchedule,
        result: WindowsProbeWorker.Result,
        tag: String?
    ) = synchronized(connectLock) {
        if (!ownsPath(sample, network)) return@synchronized
        when (result) {
            is WindowsProbeWorker.Path -> {
                val health = result.response
                val verdict = health.updateSchedule(schedule, elapsedMs())
                pathCheck.complete(schedule, result.atMs, health.latencyMs, health.routeConflict, health.httpStatus)
                when {
                    verdict == TunnelProbeSchedule.Verdict.TRAFFIC -> {
                        tunnel.logDiagnostic("Адрес проверки недоступен. Через основной выход получены ответы.")
                    }
                    health.routeConflict -> recordHealth(sample, TunnelReachability.NO_REPLY, health.error)
                    health.latencyMs != null -> {
                        result.reading?.let { measurements.path(it, health.latencyMs, result.atMs) }
                        recordHealth(
                            sample, TunnelReachability.VERIFIED,
                            HealthReply(health.latencyMs, health.httpStatus).detail, health.latencyMs
                        )
                    }
                    verdict == TunnelProbeSchedule.Verdict.FAILED -> {
                        result.reading?.let { measurements.path(it, null, result.atMs) }
                        recordHealth(sample, TunnelReachability.NO_REPLY, health.error)
                        // A second kind of measurement is needed only after independent confirmation.
                        if (tag != null && takeActiveBudget()) {
                            val proof = proofRevision.get()
                            pathWorker.start(sample, network) {
                                if (!ownsPath(sample, network) || proof != proofRevision.get()) {
                                    return@start WindowsProbeWorker.Interrupted
                                }
                                val alive = try {
                                    coreApi.delay(tag, sample.desiredSnapshot.healthUrl, TunnelProbeSchedule.CHECK_TIMEOUT_MS.toInt())
                                    true
                                } catch (_: InterruptedException) {
                                    Thread.currentThread().interrupt()
                                    return@start WindowsProbeWorker.Interrupted
                                } catch (_: Exception) {
                                    false
                                }
                                WindowsProbeWorker.Node(alive, health.error, proof)
                            }
                        } else {
                            // Startup and the two checks can consume all three slots. Do not spend
                            // a fourth or wait for it before considering a separately budgeted backup.
                            val proof = proofRevision.get()
                            failoverRunner.launch {
                                actOnLinkFailure(
                                    sample.intentGeneration, sample.profileId, LinkFailure.TUNNEL_DEAD,
                                    2, health.error, proof
                                )
                            }
                        }
                    }
                    else -> recordHealth(sample, TunnelReachability.RETRYING, health.error)
                }
            }
            is WindowsProbeWorker.Node -> {
                if (result.proof != proofRevision.get()) return@synchronized
                val message = if (result.reachable) {
                    "Узел отвечает, но путь Windows через VPN не работает"
                } else {
                    "Трафик через VPN не проходит"
                }
                val detail = "$message · ${result.error}"
                mutable.update { it.copy(healthMessage = detail) }
                val failure = if (result.reachable) LinkFailure.ENGINE_ERROR else LinkFailure.TUNNEL_DEAD
                failoverRunner.launch {
                    actOnLinkFailure(sample.intentGeneration, sample.profileId, failure, 2, detail, result.proof)
                }
            }
            WindowsProbeWorker.Interrupted -> Unit
        }
        Unit
    }

    private fun recordHealth(
        connection: WindowsSimpleConnection,
        evidence: TunnelReachability,
        detail: String,
        latency: Long? = null
    ) = synchronized(connectLock) {
        if (!wantsSession(connection.intentGeneration) || tunnel.captureRunningLaunch() !== connection.launch) {
            return@synchronized
        }
        if (state.value.reachability != evidence) {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                    "stage" to "tunnel", "outcome" to evidence.name.lowercase(), "session" to connection.intentGeneration.toString()
                )
            )
        }
        if (evidence == TunnelReachability.VERIFIED) {
            proofRevision.incrementAndGet()
            onConfigWorks(connection.profileId)
        }
        mutable.update {
            it.copy(
                reachability = evidence, healthMessage = detail, tunnelLatencyMs = latency,
                tried = it.tried.takeUnless { evidence == TunnelReachability.VERIFIED }
            )
        }
        connection.launch.quick?.observe(QuickReading(connection.profileId, VpnStatus.running(evidence), detail))
        Unit
    }

    /** LerNET's own requests use the active listener while connected and stay closed through restarts. */
    private fun updateAppTraffic(linkAvailable: Boolean? = null) = synchronized(connectLock) {
        val access = activeAppProxy
        val available = linkAvailable ?: !state.value.waitingForNetwork
        AppTraffic.set(
            when {
                desiredConnection && !available -> AppTraffic.Route.Closed
                access != null && tunnel.state.value.status == TunnelStatus.RUNNING -> AppTraffic.Route.Through(access)
                desiredConnection ||
                    tunnel.state.value.status == TunnelStatus.STOPPING ||
                    tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED -> AppTraffic.Route.Closed
                else -> AppTraffic.Route.Direct
            },
            networkChanged = linkAvailable != null,
        )
    }

    // The address of a subscription is a secret: it stays in %APPDATA%\LerNET, like state.json.
    // One book instance: @Synchronized on the book only works within that object.
    private val subscriptionBook by lazy {
        SubscriptionBook(store.subscriptionFile)
    }
    internal val subscriptionApproval get() = subscriptionUpdater.approval
    internal val subscriptionNotices get() = subscriptionBook.notices
    internal fun subscriptionEntry(url: String) = subscriptionBook.entry(url)
    internal suspend fun scheduleSubscription(url: String, hours: Int?) = synchronized(this) {
        if (state.value.saved.profiles.none { it.subscriptionUrl == url }) throw SubscriptionChanged()
        subscriptionBook.schedule(url, hours)
    }
    internal suspend fun waitForSubscriptionConnection(url: String, enabled: Boolean) = synchronized(this) {
        if (state.value.saved.profiles.none { it.subscriptionUrl == url }) throw SubscriptionChanged()
        subscriptionBook.waitForConnection(url, enabled)
    }
    private val subscriptionUpdater by lazy {
        SubscriptionUpdater(importer, subscriptionBook)
    }
    private val subscriptions = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var subscriptionSchedule: Job? = null
    private val connectBusy = AtomicBoolean(false)
    private val switchBusy = AtomicBoolean(false)

    /** Under connectLock. Stop can finish the process before either preparation worker has returned. */
    private fun DesktopUiState.afterWorker(stopping: Boolean = connectionWork == ConnectionWork.STOPPING): DesktopUiState {
        val preparing = switchBusy.get() || connectBusy.get()
        return copy(
            connectionWork = when {
                stopping && (preparing || tunnel.state.value.status == TunnelStatus.STOPPING) -> ConnectionWork.STOPPING
                preparing -> ConnectionWork.PREPARING
                else -> ConnectionWork.IDLE
            }
        )
    }

    private fun finishWorker(flag: AtomicBoolean) = synchronized(connectLock) {
        flag.set(false)
        mutable.update { it.afterWorker() }
    }

    private val probeSequence = AtomicLong()
    private val probeTickets = ConcurrentHashMap<String, Long>()
    private val coreInstallLock = Any()

    internal fun connectionInfoExecutable(): Path = BundledCore.installForInspection(store.workDirectory())
    private val probePool = Executors.newSingleThreadExecutor { task ->
        Thread(task, "lernet-windows-probe").apply { isDaemon = true }
    }

    /** Called under connectLock. Losing a core is not a CLOSED event from a connection. */
    private fun endObservation(clearDiagnostics: Boolean = true) {
        if (clearDiagnostics) mutableDiagnostics.value = CoreDiagnostics()
        if (observedConnections.values.none { it.active }) return
        observedConnections.replaceAll { _, row ->
            if (row.active) row.copy(active = false, observationEnded = true) else row
        }
        mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
    }

    internal fun clearRequestHistory(closed: Set<LiveConnection> = mutableHistory.value.filterNot { it.active }.toSet()) {
        boostScope.launch {
            synchronized(connectLock) {
                observedConnections.entries.removeIf { !it.value.active && it.value in closed }
                mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
            }
        }
    }

    private fun recordConnections(active: List<LiveConnection>, plan: BoostPlan?) {
        val now = System.currentTimeMillis()
        if (plan?.automatic != null && boostPauseReason(plan) == null && boostNetwork != null) {
            val omitted = BoostOmissions(now)
            boostTraffic.snapshot(
                active.mapNotNull { flow ->
                    BoostTraffic.userHttps(
                        flow.id, flow.host, flow.port, flow.network, flow.inbound, flow.chains.singleOrNull(),
                        flow.startedAt, null, flow.upload, flow.download, omitted
                    )
                },
                now, omitted
            )
        } else {
            boostTraffic.clear()
            boostTraffic.snapshot(emptyList(), now)
        }
        val activeIds = active.mapTo(HashSet()) { it.id }
        observedConnections.replaceAll { id, row -> if (id in activeIds) row else row.copy(active = false) }
        active.forEach { row ->
            if (row.id.isNotBlank()) {
                observedConnections.remove(row.id)
                observedConnections[row.id] = row.copy(lastSeenAt = now)
            }
        }
        while (observedConnections.size > 500) {
            observedConnections.remove(observedConnections.keys.first())
        }
        mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
    }

    fun probe(profileIds: Collection<String>) = queueProbes(profileIds, null)

    private fun canDiagnose(request: WindowsSelection) = monitorOpen &&
        !request.active &&
        request.profile.id == request.before.selectedProfileId &&
        choiceCurrent(request) &&
        !tunnel.hasOwnedProcess()

    internal fun probeFull(request: WindowsSelection) {
        if (!canDiagnose(request)) {
            showMessage("Сеанс или кассета изменились. Откройте полную проверку заново.")
            return
        }
        queueProbes(listOf(request.profile.id), request)
    }

    private fun queueProbes(profileIds: Collection<String>, full: WindowsSelection?) {
        val intensity = if (full == null) LinkCheck.Intensity.GENTLE else LinkCheck.Intensity.FULL
        val saved = full?.before ?: state.value.saved
        val profiles = saved.profiles.filter { it.id in profileIds }
        if (profiles.isEmpty()) return
        // Freeze what the user asked to test before the serial queue or the handshake budget can delay it.
        val intent = connectGeneration.get()
        val network = measurements.generation
        val shown = tunnel.state.value
        val launch = runningSimpleConnection()
        val runningMember = launch?.profileId
        fun sameSession(): Boolean {
            val current = tunnel.state.value
            return monitorOpen &&
                !state.value.waitingForNetwork &&
                intent == connectGeneration.get() &&
                network == measurements.generation &&
                current.attemptId == shown.attemptId &&
                current.status == shown.status &&
                (
                    shown.status != TunnelStatus.RUNNING ||
                        launch != null &&
                        !state.value.changingConnection &&
                        ownsPath(launch, network)
                    )
        }
        val tickets = synchronized(this) {
            if (saved != state.value.saved ||
                !monitorOpen ||
                full != null &&
                state.value.probes[full.profile.id]?.checking == true
            ) {
                return
            }
            profiles.associate { profile ->
                val ticket = probeSequence.incrementAndGet()
                probeTickets[profile.id] = ticket
                mutable.update {
                    it.copy(
                        probes = it.probes + (
                            profile.id to ProbeResult(
                                message = "Ждёт очереди", checking = true,
                                tunnelMessage = ProbeResult.WAITING, serverProtocol = EndpointProbe.protocol(profile),
                                latencyIsEndToEnd = intensity == LinkCheck.Intensity.FULL || profile.id == runningMember,
                                directCheckUnavailable = !EndpointProbe.isTcp(profile),
                            )
                            )
                    )
                }
                profile.id to ticket
            }
        }
        // One by one with a random pause, not a burst of parallel handshakes to every server.
        // Non-active configs: «До сервера» is a direct dial (outside the tunnel); «Через VPN» only via FULL.
        probePool.submit {
            profiles.forEachIndexed { index, profile ->
                val ticket = tickets.getValue(profile.id)
                if (probeTickets[profile.id] != ticket) return@forEachIndexed
                if (index > 0) runCatching { Thread.sleep(BackupRotation.buttonGapMs()) }
                if (probeTickets[profile.id] != ticket) return@forEachIndexed
                fun validReview(): Boolean {
                    if (sameSession() && (full == null || canDiagnose(full))) return true
                    showProbe(
                        profile.id, ticket,
                        ProbeResult(
                            message = "Сеанс или кассета изменились · повторите проверку", interrupted = true,
                        )
                    )
                    return false
                }
                if (!validReview()) return@forEachIndexed
                val running = shown.status == TunnelStatus.RUNNING
                val active = running && profile.id == runningMember
                val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access?.takeIf { running }
                val tcp = EndpointProbe.isTcp(profile)
                val plan = LinkCheck.plan(active, running, tcp, intensity)
                showProbe(
                    profile.id, ticket,
                    ProbeResult(
                        message = "Проверяем…", checking = true,
                        tunnelMessage = ProbeResult.WAITING, serverProtocol = EndpointProbe.protocol(profile),
                        latencyIsEndToEnd = plan.server == LinkCheck.Server.LIVE || plan.fullPath == LinkCheck.FullPath.DIAGNOSTIC,
                        directCheckUnavailable = !tcp,
                    )
                )
                // One algorithm with Android (LinkCheck): budget first, one by one; FULL may open a temp core.
                // vpnRunning for plan = tunnel is up (active uses LIVE; others dial direct / DIAGNOSTIC).
                when (plan.server) {
                    LinkCheck.Server.LIVE -> probeRunning(profile, ticket, launch, network, ::sameSession)
                    LinkCheck.Server.THROUGH_VPN -> {
                        // Legacy path (no longer chosen by LinkCheck.plan). Kept so an old call cannot NPE.
                        if (access == null) {
                            probeDirect(profile, ticket, plan, ::validReview)
                            return@forEachIndexed
                        }
                        if (!awaitBudgetShowing(
                                profile.id, ticket, keyOf(saved.profiles.firstOrNull { it.id == runningMember }),
                                ::validReview
                            )
                        ) {
                            return@forEachIndexed
                        }
                        val result = EndpointProbe.checkThroughTunnel(profile, access, timeoutMs = LinkCheck.TIMEOUT_MS)
                        if (probeTickets[profile.id] != ticket || !validReview()) return@forEachIndexed
                        showProbe(
                            profile.id, ticket,
                            result.copy(
                                tunnelMessage = LinkCheck.notMeasured(plan.fullPath).orEmpty(),
                            )
                        )
                    }
                    LinkCheck.Server.DIRECT -> {
                        if (plan.fullPath == LinkCheck.FullPath.DIAGNOSTIC) {
                            // Осознанная полная проверка: временное ядро, полный путь (лишнее рукопожатие).
                            val key = keyOf(profile)
                            if (key != null && !awaitBudgetShowing(profile.id, ticket, key, ::validReview)) return@forEachIndexed
                            if (probeTickets[profile.id] != ticket || !validReview()) return@forEachIndexed
                            val check = beginCheck(profile)
                            val result = (diagnosticCheck ?: ::checkOutbound)(profile, saved)
                            if (probeTickets[profile.id] != ticket || !validReview()) return@forEachIndexed
                            check?.let { measurements.path(it, result.latencyMs, System.currentTimeMillis()) }
                            showProbe(
                                profile.id, ticket,
                                ProbeResult(
                                    latencyIsEndToEnd = true,
                                    latencyMs = result.latencyMs,
                                    noResponse = result.latencyMs == null,
                                    message = if (result.latencyMs != null) "Сервер отвечает" else result.message,
                                    tunnelLatencyMs = result.latencyMs,
                                    tunnelMessage = if (result.latencyMs != null) {
                                        "Полная проверка · работает"
                                    } else {
                                        result.message.ifBlank {
                                            "Полная проверка не удалась"
                                        }
                                    },
                                    serverProtocol = EndpointProbe.protocol(profile),
                                    diagnostic = true,
                                )
                            )
                        } else {
                            probeDirect(profile, ticket, plan, ::validReview)
                        }
                    }
                }
            }
        }
    }

    private fun probeRunning(
        profile: StoredProfile,
        ticket: Long,
        launch: WindowsSimpleConnection?,
        network: Long,
        sameSession: () -> Boolean,
    ) {
        fun interrupted() = showProbe(
            profile.id, ticket,
            ProbeResult(
                message = HomeWords.PATH_CHANGED, interrupted = true,
            )
        )
        val installed = launch?.desiredSnapshot?.profiles?.firstOrNull { it.id == launch.profileId }
        if (launch == null ||
            installed == null ||
            installed.id != profile.id ||
            installed.selectedOutbound != profile.selectedOutbound ||
            installed.dnsJson != profile.dnsJson ||
            installed.dnsPolicy != profile.dnsPolicy
        ) {
            return interrupted()
        }
        fun current() = probeTickets[profile.id] == ticket && sameSession() && ownsPath(launch, network)
        if (!awaitBudgetShowing(profile.id, ticket, keyOf(installed), ::current) || !current() || !stillOnLink()) {
            return interrupted()
        }
        val check = beginCheck(profile)
        val health = try {
            measureTunnel(launch.desiredSnapshot.healthUrl, launch.mode, state.value.localProxy)
        } catch (_: Exception) {
            return interrupted()
        }
        if (!current() || !stillOnLink()) return interrupted()
        synchronized(connectLock) {
            if (!current()) return interrupted()
            if (!health.routeConflict) check?.let { measurements.path(it, health.latencyMs, System.currentTimeMillis()) }
            showProbe(
                profile.id, ticket,
                ProbeResult(
                    liveAttempt = launch.nativeAttempt, latencyIsEndToEnd = true,
                    latencyMs = health.latencyMs, message = "Подключён сейчас",
                    noResponse = !health.routeConflict && health.latencyMs == null,
                    tunnelLatencyMs = health.latencyMs,
                    tunnelMessage = if (health.latencyMs != null) {
                        health.httpStatus?.let { "Выход отвечает · HTTP $it" } ?: "Работает"
                    } else {
                        health.error.ifBlank { "Не удалось проверить выход" }
                    },
                    serverProtocol = EndpointProbe.protocol(profile),
                )
            )
        }
    }

    private fun showProbe(id: String, ticket: Long, probe: ProbeResult) = mutable.update { ui ->
        if (probeTickets[id] != ticket) ui else ui.copy(probes = ui.probes + (id to probe))
    }

    /** «Проверить» straight to the server: one budgeted TCP connection; the full path waits for connect/switch. */
    private fun probeDirect(profile: StoredProfile, ticket: Long, plan: LinkCheck.Plan, current: () -> Boolean) {
        val later = LinkCheck.notMeasured(plan.fullPath).orEmpty()
        if (!EndpointProbe.isTcp(profile)) {
            // A silent UDP server cannot be told from a dead one in advance (same as Android); a TCP connect would always fail.
            showProbe(
                profile.id, ticket,
                ProbeResult(
                    message = "UDP-конфиг заранее не проверить", tunnelMessage = later, serverProtocol = EndpointProbe.protocol(profile),
                    directCheckUnavailable = true,
                )
            )
            return
        }
        val key = keyOf(profile)
        if (key != null && !awaitBudgetShowing(profile.id, ticket, key, current)) return
        val check = beginCheck(profile)
        val tcp = EndpointProbe.check(profile, timeoutMs = LinkCheck.TIMEOUT_MS, tlsHandshake = false)
        if (probeTickets[profile.id] != ticket || !current()) return
        if (tcp.latencyMs != null || tcp.noResponse) {
            check?.let {
                measurements.server(it, BackupHealth(tcp.latencyMs != null, tcp.latencyMs, System.currentTimeMillis(), false))
            }
        }
        showProbe(profile.id, ticket, tcp.copy(tunnelMessage = later))
    }

    private fun checkOutbound(profile: StoredProfile, saved: StoredState): OutboundProbeResult {
        observeEndpointRoute(profile)
        val result = runCatching {
            val executable = synchronized(coreInstallLock) { BundledCore.install(store.workDirectory()) }
            OutboundProbe.check(profile, saved, executable, store.workDirectory())
        }.getOrElse { OutboundProbeResult(message = UserText.of(it, "Не удалось проверить связь через VPN")) }
        if (result.latencyMs == null) {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                    "outcome" to "fail", "stage" to result.stage,
                )
            )
            tunnel.logDiagnostic("Конфиг «${profile.name}»: ${result.message}")
            result.diagnostics.forEach(tunnel::logDiagnostic)
        } else {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                    "outcome" to "ok", "stage" to result.stage,
                )
            )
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

    /** A file picker can outlive the shelf that opened it. Claim the current operation atomically. */
    private fun beginArchive(message: String, preview: DesktopArchive? = null, reading: Boolean = false): Boolean {
        while (true) {
            val current = state.value
            if (current.archive !== preview) return false
            if (current.archiveBusy || (reading && current.changingConnection)) {
                if (preview == null) {
                    showMessage(
                        if (current.archiveBusy) {
                            "Дождитесь окончания работы с первым архивом."
                        } else {
                            "Идёт переключение подключения. Откройте архив после него."
                        }
                    )
                }
                return false
            }
            if (mutable.compareAndSet(current, current.copy(archive = null, archiveBusy = true).report(message))) return true
        }
    }

    internal fun exportTo(path: Path, offer: DesktopArchiveOffer, options: ArchiveOptions) {
        if (!beginArchive("Создаём архив LerNET")) return
        thread(name = "lernet-windows-export", isDaemon = true) {
            runCatching {
                runBlocking { offer.write(path, options) { state.value.saved } }
            }.onSuccess { mutable.update { it.copy(archiveBusy = false).report("Архив сохранён: $path") } }
                .onFailure { error ->
                    mutable.update {
                        it.copy(archiveBusy = false).report(UserText.withReason("Экспорт не выполнен", error))
                    }
                }
        }
    }

    fun importFrom(path: Path) = openArchive(path, expert = false)

    internal fun openArchive(path: Path, expert: Boolean, approval: DesktopArchiveOffer? = null) {
        if (!beginArchive("Проверяем архив", reading = true)) return
        thread(name = "lernet-windows-read-transfer", isDaemon = true) {
            prepareArchive(expert, approval) {
                Files.newInputStream(path).use { ImportText.read(it, ImportText.ARCHIVE_LIMIT) }
            }
        }
    }

    private fun prepareArchive(expert: Boolean, approval: DesktopArchiveOffer?, read: () -> String) {
        runCatching {
            val raw = read()
            DesktopArchive(DesktopTransfer.review(state.value.saved, raw), expert, approval)
        }.onSuccess { offer ->
            mutable.update { it.copy(archiveBusy = false, archive = offer).report("") }
        }.onFailure { error ->
            val failure = if (error is SerializationException) {
                "Не удалось прочитать архив. Выберите файл экспорта LerNET до 20 МБ."
            } else {
                UserText.of(error, "Не удалось прочитать архив LerNET")
            }
            mutable.update { it.copy(archiveBusy = false).report(failure) }
        }
    }

    fun dismissArchive(offer: DesktopArchive) {
        mutable.update { if (it.archive === offer) it.copy(archive = null) else it }
    }

    fun acceptArchive(
        offer: DesktopArchive,
        subscriptions: Boolean,
        replace: Boolean,
        workspace: (suspend (String, Boolean) -> Unit)? = null
    ) {
        val review = offer.review
        if (review.empty || (replace && !offer.expert)) return
        if (!beginArchive("Сохраняем библиотеку", preview = offer)) return
        thread(name = "lernet-windows-transfer", isDaemon = true) {
            val result = try {
                runBlocking { saveArchive(offer, subscriptions, replace, workspace) }
            } catch (_: CancellationException) {
                DesktopImportResult.Refused("Импорт отменён. Чтобы повторить, откройте архив ещё раз.")
            } catch (problem: Exception) {
                DesktopImportResult.Refused(UserText.withReason("Импорт не выполнен", problem))
            }
            val reason = (result as? DesktopImportResult.Refused)?.reason
            mutable.update { ui ->
                val idle = ui.copy(archiveBusy = false)
                if (reason == null) idle else idle.report(reason)
            }
        }
    }

    /** Do not release the importer until the workspace has acknowledged its storage transaction. */
    internal suspend fun saveArchive(
        offer: DesktopArchive,
        subscriptions: Boolean,
        replace: Boolean,
        workspace: WorkspaceImport?
    ): DesktopImportResult = withContext(Dispatchers.IO) {
        try {
            val review = offer.review
            check(!review.empty && (!replace || offer.expert))
            if (replace && offer.approval?.matchesLibrary(state.value.saved) != true) throw ImportSourceChanged()
            if (offer.expert || review.workspace) {
                checkNotNull(workspace) { "Откройте рабочую область в режиме «Эксперт»" }
                workspace(review.acceptedText(subscriptions, replace), replace)
                if (replace) lastLibraryChange.value = null
            } else {
                val bundle = review.accepted(subscriptions)
                check(change { DesktopTransfer.merge(it, bundle) }) { "Не удалось сохранить импортированные данные" }
            }
            val outcome = if (replace) "Рабочая область заменена" else "Добавлено"
            showMessage("$outcome · папок ${review.folders}, кассет ${review.profiles}, правил ${review.rules}")
            runCatching {
                tunnel.logDiagnostic(
                    DiagnosticJournal.wire(
                        DiagEvent.IMPORT_RESULT,
                        DiagKind.EDGE, "outcome" to "ok", "code" to review.profiles.toString()
                    )
                )
            }
            DesktopImportResult.Saved
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runCatching { tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.IMPORT_RESULT, DiagKind.EDGE, "outcome" to "fail")) }
            DesktopImportResult.Refused(UserText.withReason("Импорт не выполнен", error))
        }
    }

    /** Prefer the immutable launch while it owns the tunnel. Editing a cassette may only change the next attempt. */
    internal fun traceHost(saved: StoredState, runningId: String?): String {
        if (runningId == null) return saved.traceHost(null)
        val active = synchronized(connectLock) {
            activeSimpleConnection?.takeIf { it.profileId == runningId && tunnel.captureRunningLaunch() === it.launch }
        }
        return (active?.desiredSnapshot ?: saved).traceHost(runningId)
    }

    fun traceServer(server: String) {
        if (server.isNotBlank()) tracer.trace(server)
    }

    /** Sign-in must have a chance to restore its listener before the first scheduled request. */
    @Synchronized fun startSubscriptionSchedule(restoringAtLaunch: Boolean = false) {
        if (subscriptionSchedule != null || loaded.isFailure || !subscriptions.isActive) return
        subscriptionSchedule = subscriptions.launch {
            SubscriptionWatch.run(restoringAtLaunch, {
                runCatching { tunnel.logDiagnostic("Автообновление подписок приостановлено до следующей проверки") }
            }) { path ->
                val pending = synchronized(this@DesktopController) {
                    val urls = savedSubscriptionUrls()
                    subscriptionBook.retain(urls)
                    subscriptionUpdater.due(urls)
                }
                for (url in pending) {
                    if (!path.current || !isActive) break
                    val message = updateSubscription(url, scheduled = true, path)
                    if (isActive && message.isNotEmpty()) showMessage(message)
                }
            }
        }
    }

    internal fun stopSubscriptionRequests() = subscriptions.cancel()

    private fun savedSubscriptionUrls() = state.value.saved.profiles
        .mapNotNullTo(mutableSetOf()) { it.subscriptionUrl?.takeIf(String::isNotBlank) }

    /** Fetching one feed does not own the connection's progress indicator. */
    fun refreshSubscription(url: String) {
        if (url.isBlank() || !subscriptions.isActive) return
        val path = AppTraffic.bind()
        showMessage("Обновляем подписку")
        subscriptions.launch {
            val message = updateSubscription(url, scheduled = false, path)
            if (isActive && message.isNotEmpty()) showMessage(message)
        }
    }

    /** Expert can also own the foreground request. Either window or controller closing cancels it. */
    internal suspend fun refreshSubscriptionNow(url: String, scheduled: Boolean = false): String {
        if (!subscriptions.isActive) return "Библиотека недоступна."
        val path = AppTraffic.bind()
        currentCoroutineContext().ensureActive()
        val task = subscriptions.async { updateSubscription(url, scheduled, path) }
        return try {
            task.await()
        } finally {
            task.cancel()
        }
    }

    private suspend fun updateSubscription(url: String, scheduled: Boolean, path: AppTraffic.Binding): String {
        if (loaded.isFailure || !subscriptions.isActive) return "Библиотека недоступна."
        return try {
            val attempt = synchronized(this) {
                val existing = DesktopSubscriptions.configs(state.value.saved, url)
                if (existing.isEmpty()) return if (scheduled) "" else "Подписка уже удалена."
                subscriptionUpdater.begin(url, existing, scheduled, path)
            } ?: return ""
            attempt.use {
                if (attempt.blocked.isNotEmpty() && withShelf { mountedProfiles().any { it in attempt.blocked } }) return ""
                val response = attempt.prepare {
                    withShelf { subscriptions.isActive && attempt.canCommit(DesktopSubscriptions.configs(state.value.saved, url)) }
                }
                currentCoroutineContext().ensureActive()
                withShelf {
                    val current = state.value.saved
                    if (!subscriptions.isActive || !attempt.canCommit(DesktopSubscriptions.configs(current, url))) return ""
                    when (response) {
                        is SubscriptionUpdater.Prepared.NeedsReview -> {
                            runCatching { subscriptionUpdater.waitForReview(url, response) }
                            response.message
                        }
                        is SubscriptionUpdater.Prepared.Failed -> {
                            runCatching { subscriptionUpdater.failedToRead(url) }
                            reportSubscription(false)
                            response.message
                        }
                        is SubscriptionUpdater.Prepared.Ready -> {
                            val blocked = response.plan.removes.intersect(mountedProfiles())
                            if (blocked.isNotEmpty()) {
                                runCatching { subscriptionUpdater.deferred(url, blocked) }
                                return SubscriptionInUse.DESCRIPTION
                            }
                            val (next, added) = DesktopSubscriptions.apply(current, url, response.plan)
                            if (!keepsCurrentSource(next.withValidSource())) return state.value.message
                            if (change { next }) {
                                val tracked = runCatching { subscriptionUpdater.applied(response, added) }.isSuccess
                                reportSubscription(true)
                                if (tracked) response.message else "Кассеты обновлены. Расписание сохранить не удалось."
                            } else {
                                reportSubscription(false)
                                "Подписку не удалось сохранить".also { runCatching { subscriptionUpdater.failedToSave(url, it) } }
                            }
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: SubscriptionChanged) {
            if (scheduled) "" else changed.message.orEmpty()
        } catch (again: RefreshInProgress) {
            again.message.orEmpty()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ""
        } catch (_: Exception) {
            "Не удалось проверить подписку. Проверьте расписание и повторите попытку."
        }
    }

    private fun reportSubscription(ok: Boolean) {
        runCatching {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.SUB_REFRESH, DiagKind.EDGE,
                    "outcome" to if (ok) "ok" else "fail"
                )
            )
        }
    }

    internal suspend fun downloadImport(plan: ImportPlan): ImportPlan {
        val url = plan.pendingAddress ?: return plan
        val (existing, origins) = synchronized(this) {
            DesktopSubscriptions.configs(state.value.saved, url) to subscriptionBook.entry(url)?.origins.orEmpty()
        }
        return plan.download(importer, existing, origins)
    }

    /** The dialog owns progress and the original draft. A failed operation must leave both editable. */
    internal fun saveImport(plan: ImportPlan, groupId: String?, displayName: String): DesktopImportResult {
        val result = plan.ready ?: return DesktopImportResult.Refused("Сначала проверьте данные.")
        if (loaded.isFailure) return DesktopImportResult.Refused("Файл конфигов повреждён. Импорт не сохранён.")
        if (plan.canName && displayName.any(Char::isISOControl)) {
            return DesktopImportResult.Refused("Уберите переносы строк и управляющие символы.")
        }
        val url = result.drafts.firstOrNull()?.subscriptionUrl?.takeIf(String::isNotBlank)
        return try {
            if (url == null) {
                val named = importer.withDisplayName(result, displayName) as ImportResult.Success
                withShelf {
                    val saved = state.value.saved
                    if (groupId != null && saved.groups.none { it.id == groupId && it.subscriptionUrl.isNullOrBlank() }) {
                        return DesktopImportResult.Refused("Папка недоступна. Выберите другую папку.")
                    }
                    val added = named.drafts.map { draft ->
                        StoredProfile.fromDraft(draft).copy(groupId = groupId, dnsPolicy = saved.defaultDnsPolicy)
                    }
                    val mount = saved.selectedFolderId == null && saved.profiles.none { it.id == saved.selectedProfileId }
                    val next = saved.copy(
                        profiles = saved.profiles + added,
                        selectedProfileId = if (mount) added.first().id else saved.selectedProfileId,
                        selectedFolderId = if (mount) groupId else saved.selectedFolderId,
                    ).withValidSource()
                    if (!keepsCurrentSource(next) || !change { next }) return importWriteFailure()
                }
                showMessage(
                    importMessage(
                        result.drafts.size, result.unusedParts,
                        ImportReport.skipped(result.skipped)
                    )
                )
            } else {
                withShelf {
                    val current = state.value.saved
                    plan.requireCurrent(DesktopSubscriptions.configs(current, url))
                    if (plan.reviewedChanges?.removes.orEmpty().intersect(mountedProfiles()).isNotEmpty()) {
                        return DesktopImportResult.Refused(SubscriptionInUse.DESCRIPTION)
                    }
                    val installed = DesktopSubscriptions.install(
                        current, result.drafts, url, emptyMap(),
                        result.skipped.isNotEmpty(), plan.reviewedChanges
                    )
                    if (!keepsCurrentSource(installed.state.withValidSource()) || !change { installed.state }) return importWriteFailure()
                    val prepared = installed.plan?.let { SubscriptionUpdater.Prepared.Ready(url, it, result) }
                    val tracked = runCatching {
                        if (prepared != null) {
                            subscriptionUpdater.applied(prepared, installed.addedIds)
                        } else {
                            subscriptionUpdater.imported(url, result, installed.addedIds)
                        }
                    }.isSuccess
                    showMessage(
                        if (!tracked) {
                            "Кассеты добавлены. Расписание сохранить не удалось."
                        } else {
                            prepared?.message ?: importMessage(
                                result.drafts.size, result.unusedParts,
                                ImportReport.skipped(result.skipped)
                            )
                        }
                    )
                }
            }
            DesktopImportResult.Saved
        } catch (_: SubscriptionChanged) {
            DesktopImportResult.Refused("Список изменился. Загрузите его ещё раз для просмотра.", refreshReview = true)
        } catch (error: Exception) {
            DesktopImportResult.Refused(UserText.withReason("Импорт не выполнен", error))
        }
    }

    private fun importWriteFailure() = DesktopImportResult.Refused(
        mutable.value.message.ifBlank { "Не удалось сохранить кассеты. Черновик остался на экране." }
    )

    private fun activeOrRecovering(snapshot: TunnelSnapshot) = desiredConnection ||
        snapshot.status in
        setOf(TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING)

    internal fun selection(saved: StoredState, id: String, folder: Boolean, shown: TunnelSnapshot): WindowsSelection? =
        synchronized(connectLock) {
            val group = if (folder) saved.groups.firstOrNull { it.id == id } ?: return null else null
            val member = if (folder) folderMember(saved, id) ?: return null else id
            val profile = saved.profiles.firstOrNull { it.id == member } ?: return null
            val live = activeSimpleConnection?.takeIf { desiredConnection && it.nativeAttempt == shown.attemptId }
            val installed = live?.boost?.folderId
            val source = SessionSource(
                live?.profileId ?: saved.selectedProfileId, installed ?: saved.selectedFolderId,
                installed != null || live == null && saved.groups.any { it.id == saved.selectedFolderId && it.connection.boost.enabled }
            )
            WindowsSelection(saved, connectGeneration.get(), profile, group, activeOrRecovering(shown), shown.attemptId, source)
        }

    internal fun choiceCurrent(choice: WindowsSelection): Boolean {
        val current = tunnel.state.value
        return !expertReserved.value && choice.current(state.value.saved, connectGeneration.get(), current, activeOrRecovering(current))
    }

    internal fun select(choice: WindowsSelection): Boolean {
        if (choice.restart) return reconfigureConnection(choice = choice)
        return synchronized(connectLock) {
            synchronized(this) {
                if (!choiceCurrent(choice)) {
                    showMessage("Сеанс или источник изменился. Выберите источник заново.")
                    false
                } else {
                    choice.before == choice.updated || change { choice.updated }
                }
            }
        }
    }

    fun select(profileId: String) {
        selection(state.value.saved, profileId, false, tunnel.state.value)?.let { select(it) }
    }

    private fun folderMember(saved: StoredState, id: String): String? {
        val folder = saved.groups.firstOrNull { it.id == id } ?: return null
        val members = saved.profiles.filter { it.groupId == id }.map { it.id }
        val current = saved.selectedProfileId?.takeIf { it in members && desiredConnection }
        return current ?: folderReadings(saved).order(folder.connection, members, nowMs = System.currentTimeMillis()).firstOrNull()
    }

    internal suspend fun quickSelect(
        id: String,
        folder: Boolean,
        review: QuickModeGate? = null,
        shown: StoredState = state.value.saved,
    ): QuickResult {
        val expected = connectGeneration.get()
        val ui = synchronized(connectLock) {
            finishConfirmedStop()
            state.value
        }
        val saved = ui.saved
        if (shown != saved) return QuickResult.Refused("Библиотека изменилась. Выберите источник заново.")
        val initial = tunnel.state.value
        val choice = selection(saved, id, folder, initial) ?: return QuickResult.Refused("Источник больше не доступен.")
        val member = choice.profile.id
        if (choice.generation != expected) return QuickResult.Refused("Состояние сеанса изменилось.")
        if (expertReserved.value) return QuickResult.Refused("Выходами управляет Эксперт.")
        val status = ui.vpnStatus(initial)
        if (status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED) return QuickResult.Refused(status.text)
        if (switchBusy.get() || connectBusy.get()) return QuickResult.Refused("Уже выполняется переключение.")
        val folderId = id.takeIf { folder }
        val same = if (status == VpnStatus.OFF) saved.selectedProfileId == member else runningProfileId() == member
        if (same && saved.selectedFolderId == folderId) return QuickResult.Current
        if (status == VpnStatus.OFF || same && !choice.restart) {
            return if (select(choice)) QuickResult.Selected else QuickResult.Refused(state.value.message)
        }
        simpleRestriction()?.let { return QuickResult.Refused(it) }
        if (choice.needsElevation &&
            (
                choice.profile.modeOverride == RunMode.FULL_VPN.name ||
                    !DesktopStartup.needsElevation(saved, elevated = false) ||
                    runningMode() == RunMode.FULL_VPN
                )
        ) {
            return QuickResult.Refused(
                "Для VPN этого конфига нужны права администратора. Откройте настройки подключения LerNET и запросите права."
            )
        }
        val activeMode = runningMode()
        if (activeMode != null && activeMode != choice.mode) {
            if (review == null) return QuickResult.Refused("Сначала подтверди смену режима в LerNET.")
            val labels = saved.libraryLabels()
            val nameForReview = if (folder) labels.profiles.getValue(member) else labels.standaloneProfiles.getValue(member)
            if (!review.confirm(nameForReview, labels.folders[folderId], choice.mode, choice.target.boost)) {
                return QuickResult.Cancelled
            }
            // The folder may have been refreshed or connectivity may have changed while the panel was open.
            if (runningMode() != activeMode || !choiceCurrent(choice)) {
                return QuickResult.Refused("Сеанс или источник изменился. Выберите источник заново.")
            }
        }
        val attempt = QuickAttempt(member)
        if (!reconfigureConnection(quick = attempt, choice = choice)) {
            attempt.refuse("Не удалось начать переключение.")
        }
        return attempt.await()
    }

    internal fun folderReadings(saved: StoredState = state.value.saved): FolderReadings {
        val indexed = saved.profiles.associateBy { it.id }
        val now = System.currentTimeMillis()
        return measurements.read(now) { indexed[it]?.selectedOutbound }.copy(resting = penalties.resting(now))
    }

    private fun beginCheck(profile: StoredProfile) =
        profile.selectedOutbound?.let { measurements.begin(profile.id, it) }

    fun switchMode(profile: StoredProfile?, mode: RunMode) {
        change { it.withMode(profile, mode) }
    }

    /** Persist the requested VPN mode before UAC starts a second process. */
    fun prepareVpnElevation(profile: StoredProfile?): Boolean = synchronized(connectLock) {
        change { it.withMode(profile, RunMode.FULL_VPN) }
    }

    private fun StoredState.withMode(profile: StoredProfile?, mode: RunMode): StoredState =
        if (profile?.modeOverride != null && !SubscriptionFolders.owned(profile.subscriptionUrl)) {
            copy(
                profiles = profiles.map {
                    if (it.id == profile.id) it.copy(modeOverride = mode.name) else it
                }
            )
        } else {
            copy(mode = mode.name)
        }

    @Synchronized fun clearModeOverride(expected: StoredProfile): Boolean {
        val saved = state.value.saved
        if (expected.modeOverride == null || SubscriptionFolders.owned(expected.subscriptionUrl)) return false
        if (saved.selectedProfileId != expected.id || saved.profiles.firstOrNull { it.id == expected.id } != expected) {
            showMessage("Кассета изменилась. Проверьте её режим ещё раз.")
            return false
        }
        return change { current ->
            current.copy(
                profiles = current.profiles.map {
                    if (it.id == expected.id) it.copy(modeOverride = null) else it
                }
            )
        }
    }

    internal fun offerModeApply(): WindowsModeApply? = synchronized(connectLock) {
        val source = activeSimpleConnection ?: return null
        val saved = state.value.saved
        val profile = saved.profiles.firstOrNull { it.id == source.profileId } ?: return null
        WindowsModeApply(source, saved, effectiveMode(profile)).takeIf { it.ready && restartAllowed(it) }
    }

    internal fun applyMode(offer: WindowsModeApply) = reconfigureConnection(offer = offer)

    private fun reconfigureConnection(
        quick: QuickAttempt? = null,
        choice: WindowsSelection? = null,
        offer: WindowsRestart? = null,
    ): Boolean {
        val expected = choice?.generation ?: requireNotNull(offer).generation
        fun changed(): Boolean {
            val reason = "Сеанс или источник изменился. Переключение отменено."
            quick?.refuse(reason)
            showMessage(reason)
            return false
        }
        var ticket = expected
        fun permitted() = !connectBusy.get() &&
            connectGeneration.get() == expected &&
            (choice == null || choiceCurrent(choice)) &&
            (offer == null || restartAllowed(offer)) &&
            !expertReserved.value &&
            simpleRestriction() == null
        val restart = synchronized(connectLock) {
            if (switchBusy.get() || !permitted() || state.value.connectionWork == ConnectionWork.STOPPING) return changed()
            switchBusy.set(true)
            activeOrRecovering(tunnel.state.value).also { active ->
                if (active) {
                    mutable.update {
                        it.copy(
                            connectionWork = ConnectionWork.PREPARING,
                            connectionError = null, message = "Переключаем подключение"
                        )
                    }
                }
            }
        }

        fun applySelection(): Boolean {
            val proposed = choice?.updated ?: requireNotNull(offer).saved
            if (restart) {
                val valid = runCatching { previewSaved(proposed, proposed.selectedProfileId, allowBoost = false).isValid }
                    .getOrDefault(false)
                if (!valid) {
                    val reason = "Проверьте конфиг и его схему. Текущее подключение оставлено без изменений."
                    quick?.refuse(reason)
                    showMessage(reason)
                    return false
                }
            }
            return synchronized(connectLock) {
                val confirmed = synchronized(this) save@{
                    if (!permitted() || restart != activeOrRecovering(tunnel.state.value)) return@save null
                    if (choice != null && choice.updated != choice.before && !change { choice.updated }) {
                        quick?.refuse(state.value.message)
                        return@save null
                    }
                    state.value.saved
                }
                if (confirmed == null) {
                    if (connectGeneration.get() != expected || !permitted()) changed()
                    return@synchronized false
                }
                // Invalidate the old monitor only after the new selection is durably saved.
                if (restart || quick != null) {
                    ticket = advanceIntent(quick)
                    if (restart) {
                        desiredConnection = false
                        check(tunnel.stop(waitForExit = true)) { "Не удалось остановить предыдущее подключение" }
                    }
                    val reapply = offer?.takeUnless { it is WindowsModeApply }?.source
                    connectInternal(resetFailover = true, quick = quick, confirmed = confirmed, reapply = reapply)
                }
                true
            }
        }

        if (!restart) {
            try {
                return applySelection()
            } finally {
                finishWorker(switchBusy)
            }
        }
        thread(name = "lernet-windows-switch", isDaemon = true) {
            try {
                applySelection()
            } catch (error: Exception) {
                val reason = UserText.of(error, "Не удалось переключить подключение")
                quick?.refuse(reason)
                synchronized(connectLock) {
                    if (ticket == connectGeneration.get()) {
                        desiredConnection = false
                        if (tunnel.state.value.failure != TunnelFailure.STOP_UNCONFIRMED) releaseGuard()
                        reportConnectionError(reason)
                    }
                }
            } finally {
                finishWorker(switchBusy)
            }
        }
        return true
    }

    fun rename(profileId: String, name: String) = change { saved ->
        val profile = saved.profiles.firstOrNull { it.id == profileId } ?: return@change saved
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@change saved
        saved.copy(profiles = saved.profiles.map { if (it.id == profileId) it.copy(name = name.trim()) else it })
    }

    private val lastLibraryChange = MutableStateFlow<DesktopLibraryUndo?>(null)
    internal val libraryUndo: StateFlow<DesktopLibraryUndo?> = lastLibraryChange

    /** Always take the session lock before the store lock, as in an explicit source change. */
    private inline fun <T> withShelf(block: () -> T): T = synchronized(connectLock) { synchronized(this) { block() } }

    private fun holdingSimpleSource(): Boolean = mutable.value.changingConnection ||
        desiredConnection ||
        tunnel.state.value.status in setOf(TunnelStatus.RUNNING, TunnelStatus.RECONNECTING, TunnelStatus.STARTING) ||
        tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED

    private fun mountedProfiles(): Set<String> = buildSet {
        addAll(expertLibrary?.invoke()?.mountedProfiles.orEmpty())
        if (holdingSimpleSource()) {
            activeSimpleConnection?.profileId?.let(::add)
            mutable.value.saved.selectedProfileId?.let(::add)
            boostRuntime.activity.value.services.values.mapNotNullTo(this) { it.profileId }
        }
    }

    private fun keepsCurrentSource(next: StoredState): Boolean {
        val current = mutable.value.saved
        val selectionChanged = holdingSimpleSource() &&
            (next.selectedFolderId != current.selectedFolderId || next.selectedProfileId != current.selectedProfileId)
        val protected = mountedProfiles()
        val folders = expertLibrary?.invoke()?.mountedFolders.orEmpty()
        val changedOwner = if (protected.isEmpty()) {
            false
        } else {
            val after = next.profiles.associateBy { it.id }
            current.profiles.any { row ->
                row.id in protected && (after[row.id]?.let { it.groupId == row.groupId } != true)
            }
        }
        if (!selectionChanged &&
            !changedOwner &&
            current.groups.none { folder ->
                folder.id in folders && next.groups.none { it.id == folder.id }
            }
        ) {
            return true
        }
        showMessage("Папка задаёт правила текущего подключения. Сначала выберите другую кассету или отключитесь.")
        return false
    }

    private fun editLibrary(edit: (StoredState) -> DesktopLibraryChange?): Boolean = withShelf {
        val editResult = edit(mutable.value.saved) ?: return false
        if (!keepsCurrentSource(editResult.saved) || !change { editResult.saved }) return false
        lastLibraryChange.value = editResult.offer
        true
    }

    fun moveProfile(profileId: String, delta: Int) = editLibrary { DesktopLibrary.shift(it, profileId, delta) }

    fun dropProfile(profileId: String, targetProfileId: String?, targetGroupId: String?, afterTarget: Boolean) =
        editLibrary { DesktopLibrary.drop(it, profileId, targetProfileId, targetGroupId, afterTarget) }

    fun duplicateProfile(profileId: String) = change { DesktopLibrary.duplicate(it, profileId) }

    internal fun duplicateReviewedProfile(expected: StoredProfile): String? = synchronized(this) {
        if (mutable.value.saved.profiles.singleOrNull { it.id == expected.id } != expected) {
            showMessage("Кассета изменилась. Откройте её заново перед копированием.")
            return null
        }
        val copyId = UUID.randomUUID().toString()
        if (change { DesktopLibrary.duplicate(it, expected.id, copyId) }) copyId else null
    }

    internal fun dismissUndo(offer: DesktopLibraryUndo) {
        lastLibraryChange.compareAndSet(offer, null)
    }

    internal fun undo(offer: DesktopLibraryUndo) = withShelf {
        if (!lastLibraryChange.compareAndSet(offer, null)) return@withShelf
        val restored = offer.restore(mutable.value.saved)
        if (restored == null) {
            showMessage("Библиотека изменилась. Отменить действие уже нельзя.")
        } else if (!keepsCurrentSource(restored) || !change { restored }) {
            lastLibraryChange.compareAndSet(null, offer)
        }
        Unit
    }

    internal fun delete(target: DesktopProfileRemoval): Boolean = editLibrary { current ->
        when {
            !target.matches(current) -> {
                showMessage("Кассета изменилась. Откройте её заново перед удалением.")
                null
            }
            target.id in mountedProfiles() -> {
                showMessage("Кассета используется. Сначала выберите другую или отключите соединение.")
                null
            }
            else -> DesktopLibrary.delete(current, target.id)
        }
    }

    fun setMode(mode: RunMode) = switchMode(null, mode)
    fun effectiveMode(profile: StoredProfile? = null): RunMode = DesktopRunMode.effective(
        profile?.modeOverride ?: state.value.saved.mode, WindowsElevation.isElevated,
    )
    fun showMessage(message: String) {
        mutable.update { it.report(message) }
    }
    internal fun dismissReplacement(expected: DesktopReplacement) {
        mutable.update { if (it.replacement === expected) it.copy(replacement = null) else it }
    }

    internal fun dismissMessage(shown: String, action: DesktopFeedback?) {
        mutable.update {
            if (it.message == shown && it.action === action && (action != null || it.connectionError == null)) {
                it.report("")
            } else {
                it
            }
        }
    }

    /** «Сохранить журнал»: both journal segments into one file the user chose; nothing is sent anywhere. */
    fun saveJournal(target: Path) {
        thread(name = "lernet-windows-save-journal", isDaemon = true) {
            runCatching {
                val header = journalHeader()
                writeSelectedFile(target) { tunnel.writeJournal(header, it) }
            }.onSuccess {
                val status = if (tunnel.journalIncomplete.value) "Сохранён журнал с пропусками" else "Журнал сохранён"
                showMessage("$status · $target")
            }.onFailure { error ->
                showMessage(UserText.withReason("Не удалось сохранить журнал", error))
            }
        }
    }

    /** Copy only the captured selection. Never include a programme's full installation path. */
    fun journalForClipboard(
        technical: List<String>? = tunnel.state.value.logs,
        requests: List<LiveConnection>? = null,
    ): String = JournalCopy.text(
        header = if (technical == null) "" else journalHeader(),
        technical = technical,
        requests = requests?.asReversed()?.map { row ->
            val owner = row.process.substringAfterLast('\\').substringAfterLast('/').ifBlank { "?" }
            val address = row.destination.ifBlank { row.host }
            val target = if (row.host.isNotBlank() && address != row.host) "${row.host} ($address)" else address
            val via = row.observedExit ?: row.chains.joinToString(" → ") { JournalWords.kernel(it) }
            val state = when {
                row.active -> "идёт"
                row.observationEnded -> "нет записи о завершении"
                journalSilent(row) -> "нет ответа"
                else -> "завершено"
            }
            val started = row.startedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() }
            val route = listOf(owner, target, row.rule, via, state).filter(String::isNotBlank).joinToString(" → ")
            listOfNotNull(started, row.network, route, "↑${row.upload} ↓${row.download} Б")
                .filter(String::isNotBlank).joinToString("  ").replace('\n', ' ').replace('\r', ' ')
        },
    )

    private fun appVersion(): String = runCatching {
        DesktopController::class.java.getResourceAsStream("/lernet-version.txt")!!.bufferedReader().use { it.readText().trim() }
    }.getOrDefault("?")

    private fun journalHeader(): String =
        "LerNET ${appVersion()} для Windows · ядро sing-box-lx ${WindowsBoxProcess.PINNED_CORE_VERSION} · " +
            "${System.getProperty("os.name")} ${System.getProperty("os.version")} · ${OffsetDateTime.now()}"
    fun dismissConnectionError() {
        mutable.update { it.copy(connectionError = null) }
    }
    fun setHealthUrl(url: String): Boolean {
        val next = HealthEndpoint.saved(url) ?: return false
        return change { it.copy(healthUrl = next.url) }
    }
    fun setQuickAttempts(attempts: Int) = change { it.copy(quickAttempts = attempts.coerceIn(1, 20)) }
    fun setBackoffCap(seconds: Int) = change { it.copy(backoffCapSeconds = seconds.coerceIn(5, 120)) }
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
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(DiagEvent.PROXY_CRED, DiagKind.EDGE, "outcome" to if (cleared) "cleared" else "set")
            )
        }
        return ok
    }
    fun setCrashGuard(enabled: Boolean) = change { it.copy(crashGuard = enabled) }

    /** Persist the user's intent before asking Windows to apply it. */
    @Synchronized fun setAutostart(enabled: Boolean) {
        if (change { it.copy(autostart = enabled) }) syncAutostart()
    }
    fun setInterfaceScale(percent: Int) {
        change { it.copy(interfaceScale = percent.coerceIn(85, 150)) }
    }
    fun setReduceMotion(reduced: Boolean) {
        change { it.copy(reduceMotion = reduced) }
    }
    fun setEdgeAlert(enabled: Boolean) {
        change { it.copy(edgeAlert = enabled) }
    }

    private val startupOrder = AtomicLong()
    private val startupLock = Any()

    /** Serialise system writes. The preference is intent, the result is reported separately. */
    @Synchronized fun syncAutostart(sync: (Boolean) -> WindowsAutostart.Outcome = signInSync) {
        if (loaded.isFailure) return
        val enabled = state.value.saved.autostart
        val order = startupOrder.incrementAndGet()
        mutable.update { ui ->
            val previousError = (ui.startup?.outcome as? WindowsAutostart.Outcome.Failed)?.message
            ui.copy(
                startup = WindowsAutostart.Feedback(enabled),
                message = if (ui.message == previousError) "" else ui.message
            )
        }
        thread(name = "lernet-windows-autostart", isDaemon = true) {
            synchronized(startupLock) {
                if (order != startupOrder.get()) return@synchronized
                val result = runCatching { sync(enabled) }.getOrElse {
                    WindowsAutostart.Outcome.Failed("Не удалось проверить запуск при входе. Повторите попытку.")
                }
                mutable.update { ui ->
                    if (order != startupOrder.get() || enabled != ui.saved.autostart) {
                        ui
                    } else {
                        ui.copy(
                            startup = WindowsAutostart.Feedback(enabled, result),
                            message = (result as? WindowsAutostart.Outcome.Failed)?.message ?: ui.message
                        )
                    }
                }
            }
        }
    }
    fun setDefaultDnsPolicy(policy: DnsPolicy) = change { it.copy(defaultDnsPolicy = policy.name) }
    fun setTlsRecordFragment(enabled: Boolean) = change { it.copy(tlsRecordFragment = enabled) }
    fun setRealityKeyShare(value: RealityKeyShare) = change { it.copy(realityKeyShare = value.storage) }

    /** The kernel looks up the literal file name. Preserve case and allow removal of legacy invalid entries. */
    @Synchronized fun setBypassApps(names: Collection<String>, expected: List<String> = state.value.saved.bypassApps): Boolean {
        if (expected != state.value.saved.bypassApps) {
            showMessage("Список программ уже изменился. Проверьте исключения заново.")
            return false
        }
        if (names.any { it !in expected && !RoutePatterns.processFileName(it) }) {
            showMessage("Проверьте имя файла программы. Путь и шаблоны здесь не подходят.")
            return false
        }
        val ordered = names.distinct().sortedWith(compareBy<String> { it.lowercase() }.thenBy { it })
        return ordered == expected || change { it.copy(bypassApps = ordered) }
    }
    fun setJournalMaxMb(value: Int): Boolean {
        if (!change { it.copy(journalMaxMb = value.coerceIn(1, 500)) }) return false
        tunnel.setJournalLimit(state.value.saved.journalMaxMb)
        return true
    }
    fun setTunMtu(value: Int) = change { it.copy(tunMtu = value.coerceIn(1280, 9000)) }
    fun setDirectDnsServer(value: String) = change { it.copy(directDnsServer = value.trim()) }
    fun setLogLevel(level: String) = change { it.copy(logLevel = level) }

    /** «Один канал»: XHTTP carries everything over one connection instead of two. */
    fun setXmuxSingleChannel(enabled: Boolean) = change {
        it.copy(xmuxChannels = if (enabled) XhttpMode.SINGLE_CHANNEL else XhttpMode.DEFAULT_CHANNELS)
    }

    /** Accept only the assembly reviewed in the editor, including mode, routes and defaults. */
    @Synchronized
    internal fun saveEditedProfile(expected: StoredProfile, candidate: StoredProfile, reviewed: AssembledConfig): ProfileWrite {
        val saved = mutable.value.saved
        val current = saved.profiles.singleOrNull { it.id == expected.id }
        val next = current?.editorTarget(expected, candidate) ?: return ProfileWrite.PROFILE_CHANGED
        // Preview-only proxy credentials are random. Reuse this preview's pair for the comparison only.
        val actual = runCatching {
            previewSaved(saved, next.id, next, userProxy = reviewed.userProxy, allowBoost = false)
        }.getOrNull()
        if (!reviewed.isValid || actual?.isValid != true || actual.json != reviewed.json || next.groupId != candidate.groupId) {
            return ProfileWrite.PATH_CHANGED
        }
        val written = change { state -> state.copy(profiles = state.profiles.map { if (it.id == next.id) next else it }) }
        return if (written) ProfileWrite.SAVED else ProfileWrite.FAILED
    }

    private fun StoredProfile.editorTarget(expected: StoredProfile, candidate: StoredProfile): StoredProfile? {
        if (id != candidate.id || source != expected.source || subscriptionUrl != expected.subscriptionUrl) return null
        if (outbounds.none { it.id == candidate.selectedOutboundId }) return null
        if (SubscriptionFolders.owned(subscriptionUrl)) {
            return copy(selectedOutboundId = candidate.selectedOutboundId).takeIf { this == expected }
        }
        val unchanged = withEditorFields(expected) == this
        val sameExits = outbounds.size == candidate.outbounds.size &&
            outbounds.indices.all { i ->
                val row = candidate.outbounds[i]
                outbounds[i].copy(singBoxJson = row.singBoxJson) == row
            }
        return if (unchanged && sameExits) withEditorFields(candidate) else null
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

    /** Set the policy first, then resolve the exact member for the ordinary source-change review. */
    internal fun prepareBoostFolder(
        expected: StoredState,
        shown: TunnelSnapshot,
        id: String,
        autoSwap: Boolean,
        policy: FolderConnection,
    ): WindowsSelection? = withShelf {
        fun changed(): WindowsSelection? {
            showMessage("Папка или сеанс изменились. Проверьте источник ещё раз.")
            return null
        }
        val group = expected.groups.singleOrNull { it.id == id } ?: return@withShelf changed()
        val before = selection(expected, id, true, shown)
        if (before == null ||
            !choiceCurrent(before) ||
            expected.selectedFolderId == id ||
            expected.profiles.count { it.groupId == id } < 2 ||
            !policy.boost.enabled ||
            policy.boost.validationError() != null
        ) {
            return@withShelf changed()
        }
        val next = group.copy(autoSwap = autoSwap, connection = policy)
        if (next != group && !setFolderConnection(id, autoSwap, policy)) return@withShelf null
        val current = state.value.saved
        if (current.groups.singleOrNull { it.id == id } != next) return@withShelf changed()
        selection(current, id, true, shown)?.takeIf(::choiceCurrent) ?: changed()
    }

    private fun changedFolder(): Boolean {
        showMessage("Папка или сеанс изменились. Проверьте источник ещё раз.")
        return false
    }

    fun setFolderConnection(
        id: String,
        autoSwap: Boolean,
        policy: FolderConnection,
        expected: StoredState = state.value.saved,
    ): Boolean = withShelf {
        val current = state.value.saved
        val group = expected.groups.singleOrNull { it.id == id } ?: return@withShelf changedFolder()
        fun members(library: StoredState) = library.profiles.filter { it.groupId == id }
        if (group !in current.groups || members(expected) != members(current)) return@withShelf changedFolder()
        val updated = group.copy(autoSwap = autoSwap, connection = policy)
        change { saved ->
            saved.copy(groups = saved.groups.map { if (it.id == id) updated else it })
        }
    }

    /** A later launch of the same cassette, or a later edit to its folder, needs a new review. */
    fun applyFolderConnection(
        id: String,
        autoSwap: Boolean,
        policy: FolderConnection,
        expected: StoredState = state.value.saved,
        shown: TunnelSnapshot = tunnel.state.value,
    ): Boolean = withShelf {
        val active = runningSimpleConnection()
        if (active == null ||
            shown.status != TunnelStatus.RUNNING ||
            active.nativeAttempt != shown.attemptId ||
            expected != state.value.saved ||
            expected.selectedFolderId != id ||
            !wantsSession(active.intentGeneration)
        ) {
            return@withShelf changedFolder()
        }
        if (!setFolderConnection(id, autoSwap, policy, expected)) return@withShelf false
        val offer = WindowsFolderApply(active, state.value.saved, id)
        if (!offer.ready || !reconfigureConnection(offer = offer)) {
            showMessage("Настройки сохранены. Применим их при следующем подключении.")
        }
        true
    }
    fun renameGroup(groupId: String, name: String) = change { saved ->
        saved.copy(groups = saved.groups.map { if (it.id == groupId) it.copy(name = name.trim()) else it })
    }
    fun deleteGroup(groupId: String) {
        val saved = state.value.saved
        val group = saved.groups.singleOrNull { it.id == groupId } ?: return
        deleteGroup(DesktopLibrary.removal(saved, group))
    }

    internal fun deleteGroup(target: FolderRemoval): String? {
        withShelf {
            val current = mutable.value.saved
            if (!DesktopLibrary.current(current, target)) {
                return "Состав папки изменился. Откройте её заново и проверьте список.".also(::showMessage)
            }
            if (!target.subscription) {
                return if (editLibrary { DesktopLibrary.removeFolder(it, target) }) null else state.value.message
            }
            val group = current.groups.single { it.id == target.id }
            val memberIds = target.profileIds.toHashSet()
            if (mountedProfiles().any { it in memberIds } || target.id in expertLibrary?.invoke()?.mountedFolders.orEmpty()) {
                return "Подписка используется. Сначала выберите другую кассету или отключите соединение.".also(::showMessage)
            }
            val removed = current.rules.filter { it.profileId in memberIds || it.profileId == "grp_${target.id}" }
                .mapTo(hashSetOf()) { it.id }
            val remaining = current.profiles.filterNot { it.id in memberIds }
            val next = current.copy(
                groups = current.groups.filterNot { it.id == target.id }, profiles = remaining,
                rules = current.rules.filterNot { it.id in removed },
                rulePositions = current.rulePositions.filterKeys { it !in removed },
                selectedProfileId = if (current.selectedProfileId in memberIds) remaining.firstOrNull()?.id else current.selectedProfileId,
            ).withValidSource()
            if (!keepsCurrentSource(next) || !change { next }) return state.value.message
            lastLibraryChange.value = null
            group.subscriptionUrl?.let { source ->
                runCatching { subscriptionBook.forget(source) }.onFailure {
                    showMessage("Подписка удалена. Очистить её расписание не удалось.")
                }
            }
            return null
        }
    }

    data class RuleDraft(
        val baseline: List<StoredRule>,
        val rules: List<StoredRule>,
        val baselineLayout: Map<String, PolicyCanvasPoint>,
        val layout: Map<String, PolicyCanvasPoint>,
        val baselineExtras: Map<String, PolicyCanvasPoint> = emptyMap(),
        val extras: Map<String, PolicyCanvasPoint> = baselineExtras,
        val baselineGroup: String? = null,
    ) {
        val dirty get() = rules != baseline || layout != baselineLayout || extras != baselineExtras
    }
    private val routeDrafts = mutableMapOf<String, RuleDraft>()

    // Eviction releases only previous versions. The current draft of every owner remains available.
    private val routeHistories = object : LinkedHashMap<String, RouteHistory<RuleDraft>>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RouteHistory<RuleDraft>>) = size > 8
    }

    private fun publishedDraft(ownerId: String): RuleDraft {
        val saved = state.value.saved
        val rules = saved.rules.filter { it.profileId == ownerId }
        val layout = VpnRuleLayout.read(saved, ownerId)
        return RuleDraft(
            rules, rules, layout, layout, VpnRuleLayout.extras(saved, ownerId),
            baselineGroup = saved.profiles.firstOrNull { it.id == ownerId }?.groupId
        )
    }

    private fun RuleDraft.sameOrigin(other: RuleDraft) = baselineGroup == other.baselineGroup &&
        baseline == other.baseline &&
        baselineLayout == other.baselineLayout &&
        baselineExtras == other.baselineExtras

    fun routeDraft(ownerId: String): RuleDraft = synchronized(routeDrafts) {
        routeDrafts[ownerId] ?: publishedDraft(ownerId)
    }

    private fun storeDraft(ownerId: String, draft: RuleDraft) {
        if (draft.dirty) routeDrafts[ownerId] = draft else routeDrafts.remove(ownerId)
    }

    fun keepRuleDraft(ownerId: String, draft: RuleDraft) {
        synchronized(routeDrafts) {
            val current = routeDraft(ownerId)
            if (current.sameOrigin(draft)) {
                routeHistories.getOrPut(ownerId) { RouteHistory() }.record(current, draft)
            } else {
                routeHistories.remove(ownerId)
            }
            storeDraft(ownerId, draft)
        }
    }

    internal fun routeSteps(ownerId: String, shown: RuleDraft) = synchronized(routeDrafts) {
        val versions = routeHistories[ownerId]
        if (versions == null || shown != routeDraft(ownerId) || !shown.sameOrigin(publishedDraft(ownerId))) {
            RouteSteps()
        } else {
            versions.steps(shown)
        }
    }

    internal fun stepRoutes(ownerId: String, shown: RuleDraft, step: RouteStep): RuleDraft? = synchronized(routeDrafts) {
        if (shown != routeDraft(ownerId) || !shown.sameOrigin(publishedDraft(ownerId))) return@synchronized null
        routeHistories[ownerId]?.move(shown, step)?.also { storeDraft(ownerId, it) }
    }

    fun clearRuleDraft(ownerId: String) {
        synchronized(routeDrafts) {
            routeDrafts.remove(ownerId)
            routeHistories.remove(ownerId)
        }
    }
    fun commitRuleDraft(ownerId: String, edit: RuleDraft): Boolean {
        synchronized(this) {
            val saved = state.value.saved
            if (saved.profiles.none { it.id == ownerId } && saved.groups.none { "grp_" + it.id == ownerId }) {
                mutable.update { it.copy(message = "Конфиг или папка удалены. Маршруты не сохранены.") }
                return false
            }
            val member = saved.profiles.firstOrNull { it.id == ownerId }
            if (member?.groupId != edit.baselineGroup) {
                mutable.update {
                    it.copy(message = "Кассету переместили. Черновик остался в редакторе. Сохраните копию через перенос схемы.")
                }
                return false
            }
            if (member != null && SubscriptionFolders.owned(member.subscriptionUrl)) {
                mutable.update { it.copy(message = "Конфиг подписки доступен для чтения. Измените правила папки.") }
                return false
            }
            val current = saved.rules.filter { it.profileId == ownerId }
            val layoutChanged = edit.layout != edit.baselineLayout
            val extrasChanged = edit.extras != edit.baselineExtras
            if (current != edit.baseline ||
                (layoutChanged && VpnRuleLayout.read(saved, ownerId) != edit.baselineLayout) ||
                (extrasChanged && VpnRuleLayout.extras(saved, ownerId) != edit.baselineExtras)
            ) {
                mutable.update { it.copy(message = "Маршруты изменились в другом окне. Черновик не сохранён.") }
                return false
            }
            val draft = edit.rules
            val ids = draft.mapTo(hashSetOf()) { it.id }
            if (draft.any { it.profileId != ownerId || it.id.isBlank() } ||
                ids.size != draft.size ||
                saved.rules.any { it.profileId != ownerId && it.id in ids }
            ) {
                mutable.update { it.copy(message = "Черновик содержит некорректные правила.") }
                return false
            }
            if (draft != current) {
                val validation = runCatching {
                    val nodes = DesktopRouteTree.executableRules(draft, "else-$ownerId")
                    RouteCompiler.compile(nodes, RoutePlatform.WINDOWS)
                }.getOrNull()
                if (validation?.isValid != true) {
                    showMessage(validation?.errors?.firstOrNull()?.message ?: "Проверьте условия и вложенность правил.")
                    return false
                }
            }
            return change { saved ->
                val all = saved.rules.filterNot { it.profileId == ownerId } + draft
                val removed = current.mapTo(hashSetOf()) { it.id } - ids
                val result = saved.copy(rules = all, rulePositions = saved.rulePositions - removed)
                if (layoutChanged || extrasChanged || removed.isNotEmpty()) {
                    VpnRuleLayout.write(result, ownerId, edit.layout, edit.extras.takeIf { extrasChanged })
                } else {
                    result
                }
            }.also { if (it) clearRuleDraft(ownerId) }
        }
    }

    internal fun offerSavedRoutes(owner: String, rules: List<StoredRule>): WindowsRouteApply? {
        val source = synchronized(connectLock) {
            activeSimpleConnection?.takeIf {
                wantsSession(it.intentGeneration) && tunnel.captureRunningLaunch() === it.launch
            }
        } ?: return null
        val saved = state.value.saved
        if (saved.rules.filter { it.profileId == owner } != rules) return null
        return runCatching { WindowsRouteApply.offer(source, saved, owner) }.getOrNull()
    }

    private fun restartAllowed(offer: WindowsRestart): Boolean {
        if (connectBusy.get() ||
            state.value.waitingForNetwork ||
            simpleRestriction() != null ||
            !offer.canApply(
                activeSimpleConnection, tunnel.captureRunningLaunch(), connectGeneration.get(),
                wantsSession(offer.generation), state.value.saved
            )
        ) {
            return false
        }
        val member = offer.saved.profiles.firstOrNull { it.id == offer.source.profileId } ?: return false
        // Saving Boost or a diagram cannot implicitly confirm a different pending run mode.
        return effectiveMode(member) == (if (offer is WindowsModeApply) offer.mode else offer.source.mode)
    }

    internal fun applySavedRoutes(offer: WindowsRouteApply) = reconfigureConnection(offer = offer)

    fun preview(
        profileId: String? = state.value.saved.selectedProfileId,
        draftProfile: StoredProfile? = null,
        draftRules: List<StoredRule>? = null,
        draftOwnerId: String? = null
    ): AssembledConfig =
        previewSaved(state.value.saved, profileId, draftProfile, draftRules, draftOwnerId, allowBoost = false)

    internal fun routePreview(saved: StoredState, owner: String, rules: List<StoredRule>): String? {
        val group = owner.removePrefix("grp_").takeIf { owner.startsWith("grp_") }
        val example = if (group != null) {
            val members = saved.profiles.filter { it.groupId == group }
            val live = runningProfileId()
            members.firstOrNull { it.id == live } ?: members.firstOrNull { it.id == saved.selectedProfileId }
                ?: members.firstOrNull()
        } else {
            saved.profiles.firstOrNull { it.id == owner }?.copy(groupId = null)
        }
        // Personal rules are dormant until a member leaves its folder. Validate that draft
        // in the intended standalone context, never against the effective folder rules.
        if (example == null) {
            val nodes = DesktopRouteTree.executableRules(rules, "else-$owner")
            return RouteCompiler.compile(nodes, RoutePlatform.WINDOWS).errors.firstOrNull()?.message
        }
        val assembled = previewSaved(saved, example.id, example, rules, owner, allowBoost = false)
        val message = assembled.errors.firstOrNull() ?: return null
        return if (group == null) message else "${example.name} · $message"
    }

    internal fun previewDraft(source: StoredState, draft: StoredProfile): AssembledConfig =
        previewSaved(source, draft.id, draft, allowBoost = false)

    private fun previewSaved(
        source: StoredState,
        profileId: String?,
        draftProfile: StoredProfile? = null,
        draftRules: List<StoredRule>? = null,
        draftOwnerId: String? = null,
        userProxy: LocalProxyAccess? = null,
        appProxy: LocalProxyAccess? = null,
        allowBoost: Boolean = true,
        sessionMode: RunMode? = null
    ): AssembledConfig {
        val saved = if (draftRules != null && draftOwnerId != null) {
            source.copy(
                rules = source.rules.filterNot { it.profileId == draftOwnerId } + draftRules
            )
        } else {
            source
        }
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
            val cassettes = saved.profiles.filter { it.groupId == folder.id }
            val members = cassettes.mapNotNull { member ->
                member.selectedOutbound?.let { BoostMember(member.id, it) }
            }
            BoostRequest(
                folder.id, folder.connection.boost, folder.connection.countries, profile.id, members,
                store.workDirectory().resolve("boost-routes").toString(), folderMemberIds = cassettes.mapTo(linkedSetOf()) { it.id }
            )
        }
        val assembled = ConfigAssembler.assemble(
            outbound = outbound,
            compiledRoute = compiled,
            mode = sessionMode ?: DesktopRunMode.effective(profile.modeOverride ?: saved.mode, WindowsElevation.isElevated),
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
        return if (assembled.isValid) {
            assembled.copy(
                json = coreApi.inject(assembled.json, includeControl = appProxy != null),
                guardedSiteJson = assembled.guardedSiteJson?.let(coreApi::inject)
            )
        } else {
            assembled
        }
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

    /** All power keys, including the tray, bind consent to the same member and library. */
    fun connect() {
        withShelf {
            finishConfirmedStop()
            simpleRestriction()?.let {
                reportConnectionError(it)
                return
            }
            if (expertReserved.value) {
                advanceIntent()
                reportConnectionError("Устройством управляет Эксперт. Остановите его перед включением обычного VPN.")
                return
            }
            if (!monitorOpen || switchBusy.get() || connectBusy.get() || holdingSimpleSource()) return
            val saved = state.value.saved
            val folder = saved.selectedFolderId
            val id = folder ?: saved.selectedProfileId
            val choice = id?.let { selection(saved, it, folder != null, tunnel.state.value) }
            if (choice == null) {
                reportConnectionError(if (folder == null) "Выберите кассету для подключения." else "В выбранной папке нет конфигов.")
                return
            }
            if (choice.needsStartReview) {
                pendingStart.value = choice
            } else {
                startSelected(choice)
            }
        }
    }

    /** Called under both locks. A second tap, a fresh subscription, Stop or a new selection invalidates the offer. */
    private fun startSelected(choice: WindowsSelection) {
        if (!choiceCurrent(choice) || choice.active) return
        if (choice.before != choice.updated && !change { choice.updated }) return
        connectInternal(resetFailover = true, confirmed = state.value.saved)
    }

    internal fun cancelStart(choice: WindowsSelection) {
        pendingStart.compareAndSet(choice, null)
    }

    internal fun confirmStart(choice: WindowsSelection) {
        withShelf {
            if (consumeStart(choice)) startSelected(choice)
        }
    }

    internal fun approveElevation(choice: WindowsSelection): Boolean = withShelf {
        choice.needsElevation && consumeStart(choice)
    }

    private fun consumeStart(choice: WindowsSelection): Boolean {
        if (!pendingStart.compareAndSet(choice, null)) return false
        if (!monitorOpen || switchBusy.get() || connectBusy.get() || holdingSimpleSource() || !choiceCurrent(choice)) {
            showMessage("Сеанс или кассета изменились. Проверьте источник и нажмите «Подключить» ещё раз.")
            return false
        }
        simpleRestriction()?.let {
            reportConnectionError(it)
            return false
        }
        return true
    }

    internal fun reportResume(issue: ResumeIssue?) {
        mutable.update { it.copy(resumeIssue = issue) }
    }

    /** Restore the confirmed member, using normal recovery if it is now unavailable.
     * Starting a different folder member here could also change the mode via its override. */
    internal fun resumeAtSignIn() = synchronized(connectLock) {
        val saved = state.value.saved
        if (!saved.autostart || desiredConnection || expertReserved.value) return@synchronized
        if (!sessionMarks.matchesLaunch(saved, WindowsElevation.isElevated)) {
            reportResume(ResumeIssue.UNVERIFIED)
            return@synchronized
        }
        connectInternal(resetFailover = true, confirmed = saved, resuming = true)
    }

    private var recordedLaunch: Long? = null

    /** Under connectLock. A request or a validation error alone must never enable autostart. */
    private fun rememberRunning(source: WindowsSimpleConnection) {
        if (recordedLaunch == source.nativeAttempt ||
            !wantsSession(source.intentGeneration) ||
            tunnel.captureRunningLaunch() !== source.launch
        ) {
            return
        }
        val saved = runCatching {
            val installed = source.desiredSnapshot
            val systemTunnel = source.mode == RunMode.FULL_VPN
            if (!systemTunnel && DesktopStartup.needsElevation(installed, elevated = false)) {
                // A one-session proxy must never leave permission to restart as either a proxy or a VPN.
                sessionMarks.invalidateRestores()
                true
            } else {
                val digest = WindowsRouteApply.resumeDigest(installed, source.mode)
                digest != null && sessionMarks.vpnWanted(digest, systemTunnel)
            }
        }.getOrDefault(false)
        if (saved) recordedLaunch = source.nativeAttempt
        reportResume(if (saved) null else ResumeIssue.WRITE)
    }

    private fun forgetRunning() {
        recordedLaunch = null
        val stopped = sessionMarks.vpnStopped()
        reportResume(if (stopped) null else ResumeIssue.STOP)
    }

    /** All intent changes share connectLock with stop, launch admission, and the health acknowledgement. */
    private fun advanceIntent(quick: QuickAttempt? = null, reason: String = "Состояние сеанса изменилось."): Long {
        pendingStart.value = null
        pendingStop = null
        if (pendingQuick !== quick) pendingQuick?.refuse(reason)
        recoveryTimer.cancel()
        pendingQuick = quick
        pathWorker.cancel()
        pathCheck.attach(null)
        WindowsTunnelHealth.cancelActive()
        holdRequest.set(-1L)
        hintRequest.set(false)
        boostRuntime.detach()
        boostTraffic.clear()
        endObservation()
        return connectGeneration.incrementAndGet()
    }

    private fun startBoost(connection: WindowsSimpleConnection) {
        connection.boostPause?.let {
            boostRuntime.reportPaused(it)
            return
        }
        val plan = connection.boost ?: run {
            boostRuntime.retireRoutes()
            return
        }
        fun owns(): Boolean {
            val observed = tunnel.state.value
            return wantsSession(connection.intentGeneration) &&
                observed.status == TunnelStatus.RUNNING &&
                observed.attemptId == connection.nativeAttempt
        }
        boostTraffic.beginSession()
        boostRuntime.attach(
            connection, plan,
            BoostAccess(
                ownsSession = ::owns,
                enabled = { boostSource?.folderId == plan.folderId },
                pauseReason = { boostPauseReason(plan) },
                network = { boostNetwork },
                probe = { candidate, url ->
                    if (!owns() || candidate.handshake?.let { handshakeBudget.tryTake(it, elapsedMs()) } == false) {
                        null
                    } else {
                        coreApi.probeBoost(candidate.tag, url, 5_000)
                    }
                },
                select = { selector, tag -> synchronized(connectLock) { owns() && coreApi.selectBoost(selector, tag) } },
                traffic = { boostTraffic.sample(System::currentTimeMillis) },
                networkRevision = { measurements.generation },
            )
        )
    }

    private fun wantsSession(ticket: Long) = desiredConnection && !expertReserved.value && connectGeneration.get() == ticket

    private fun beginSimple(resetFailover: Boolean, quick: QuickAttempt? = null): Long {
        desiredConnection = true
        val next = advanceIntent(quick)
        connectBusy.set(true)
        mutable.update {
            it.copy(
                connectionWork = ConnectionWork.PREPARING, recoveryPending = false, waitingForNetwork = false,
                reserveNotBeforeMs = null,
                replacement = it.replacement?.takeIf { previous -> !resetFailover && previous.profileId == it.saved.selectedProfileId },
                message = "Готовим подключение", reachability = TunnelReachability.UNCHECKED, healthMessage = "",
                tunnelLatencyMs = null, connectionError = null,
                probes = it.probes.filterValues { result ->
                    result.liveAttempt == null
                },
                tried = it.tried.takeUnless { resetFailover }, hold = it.hold.takeUnless { resetFailover }
            )
        }
        updateAppTraffic()
        return next
    }

    private inner class SimplePlan(
        val savedAtStart: StoredState,
        private val continuation: WindowsSimpleConnection?
    ) {
        private val profileAtStart = savedAtStart.profiles.firstOrNull { it.id == savedAtStart.selectedProfileId }
        val runMode = continuation?.mode ?: DesktopRunMode.effective(
            profileAtStart?.modeOverride ?: savedAtStart.mode,
            WindowsElevation.isElevated
        )
        private val session = continuation?.desiredSnapshot?.let { previous ->
            savedAtStart.copy(
                crashGuard = previous.crashGuard, strictRoute = previous.strictRoute,
                bypassApps = previous.bypassApps
            )
        } ?: savedAtStart
        val key = keyOf(profileAtStart)
        var routeErrorOwner: String? = null
            private set

        fun prepare(current: () -> Boolean): PreparedSimple? {
            val userProxy = continuation?.takeIf { runMode == RunMode.PROXY }?.let {
                LocalListeners.userProxy(it.launch.config)
            } ?: LocalProxyAccess.forUserProxy(savedAtStart.proxyUsername, savedAtStart.proxyPassword)
            val appProxy = LocalProxyAccess.random(freeLoopbackPort())
            fun assemble(allowBoost: Boolean) = previewSaved(
                session, profileAtStart?.id,
                userProxy = userProxy, appProxy = appProxy, allowBoost = allowBoost, sessionMode = runMode
            )
            val proposed = assemble(true)
            if (!proposed.isValid) {
                routeErrorOwner = profileAtStart?.groupId?.let { "grp_$it" } ?: profileAtStart?.id
            }
            check(proposed.isValid) { proposed.errors.joinToString("; ") }
            if (!current()) return null
            observeEndpointRoute(profileAtStart)
            // The path check sends packets past the VPN: only the «Проверить путь» button starts it.
            prepareRuleSets(session)
            val path = synchronized(coreInstallLock) { coreExecutable(store.workDirectory()) }
            if (!current()) return null
            val assembled = proposed.checkOptionalRoutes({
                proposed.boost?.prepareAutomaticRoutes() != false
            }, { tunnel.acceptsCompiledConfig(path, it) }) { assemble(false) }
            check(assembled.isValid) { assembled.errors.joinToString("; ") }
            assembled.notes.forEach(tunnel::logDiagnostic)
            assembled.boostNote?.let(tunnel::logDiagnostic)
            return PreparedSimple(path, assembled)
        }

        fun start(prepared: PreparedSimple, ticket: Long, manual: Boolean = false, quick: QuickAttempt? = null) {
            val path = prepared.path
            val assembled = prepared.assembled
            val launch = WindowsLaunchSnapshot(path, assembled.json, quick)
            val profile = checkNotNull(profileAtStart)
            prepareSimpleAccess(path, runMode, session.crashGuard, assembled.userProxy, assembled.appProxy)
            if (manual && key != null) handshakeBudget.record(key, elapsedMs())
            lastRestartAt = elapsedMs()
            val nativeAttempt = tunnel.start(launch)
            activeSimpleConnection = WindowsSimpleConnection(
                launch, profile.id, runMode, session, ticket, nativeAttempt,
                assembled.boost, assembled.boostPause
            )
            mutable.update { it.copy(message = if (runMode == RunMode.PROXY) "Запускаем прокси" else "Запускаем VPN") }
        }
    }

    /** Apply exactly the same guard and listener policy before every launch, including a handover rollback. */
    private fun prepareSimpleAccess(
        path: Path,
        mode: RunMode,
        guard: Boolean,
        userProxy: LocalProxyAccess?,
        appProxy: LocalProxyAccess?
    ) {
        if (mode == RunMode.FULL_VPN && guard) {
            showGuard(simpleGuard.engage(path.toAbsolutePath().toString()))
        } else {
            releaseGuard()
        }
        mutable.update { it.copy(localProxy = userProxy.takeIf { mode == RunMode.PROXY }) }
        activeAppProxy = appProxy
        updateAppTraffic()
    }

    private class PreparedSimple(val path: Path, val assembled: AssembledConfig)

    /**
     * A successful check may use the last handshake for this server. Keep the primary,
     * its observers and the user's saved source until an actual start can be admitted.
     * Only the failover worker waits. Health replies, changes and Stop remain live.
     */
    private inner class AutomaticStart(
        private val request: ReserveCheck,
        private val profileId: String,
        private val replacement: DesktopReplacement? = null
    ) {
        private val switching = replacement != null
        private val target = request.saved.copy(selectedProfileId = profileId).withValidSource().withExplicitDns()
        private val plan = SimplePlan(target, activeSimpleConnection)

        fun run(): Boolean {
            if (target.selectedProfileId != profileId || !request.current()) return false
            try {
                while (waitForRoom()) {
                    val prepared = plan.prepare(request::current) ?: return false
                    withShelf {
                        if (!request.current() || connectBusy.get() || switchBusy.get()) return false
                        simpleRestriction()?.let { return keep(it) }
                        // A manual check can still have taken the last slot during preparation.
                        val key = plan.key
                        if (key == null || handshakeBudget.tryTake(key, elapsedMs())) return commit(prepared)
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (error: Exception) {
                val reason = if (switching) "Не удалось подготовить резерв" else "Не удалось подготовить перезапуск"
                return withShelf { request.current() && keep(UserText.withReason(reason, error)) }
            } finally {
                if (switching) mutable.update { if (it.reserveNotBeforeMs == null) it else it.copy(reserveNotBeforeMs = null) }
            }
            return false
        }

        private fun waitForRoom(): Boolean {
            val key = plan.key ?: return request.current()
            var announced = false
            while (request.unchanged() && request.sameSession()) {
                val now = elapsedMs()
                val wait = handshakeBudget.waitMs(key, now)
                if (wait == 0L) return request.current()
                if (!announced) {
                    withShelf {
                        if (!request.current()) return false
                        val step = if (switching) "Резерв проверен" else "Повторный запуск"
                        val notice = "$step · соблюдаем интервал между подключениями"
                        mutable.update { it.copy(healthMessage = notice, reserveNotBeforeMs = (now + wait).takeIf { switching }) }
                    }
                    announced = true
                }
                Thread.sleep(minOf(wait, 500L))
            }
            return false
        }

        private fun keep(reason: String): Boolean {
            holdRequest.set(LinkJudge.SETTLE_RECHECK_MS)
            mutable.update { it.copy(healthMessage = reason) }
            if (tunnel.state.value.status in setOf(TunnelStatus.FAILED, TunnelStatus.STOPPED)) {
                scheduleRecovery(reason, request.ticket)
            }
            return true
        }

        // Both controller locks are held. No part of the old session is retired before saving succeeds.
        private fun commit(prepared: PreparedSimple): Boolean {
            if (switching && !change { target }) return keep("Не удалось сохранить выбранный резерв")
            if (!tunnel.stop(waitForExit = true)) {
                if (switching) change { request.saved }
                return keep("Не удалось подтвердить остановку предыдущего подключения")
            }
            val ticket = beginSimple(resetFailover = false)
            try {
                if (switching) {
                    tunnel.logDiagnostic(RestartLog.line("switch", 0, 0L, "from=${request.saved.selectedProfileId} to=$profileId"))
                    silentRounds.set(0)
                    recoveryAttempt.set(0)
                    mutable.update { it.copy(hold = null) }
                }
                plan.start(prepared, ticket)
                if (replacement != null) mutable.update { it.copy(replacement = replacement) }
            } catch (error: Exception) {
                scheduleRecovery(UserText.withReason("Повторный запуск не удался", error), ticket)
            } finally {
                finishWorker(connectBusy)
            }
            return true
        }
    }

    private fun connectInternal(
        resetFailover: Boolean,
        holdOnError: Boolean = false,
        expectedGeneration: Long? = null,
        quick: QuickAttempt? = null,
        confirmed: StoredState? = null,
        resuming: Boolean = false,
        reapply: WindowsSimpleConnection? = null
    ) {
        fun reject(reason: String) {
            quick?.refuse(reason)
            reportConnectionError(reason)
        }
        simpleRestriction()?.let {
            reject(it)
            return
        }
        if (expertReserved.value) {
            reject("Устройством управляет Эксперт. Остановите его перед включением обычного VPN.")
            return
        }
        if (loaded.isFailure) {
            reject("Файл конфигов повреждён. Сохранение отключено до восстановления данных.")
            return
        }
        val ticket = synchronized(connectLock) {
            if (connectBusy.get() || switchBusy.get() && confirmed == null && expectedGeneration == null) {
                quick?.refuse("Уже выполняется подключение.")
                return
            }
            if (tunnel.state.value.status in setOf(
                    TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING, TunnelStatus.STOPPING
                ) ||
                tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED
            ) {
                quick?.refuse("Предыдущее подключение ещё не остановлено.")
                return
            }
            if (expectedGeneration != null && !wantsSession(expectedGeneration)) return
            if (expertReserved.value) {
                reject("Устройством управляет Эксперт. Остановите его перед включением обычного VPN.")
                return
            }
            // The guard can be armed between the first UI check and this admission.
            simpleRestriction()?.let {
                reject(it)
                return
            }
            if (resetFailover) {
                recoveryAttempt.set(0)
                silentRounds.set(0)
                // A transient failure during sign-in must not erase a verified prior launch.
                if (resuming) reportResume(null) else forgetRunning()
            }
            beginSimple(resetFailover, quick)
        }
        val savedAtStart = confirmed ?: state.value.saved
        // An automatic retry or a verified backup continues the same user session. A pending
        // change of mode or another cassette's override cannot turn a VPN into a local proxy.
        // Re-applying routes or Boost on this launch must keep the existing proxy clients authenticated.
        val continuation = reapply ?: if (resetFailover) null else synchronized(connectLock) { activeSimpleConnection }
        val plan = SimplePlan(savedAtStart, continuation)
        thread(name = "lernet-windows-connect", isDaemon = true) {
            try {
                val prepared = plan.prepare { wantsSession(ticket) } ?: return@thread
                synchronized(connectLock) {
                    synchronized(this) {
                        if (connectGeneration.get() != ticket || expertReserved.value) return@thread
                        simpleRestriction()?.let { error(it) }
                        check(state.value.saved == savedAtStart) { "Настройки изменились во время подготовки. Повторите подключение." }
                        val key = plan.key
                        if (!resetFailover && key != null && !handshakeBudget.tryTake(key, elapsedMs())) {
                            // A manual check can use the last slot after this retry was scheduled.
                            val wait = handshakeBudget.waitMs(key, elapsedMs()).coerceAtLeast(1_200L)
                            scheduleRecovery("Соблюдаем интервал между подключениями", ticket, wait)
                            return@thread
                        }
                        check(tunnel.stop(waitForExit = true)) { "Не удалось остановить предыдущее подключение" }
                        plan.start(prepared, ticket, resetFailover, quick)
                    }
                }
            } catch (error: Exception) {
                synchronized(connectLock) {
                    if (connectGeneration.get() == ticket) {
                        val reason = UserText.of(
                            error,
                            if (plan.runMode == RunMode.PROXY) "Не удалось запустить прокси" else "Не удалось запустить VPN"
                        )
                        quick?.refuse(reason)
                        if (holdOnError && desiredConnection && !expertReserved.value) {
                            // A recovery/failover start failed while the VPN is wanted: keep Windows closed and retry.
                            tunnel.logDiagnostic("Повторный запуск не удался: $reason")
                            scheduleRecovery(reason, ticket)
                        } else {
                            desiredConnection = false
                            activeAppProxy = null
                            releaseGuard()
                            updateAppTraffic()
                            reportConnectionError(reason, plan.routeErrorOwner)
                        }
                    }
                }
            } finally {
                finishWorker(connectBusy)
            }
        }
    }

    private val recoveryAttempt = AtomicInteger()

    /** Retries the wanted connection after a growing random pause; the guard (if on) keeps the network closed meanwhile. */
    private fun scheduleRecovery(reason: String, ticket: Long, remainingMs: Long? = null) {
        val timer = synchronized(connectLock) {
            if (!wantsSession(ticket)) return
            val pending = recoveryTimer.reserve(ticket) ?: return
            val attempt = if (remainingMs != null) recoveryAttempt.get() else recoveryAttempt.incrementAndGet()
            val rounds = silentRounds.get()
            val settings = state.value.saved
            val mode = activeSimpleConnection?.mode
                ?: effectiveMode(settings.profiles.firstOrNull { it.id == settings.selectedProfileId })
            val pause = remainingMs ?: SimpleRecovery.pauseMs(
                attempt, rounds, activeBudgetWait(),
                attempts = settings.quickAttempts, capSeconds = settings.backoffCapSeconds
            )
            val tag = when {
                remainingMs != null -> "budget"
                SimpleRecovery.exhausted(attempt, settings.quickAttempts) || rounds > 0 -> "recheck"
                else -> "core-failed"
            }
            tunnel.logDiagnostic(RestartLog.line(tag, attempt, pause))
            val hold = if (rounds >= SimpleRecovery.ALL_SILENT_ROUNDS) LinkHold.ALL_SILENT else null
            pending.dueAt.set(elapsedMs() + pause)
            mutable.update {
                it.copy(
                    message = hold?.let { h -> LinkJudge.holdMessage(h, RecheckJitter.label(pause)) }
                        ?: SimpleRecovery.message(trafficBoundary(mode, guardState.value), pause, reason),
                    hold = hold, recoveryPending = true,
                )
            }
            pending
        }
        thread(name = "lernet-windows-retry", isDaemon = true) {
            // Sleeps in short steps: a network change may bring the retry forward (see onNetworkChanged).
            while (wantsSession(ticket) && (state.value.waitingForNetwork || elapsedMs() < timer.dueAt.get())) {
                try {
                    Thread.sleep(
                        if (state.value.waitingForNetwork) {
                            500L
                        } else {
                            (timer.dueAt.get() - elapsedMs()).coerceIn(1L, 500L)
                        }
                    )
                } catch (_: InterruptedException) {
                    return@thread
                }
            }
            if (recoveryTimer.consume(timer) &&
                wantsSession(ticket) &&
                tunnel.state.value.status in setOf(TunnelStatus.FAILED, TunnelStatus.STOPPED)
            ) {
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

    /** A signal requests one budgeted check. No alarm until the path has actually failed. */
    private fun onBlockingSuspected(sign: BlockingSign) {
        tunnel.logDiagnostic(BlockingDetector.message(sign))
        if (!desiredConnection) return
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

    /** A delayed reply may arrive after a Wi-Fi handover. Re-read before committing it. */
    private fun stillOnLink(): Boolean {
        if (state.value.waitingForNetwork) return false
        val expected = currentLink ?: return true
        return runCatching { networkSignature() == expected }.getOrDefault(false)
    }

    private fun scanLink(now: Long, running: Boolean): Boolean {
        val observed = runCatching { networkSignature() }.getOrNull() ?: return false
        // A virtual switch can remain up when the physical adapter is gone. Check again
        // even if the machine gets the same IP address when the cable is plugged back in.
        val link = if (state.value.waitingForNetwork && observed.isNotBlank() && physicalConnected() == false) "" else observed
        return synchronized(connectLock) {
            if (!desiredConnection || expertReserved.value) return@synchronized false
            val previous = currentLink
            if (previous == link && state.value.waitingForNetwork == link.isBlank()) return@synchronized false
            currentLink = link
            boostNetwork = link.takeIf(String::isNotBlank)?.let {
                val identity = BoostNetwork.identify(it, "Сеть Windows")
                identity.copy(label = "Сеть Windows · ${identity.id.take(6).uppercase(Locale.ROOT)}")
            }
            if (previous == null && link.isNotBlank() && !state.value.waitingForNetwork) return@synchronized false
            onNetworkChanged(now, running, link.isNotBlank())
            true
        }
    }

    private fun pauseIfOffline(ticket: Long): Boolean {
        if (!wantsSession(ticket) || state.value.waitingForNetwork) return true
        if (physicalConnected() != false) return false
        synchronized(connectLock) {
            if (wantsSession(ticket) && !state.value.waitingForNetwork) {
                currentLink = ""
                boostNetwork = null
                onNetworkChanged(System.currentTimeMillis(), tunnel.state.value.status == TunnelStatus.RUNNING, false)
            }
        }
        return true
    }

    /** Losing the network suspends checks and retries. Its return wakes the existing session. */
    private fun onNetworkChanged(now: Long, running: Boolean, available: Boolean) {
        updateAppTraffic(linkAvailable = available)
        pathWorker.cancel()
        holdRequest.set(-1L)
        hintRequest.set(false)
        WindowsTunnelHealth.cancelActive()
        if (!available) pathCheck.attach(null)
        networkChangedAt = elapsedMs()
        tracer.networkChanged()
        if (available) penalties.onNetworkChanged(now)
        proofRevision.incrementAndGet()
        measurements.clear()
        boostTraffic.clear()
        sessionTrail.interruptSample(networkChanged = true)
        probeTickets.clear()
        backupRotation.reset()
        synchronized(blockingDetector) { blockingDetector.reset() }
        silentRounds.set(0)
        mutable.update {
            it.copy(
                hold = null, reserveNotBeforeMs = null, waitingForNetwork = !available, probes = emptyMap(),
                reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null, tried = null,
                healthMessage = if (available) "Сеть изменилась · проверяем VPN" else LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK)
            )
        }
        if (!available) return
        val due = recoveryTimer.pending?.dueAt ?: return
        if (running) return
        due.updateAndGet { minOf(it, elapsedMs() + NETWORK_RETURN_RETRY_MS) }
        mutable.update { it.copy(message = "Сеть изменилась · переподключаемся") }
    }

    /** Replies came back through the config: it works, whatever was suspected before. */
    private fun onConfigWorks(profileId: String) {
        recoveryAttempt.set(0)
        silentRounds.set(0)
        penalties.clear(profileId)
        mutable.update { it.copy(hold = null, reserveNotBeforeMs = null) }
    }

    private fun keyOf(profile: StoredProfile?): HandshakeKey? =
        profile?.selectedOutbound?.singBoxJson?.let(HandshakeKey::fromOutboundJson)

    private fun activeProfileKey(): HandshakeKey? {
        val installed = activeSimpleConnection?.takeIf {
            it.intentGeneration == connectGeneration.get() &&
                it.nativeAttempt == tunnel.state.value.attemptId &&
                tunnel.state.value.status == TunnelStatus.RUNNING
        }
        if (installed != null) return keyOf(installed.desiredSnapshot.profiles.firstOrNull { it.id == installed.profileId })
        val saved = state.value.saved
        return keyOf(saved.profiles.firstOrNull { it.id == saved.selectedProfileId })
    }

    private fun takeActiveBudget(): Boolean =
        activeProfileKey()?.let { handshakeBudget.tryTake(it, elapsedMs()) } ?: true

    /**
     * Wait for a slot on the original server, checking the launch on each tick.
     * A missing key never authorizes switching to a different server's budget.
     */
    private fun awaitBudgetShowing(
        profileId: String,
        ticket: Long,
        key: HandshakeKey?,
        current: () -> Boolean
    ): Boolean {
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
            if (probeTickets[profileId] != ticket || !current()) return false
            val now = elapsedMs()
            taken = key == null || handshakeBudget.tryTake(key, now)
            if (!taken) {
                if (probeTickets[profileId] != ticket) return false
                val wait = handshakeBudget.waitMs(checkNotNull(key), now)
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
        activeProfileKey()?.let { handshakeBudget.waitMs(it, elapsedMs()) } ?: 0L

    /** Folder configs that may be tried now: same folder with auto-switch, not this one, not resting. */
    private fun freeCandidates(saved: StoredState, failedId: String): List<StoredProfile> {
        val failed = saved.profiles.firstOrNull { it.id == failedId } ?: return emptyList()
        val folder = saved.groups.firstOrNull { it.id == failed.groupId && it.autoSwap } ?: return emptyList()
        val now = System.currentTimeMillis()
        val eligible = saved.profiles.filter { it.groupId == failed.groupId && !penalties.isResting(it.id, now) }.associateBy { it.id }
        return folderReadings(saved).order(folder.connection, eligible.keys.toList(), failedId, now).mapNotNull(eligible::get)
    }

    private fun msSinceNetworkChange(): Long =
        networkChangedAt?.let { (elapsedMs() - it).coerceAtLeast(0L) } ?: Long.MAX_VALUE

    /** Same rule as Android: a failed core switches on its second failure in a row, or after the quick tries. */
    private fun coreFailureSwitches(failedId: String, attempt: Int): Boolean {
        val hasFree = freeCandidates(state.value.saved, failedId).isNotEmpty()
        if (!hasFree) return false
        if (SimpleRecovery.exhausted(attempt, state.value.saved.quickAttempts)) return true
        return LinkJudge.decide(
            !state.value.waitingForNetwork, LinkFailure.ENGINE_ERROR, attempt,
            msSinceNetworkChange(), hasFree
        ) == LinkDecision.SWITCH_NOW
    }

    /** Nothing answered this round while the core runs: hold, count the round, look again later (same as Android). */
    private fun silentRound(failedId: String, detail: String, ticket: Long, proof: Long) {
        if (!wantsSession(ticket) || proof != proofRevision.get() || !stillOnLink()) return
        val rounds = silentRounds.incrementAndGet()
        val hold = if (rounds >= LinkJudge.ALL_SILENT_ROUNDS) LinkHold.ALL_SILENT else LinkHold.JAMMED
        val now = elapsedMs()
        if (rounds == LinkJudge.STALE_CORE_ROUND && now - lastRestartAt >= LinkJudge.STALE_CORE_GAP_MS && desiredConnection) {
            // A core that kept a broken pool is started once more, at most every 10 min.
            tunnel.logDiagnostic(RestartLog.line("stale-core", rounds, 0L, "profile=$failedId"))
            mutable.update { it.copy(hold = hold, healthMessage = LinkJudge.holdMessage(hold)) }
            val request = ReserveCheck(ticket, proof)
            if (request.saved.selectedProfileId == failedId) AutomaticStart(request, failedId).run()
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
    private fun actOnLinkFailure(ticket: Long, failedId: String, failure: LinkFailure, failures: Int, detail: String, proof: Long) {
        if (!wantsSession(ticket) || proof != proofRevision.get() || !stillOnLink()) return
        val request = ReserveCheck(ticket, proof)
        val saved = request.saved
        val profile = saved.profiles.firstOrNull { it.id == failedId } ?: return
        val hasAlternative = freeCandidates(saved, profile.id).isNotEmpty()
        if (pauseIfOffline(ticket)) return
        if (!wantsSession(ticket) || proof != proofRevision.get() || !stillOnLink()) return
        val since = msSinceNetworkChange()
        when (LinkJudge.decide(true, failure, failures, since, hasAlternative)) {
            LinkDecision.WAIT_FOR_NETWORK ->
                // A failed probe is not evidence that ingress is dead: keep the guard and routes.
                mutable.update { it.copy(healthMessage = LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK), waitingForNetwork = true) }
            LinkDecision.HOLD -> if (since in 0 until LinkJudge.SETTLE_MS) {
                // The network appeared a moment ago: nothing is blamed on the config yet.
                holdJammed()
                holdRequest.set(LinkJudge.SETTLE_RECHECK_MS)
            } else {
                penalties.fail(failedId, System.currentTimeMillis())
                silentRound(failedId, detail, ticket, proof)
            }
            LinkDecision.SWITCH_NOW -> {
                // The core and its live connections stay until a checked replacement answered.
                penalties.fail(failedId, System.currentTimeMillis())
                holdJammed()
                mutable.update { it.copy(healthMessage = LinkJudge.message(LinkDecision.SWITCH_NOW)) }
                if (!tryFailover(failedId, request) && request.sameSession()) {
                    if (request.unchanged()) {
                        silentRound(failedId, "$detail · другой рабочий конфиг в папке не найден", ticket, proof)
                    } else {
                        withShelf {
                            if (request.sameSession()) {
                                holdRequest.set(LinkJudge.SETTLE_RECHECK_MS)
                                mutable.update { it.copy(healthMessage = "Настройки папки изменились. Проверим связь ещё раз.") }
                            }
                        }
                    }
                }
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
    private fun checkOneBackup(request: ReserveCheck, activeId: String) {
        if (tunnel.state.value.status != TunnelStatus.RUNNING || !request.current()) return
        val saved = request.saved
        val current = saved.profiles.firstOrNull { it.id == activeId } ?: return
        if (saved.groups.none { it.id == current.groupId && it.autoSwap }) return
        val members = saved.profiles.filter { it.groupId == current.groupId }.map { it.id }
        val id = backupRotation.next(members, current.id) ?: return
        val profile = saved.profiles.firstOrNull { it.id == id } ?: return
        sampleBackup(request, profile)
    }

    private fun sampleBackup(request: ReserveCheck, profile: StoredProfile) {
        if (!EndpointProbe.isTcp(profile)) return
        val check = beginCheck(profile) ?: return
        val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access
        val route = BackupReach.route(access != null, tcp = true, userAsked = false)
        val result = when (route) {
            ReachRoute.SKIP -> return
            ReachRoute.TUNNEL -> {
                if (access == null || !request.current() || !takeActiveBudget()) return
                EndpointProbe.checkThroughTunnel(profile, access, timeoutMs = 8_000)
            }
            ReachRoute.DIRECT -> {
                if (!takeCandidateBudget(profile, request) || !request.current()) return
                EndpointProbe.check(profile, timeoutMs = 8_000, tlsHandshake = false)
            }
        }
        if (!request.current()) return
        withShelf {
            if (request.unchanged() && request.sameSession()) {
                measurements.server(
                    check,
                    BackupHealth(result.latencyMs != null, result.latencyMs, System.currentTimeMillis(), route == ReachRoute.TUNNEL)
                )
            }
        }
    }

    /**
     * Looks for a folder config that passes a real check (a second core makes a request through it), one at a
     * time with a random gap and within each server's handshake budget. Resting configs are skipped; a candidate
     * that did not answer rests. The caller has already marked [failedProfileId] as failed.
     */
    private fun tryFailover(failedProfileId: String, request: ReserveCheck): Boolean {
        val saved = request.saved
        val failed = saved.profiles.firstOrNull { it.id == failedProfileId } ?: return false
        val group = saved.groups.firstOrNull { it.id == failed.groupId && it.autoSwap } ?: return false
        val captions = saved.libraryLabels()
        val groupName = captions.folders.getValue(group.id)
        val candidates = freeCandidates(saved, failedProfileId)
        fun current() = request.current()
        val attempts = mutableListOf(
            FailoverAttempt(
                captions.profiles.getValue(failed.id),
                state.value.probes[failed.id]?.let(::attemptReason)
                    ?: "нет ответа",
                System.currentTimeMillis(), failed.id
            ),
        )
        for ((index, candidate) in candidates.withIndex()) {
            val label = captions.profiles.getValue(candidate.id)
            // Sequential with a random pause, the same rule as on Android: no burst of handshakes.
            if (index > 0) {
                try {
                    Thread.sleep(LinkJudge.candidateGapMs())
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            if (!current()) return false
            val check = beginCheck(candidate) ?: continue
            if (!takeCandidateBudget(candidate, request)) continue
            if (!current()) return false
            // One TLS handshake per budget slot, as on Android: a plain TCP connect (no SNI) to see the server,
            // then the one real handshake — a request through it by the second core.
            val tcp = EndpointProbe.check(candidate, timeoutMs = LinkCheck.TIMEOUT_MS, tlsHandshake = false)
            if (!current()) return false
            val outbound = (diagnosticCheck ?: ::checkOutbound)(candidate, saved)
            if (!current()) return false
            val probe = tcp.copy(tunnelLatencyMs = outbound.latencyMs, tunnelMessage = outbound.message, pathMeasured = true)
            withShelf {
                if (!request.unchanged() || !request.sameSession()) return false
                measurements.path(check, outbound.latencyMs, System.currentTimeMillis())
                mutable.update { it.copy(probes = it.probes + (candidate.id to probe)) }
                if (probe.tunnelLatencyMs == null) penalties.fail(candidate.id, System.currentTimeMillis())
            }
            if (probe.tunnelLatencyMs != null) {
                val replacement = DesktopReplacement(candidate.id, captions.profiles.getValue(failed.id), label, groupName)
                return AutomaticStart(request, candidate.id, replacement).run()
            }
            attempts += FailoverAttempt(label, attemptReason(probe), System.currentTimeMillis(), candidate.id)
        }
        val now = System.currentTimeMillis()
        if (!current()) return false
        val members = saved.profiles.filter { it.groupId == group.id }.map { it.id }
        val wait = (penalties.nextFreeAt(members, now) ?: now) - now
        val label = RecheckJitter.label(wait.coerceAtLeast(RecheckJitter.MIN_MS))
        withShelf {
            if (!request.unchanged() || !request.sameSession()) return false
            mutable.update {
                it.copy(
                    message = "В папке «$groupName» нет доступной замены · запасные снова проверим через $label",
                    tried = FailoverReport.merge(it.tried, groupName, attempts, label, group.id),
                )
            }
        }
        return false
    }

    /** A candidate check fits its server's budget now or after a short wait (≤ CANDIDATE_BUDGET_WAIT_MS), else it is skipped. */
    private fun takeCandidateBudget(candidate: StoredProfile, request: ReserveCheck): Boolean {
        val key = keyOf(candidate) ?: return true
        val wait = handshakeBudget.waitMs(key, elapsedMs())
        if (wait > LinkJudge.CANDIDATE_BUDGET_WAIT_MS) {
            tunnel.logDiagnostic("Конфиг «${candidate.name}» пропущен: лимит новых соединений к серверу")
            return false
        }
        if (wait > 0L) {
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return request.unchanged() && request.sameSession() && handshakeBudget.tryTake(key, elapsedMs())
    }

    private fun attemptReason(probe: ProbeResult): String = when {
        probe.latencyMs == null -> probe.message.ifBlank { "сервер не отвечает" }
        else -> probe.tunnelMessage.ifBlank { "сервер отвечает, но трафик через него не идёт" }
    }

    private fun prepareRuleSets(saved: StoredState) {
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

    /** The same profile can reconnect behind a modal sheet. Only its original launch may be stopped. */
    internal fun disconnectIfCurrent(attemptId: Long): Boolean = synchronized(connectLock) {
        val live = tunnel.state.value
        val source = activeSimpleConnection ?: return@synchronized false
        if (attemptId != live.attemptId ||
            live.status != TunnelStatus.RUNNING ||
            !wantsSession(source.intentGeneration) ||
            tunnel.captureRunningLaunch() !== source.launch
        ) {
            return@synchronized false
        }
        disconnect()
        true
    }

    /** Stop completion is published by the process before its observer can take connectLock.
     * A fresh user request may arrive between the two. Consume that completion exactly once.
     */
    private fun finishConfirmedStop() {
        val ticket = pendingStop ?: return
        if (tunnel.state.value.status == TunnelStatus.STOPPED) finishStop(ticket, TunnelStatus.STOPPED)
    }

    private fun finishStop(ticket: Long, status: TunnelStatus) {
        if (pendingStop != ticket || ticket != connectGeneration.get() || desiredConnection) return
        pendingStop = null
        mutable.update { it.afterWorker() }
        sessionTrail.record(state.value.vpnStatus(tunnel.state.value), null)
        updateAppTraffic()
        if (status == TunnelStatus.STOPPED) boostRuntime.retireRoutes()
    }

    fun disconnect() {
        synchronized(connectLock) {
            forgetRunning()
            tunnel.noteUserStop()
            desiredConnection = false
            val stopTicket = advanceIntent(reason = "Сеанс остановлен.")
            pendingStop = stopTicket
            tunnel.stop()
            boostScope.launch(stopDispatcher) {
                val result = tunnel.state.first { it.status != TunnelStatus.STOPPING }
                synchronized(connectLock) { finishStop(stopTicket, result.status) }
            }
            // Stop means normal connectivity right away, with nothing left blocked.
            releaseGuard()
            activeAppProxy = null
            updateAppTraffic()
            mutable.update {
                it.copy(
                    message = "", tried = null, hold = null, connectionError = null, recoveryPending = false,
                    reserveNotBeforeMs = null, replacement = null,
                    waitingForNetwork = false, reachability = TunnelReachability.UNCHECKED, healthMessage = "",
                    tunnelLatencyMs = null
                ).afterWorker(stopping = true)
            }
            sessionTrail.record(state.value.vpnStatus(tunnel.state.value), null)
        }
    }

    internal fun runningHealthUrl(): String? = synchronized(connectLock) {
        activeSimpleConnection?.takeIf {
            desiredConnection &&
                it.intentGeneration == connectGeneration.get() &&
                tunnel.captureRunningLaunch() === it.launch
        }?.desiredSnapshot?.healthUrl
    }

    internal val guardState get() = simpleGuard.status

    internal fun runningMode(): RunMode? = synchronized(connectLock) {
        activeSimpleConnection?.takeIf {
            desiredConnection &&
                (
                    it.intentGeneration == connectGeneration.get() ||
                        state.value.recoveryPending
                    )
        }?.mode
    }

    internal fun runningProfileId(): String? = runningSimpleConnection()?.profileId

    private fun runningSimpleConnection(): WindowsSimpleConnection? {
        if (state.value.changingConnection || tunnel.state.value.status != TunnelStatus.RUNNING) return null
        return synchronized(connectLock) {
            val connection = activeSimpleConnection ?: return@synchronized null
            connection.takeIf { desiredConnection && tunnel.captureRunningLaunch() === connection.launch }
        }
    }

    /** Report only a running VPN whose profile/settings still match the applied launch. */
    fun connectedVpnProfileId(): String? = synchronized(connectLock) {
        val connection = activeSimpleConnection ?: return@synchronized null
        connection.profileId.takeIf {
            connection.mode == RunMode.FULL_VPN &&
                desiredConnection &&
                tunnel.captureRunningLaunch() === connection.launch &&
                connectGeneration.get() == connection.intentGeneration &&
                state.value.saved == connection.desiredSnapshot
        }
    }

    internal fun expertOrigin(
        visible: StoredState? = null,
        shown: TunnelSnapshot? = null,
    ): WindowsModeOrigin? = withShelf {
        val live = tunnel.state.value
        val saved = state.value.saved
        if (expertReserved.value ||
            connectBusy.get() ||
            switchBusy.get() ||
            state.value.changingConnection ||
            live.status == TunnelStatus.STOPPING ||
            live.failure == TunnelFailure.STOP_UNCONFIRMED ||
            visible != null &&
            visible != saved ||
            shown != null &&
            (shown.status != live.status || shown.attemptId != live.attemptId)
        ) {
            return@withShelf null
        }
        val launch = tunnel.captureRunningLaunch()
        if (live.status == TunnelStatus.RUNNING &&
            launch == null ||
            !activeOrRecovering(live) &&
            tunnel.hasOwnedProcess()
        ) {
            return@withShelf null
        }
        WindowsModeOrigin(
            saved, connectGeneration.get(), desiredConnection, live.status, live.attemptId, launch,
            connectedVpnProfileId()
        )
    }

    internal fun expertReservationCurrent(ticket: Long, saved: StoredState) = withShelf {
        expertReserved.value &&
            !desiredConnection &&
            connectGeneration.get() == ticket &&
            state.value.saved == saved &&
            !tunnel.hasOwnedProcess()
    }

    /** The consent check and the retirement of the current attempt share the same intent lock. */
    internal fun reserveExpertMode(
        expected: WindowsModeOrigin,
        stillDesired: () -> Boolean = { true },
    ): Long = synchronized(connectLock) {
        val nextGeneration = synchronized(this) {
            check(expected.sameAs(expertOrigin()) && stillDesired()) { WindowsExpertRequest.CHANGED }
            check(expertReserved.compareAndSet(false, true)) { "Эксперт уже запускается" }
            val next = advanceIntent()
            simpleRestoreLease = WindowsSimpleRestoreLease.capture(
                activeSimpleConnection, expected.launched,
                desiredConnection, expected.generation, next, expected.saved
            )
            desiredConnection = false
            next
        }
        try {
            check(tunnel.stop(waitForExit = true)) {
                "Предыдущее подключение ещё работает. Эксперт не запущен."
            }
            // Expert owns the VPN now: the next sign-in must not bring the basic VPN back instead.
            forgetRunning()
            releaseGuard()
            activeAppProxy = null
            updateAppTraffic()
            mutable.update {
                it.copy(
                    reachability = TunnelReachability.UNCHECKED, healthMessage = "", tunnelLatencyMs = null,
                    tried = null, hold = null, replacement = null, reserveNotBeforeMs = null,
                    recoveryPending = false, waitingForNetwork = false
                )
            }
        } catch (error: Exception) {
            simpleRestoreLease = null
            expertReserved.value = false
            throw error
        }
        nextGeneration
    }

    /** Only call after the Expert host confirms shutdown or its owned process has exited. */
    fun releaseExpertMode(restorePrevious: Boolean = false) {
        synchronized(connectLock) {
            if (!expertReserved.compareAndSet(true, false)) return
            val lease = simpleRestoreLease
            simpleRestoreLease = null
            synchronized(this) restore@{
                if (restorePrevious &&
                    lease?.permitsRestore(
                        connectGeneration.get(), state.value.saved,
                        tunnel.hasOwnedProcess()
                    ) == true
                ) {
                    simpleRestriction()?.let { restriction ->
                        desiredConnection = false
                        reportConnectionError(restriction)
                        return@restore
                    }
                    restoreSimpleSession(lease.connection)
                }
            }
        }
    }

    /** The launch is restored byte-for-byte except for unavailable optional routes. A reply is never restored. */
    private fun restoreSimpleSession(previous: WindowsSimpleConnection) {
        val ticket = beginSimple(resetFailover = true)
        try {
            val restored = prepareRestoredBoost(previous.launch.config, previous.boost, previous.boostPause)
            val launch = WindowsLaunchSnapshot(previous.launch.executable, restored.json)
            val userProxy = if (previous.mode == RunMode.PROXY) {
                checkNotNull(LocalListeners.userProxy(launch.config)) { "Нет данных для входа в локальный прокси" }
            } else {
                null
            }
            prepareSimpleAccess(
                launch.executable, previous.mode, previous.desiredSnapshot.crashGuard,
                userProxy, LocalListeners.appProxy(launch.config)
            )
            lastRestartAt = elapsedMs()
            val nativeAttempt = tunnel.start(launch)
            activeSimpleConnection = WindowsSimpleConnection(
                launch, previous.profileId, previous.mode,
                previous.desiredSnapshot, ticket, nativeAttempt, restored.plan, restored.pause
            )
            mutable.update { it.copy(message = "Эксперт не запущен · восстанавливаем предыдущее подключение") }
        } catch (error: Exception) {
            desiredConnection = false
            activeAppProxy = null
            releaseGuard()
            updateAppTraffic()
            reportConnectionError(UserText.withReason("Не удалось восстановить предыдущее подключение", error))
        } finally {
            finishWorker(connectBusy)
        }
    }

    fun workspaceDirectory(): Path = store.workDirectory()

    /** A form must not overwrite a concurrent import, profile edit or selection. */
    fun commitWorkspaceInventoryIfUnchanged(before: TransferBundle, after: TransferBundle) {
        check(
            change { saved ->
                check(TransferCodec.decode(DesktopTransfer.export(saved)) == before) {
                    "Список конфигов изменился. Обновите форму перед сохранением."
                }
                DesktopTransfer.materializeWorkspace(saved, after)
            }
        ) { "Не удалось сохранить внешний выход" }
    }

    private fun change(block: (StoredState) -> StoredState): Boolean {
        synchronized(this) {
            if (loaded.isFailure) {
                showMessage("Файл конфигов повреждён. Изменения не сохранены.")
                return false
            }
            val next = block(mutable.value.saved).withValidSource().withExplicitDns()
            runCatching { store.save(next) }.onFailure { error ->
                showMessage(
                    if (error is LibraryChangedOnDisk) {
                        "Библиотека изменилась на диске. Правка не записана. Откройте LerNET заново перед сохранением."
                    } else {
                        UserText.withReason("Не удалось сохранить", error)
                    }
                )
                return false
            }
            boostSource = next.boostSource()
            // The profile id can survive a refresh, an editor save or an undo. Never attach the
            // previous endpoint's result (or a reply still in flight) to a replacement.
            val before = mutable.value.saved
            if (next != before) libraryRevision.incrementAndGet()
            if (next != before && pendingStart.value != null) {
                pendingStart.value = null
                showMessage("Параметры подключения изменились. Проверьте кассету и нажмите «Подключить» ещё раз.")
            }
            val retired = if (before.profiles == next.profiles) {
                emptySet()
            } else {
                val fresh = next.profiles.associateBy { it.id }
                before.profiles.filter { prior ->
                    val now = fresh[prior.id]
                    now == null ||
                        prior.selectedOutbound != now.selectedOutbound ||
                        prior.dnsJson != now.dnsJson ||
                        prior.dnsPolicy != now.dnsPolicy
                }.mapTo(mutableSetOf()) { it.id }
            }
            retired.forEach { probeTickets.remove(it) }
            mutable.update { current ->
                current.copy(
                    saved = next,
                    probes = if (retired.isEmpty()) current.probes else current.probes - retired,
                    networkWarning = if (current.saved.selectedProfileId != next.selectedProfileId) "" else current.networkWarning
                )
            }
            DiagnosticLevels.apply(next.logLevel)
            return true
        }
    }

    override fun close() {
        stopSubscriptionRequests()
        val stopped = synchronized(connectLock) {
            activeSimpleConnection?.let(::rememberRunning)
            desiredConnection = false
            advanceIntent()
            val confirmed = tunnel.stop(waitForExit = true)
            releaseGuard()
            confirmed
        }
        if (stopped) {
            sessionMarks.closedCleanly()
            runBlocking { withTimeoutOrNull(1_200) { boostRuntime.retireRoutes()?.join() } }
        } else {
            tunnel.logDiagnostic("Остановка ядра при выходе не подтверждена")
        }
        monitorOpen = false
        boostScope.cancel()
        monitorThread.interrupt()
        pathWorker.close()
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
    ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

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
    if (profiles.none { it.dnsPolicy == "SYSTEM" }) {
        this
    } else {
        copy(profiles = profiles.map { if (it.dnsPolicy == "SYSTEM") it.copy(dnsPolicy = defaultDnsPolicy) else it })
    }

/** Import result line; unused parts of the config are named on screen, not only in the journal. */
internal fun importMessage(added: Int, unusedParts: List<String>, skipped: String? = null): String = listOfNotNull(
    "Добавлено конфигов: $added",
    unusedParts.takeIf { it.isNotEmpty() }?.let { "Эти части конфига не используются: ${it.joinToString("; ")}" },
    skipped,
).joinToString(". ")
