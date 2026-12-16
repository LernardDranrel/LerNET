package app.lernet.desktop

import app.lernet.config.net.OkHttpTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.redact.SecretRedactor
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.LinkFailure
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.text.UserText
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class DesktopController internal constructor(
    private val store: DesktopStore = DesktopStore(),
    private val simpleGuard: SimpleTunnelGuard = SimpleTunnelGuard(),
    process: WindowsBoxProcess = WindowsBoxProcess(store.workDirectory()),
    private val runtime: WindowsRuntime = WindowsRuntime(),
    private val checks: WindowsLinkChecks = WindowsLinkChecks(),
    importer: ImportCoordinator = ImportCoordinator(OkHttpTextFetcher()),
    initialLibrary: LibraryAccess.Open? = null,
    signInSync: (Boolean) -> WindowsAutostart.Outcome = { WindowsAutostart.sync(it) },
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
    private val connectLock = Any()
    internal val shelf = DesktopShelf(store, connectLock, initialLibrary)
    internal val sessionMarks get() = shelf.sessionMarks
    private val mutable = shelf.mutable
    val state = shelf.state
    private val pendingStart = shelf.pendingStart
    internal val startRequest = shelf.startRequest
    internal val routes = DesktopRouteDrafts(shelf)

    private val hints = DesktopTrafficHints(checks)

    val tunnel = process.also { process ->
        if (shelf.readable) process.setJournalLimit(state.value.saved.journalMaxMb)
        process.lineListener = hints::line
    }
    init {
        desktopDiagnostic = { line -> runCatching { tunnel.logDiagnostic(line) } }
    }
    val tracer = WindowsTracer()
    internal val liveSession = DesktopSession(connectLock, shelf, tunnel, checks)
    internal val assembly = DesktopAssembly(store.workDirectory(), runtime.coreApi, state, liveSession::runningProfileId)
    private val access = DesktopAccess(liveSession, simpleGuard).also { tunnel.lifecycle = it }
    private val signIn = DesktopSignIn(liveSession)
    internal val sites = DesktopSites(liveSession)
    internal val runtimeFiles = DesktopCoreFiles(store, tunnel, runtime, checks, shelf)
    private val probePool = Executors.newSingleThreadExecutor { task ->
        Thread(task, "lernet-windows-probe").apply { isDaemon = true }
    }
    internal val probes = DesktopProbes(liveSession, runtimeFiles, probePool)

    /** Configs that died rest 2 → 10 → 30 min; kept in the work folder, so the list survives a restart. */
    internal val penalties = ConfigPenalties().also { list ->
        val file = store.workDirectory().resolve(PENALTIES_FILE)
        list.decode(runCatching { Files.readString(file) }.getOrNull(), System.currentTimeMillis())
        list.onChange = { encoded ->
            runCatching { Files.writeString(file, encoded) }
                .onFailure { tunnel.logDiagnostic("Не удалось сохранить список отдыхающих конфигов: ${it.javaClass.simpleName}") }
        }
    }

    internal val expertOwnership = liveSession.expertReserved.asStateFlow()
    private var pendingStop: Long? = null
    private val boostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val boostRuntime =
        BoostRuntime(
            boostScope, BoostJournal.openAsync(boostScope, store.workDirectory().resolve("boost-measurements.jsonl")),
            ruleDirectory = store.workDirectory().resolve("boost-routes")
        )

    internal val trafficLog = DesktopLiveTraffic(liveSession, boostScope)
    private var pendingQuick: QuickAttempt? = null

    private var simpleRestoreLease: WindowsSimpleRestoreLease? = null

    private val retry = DesktopRetry(liveSession, simpleGuard, penalties, ::restart)

    private fun restart(ticket: Long) {
        launcher.restart(ticket)
    }

    private val backups: DesktopBackups = DesktopBackups(liveSession, runtimeFiles, probePool, penalties, ::startBackup)
    private val paths = DesktopPathChecks(
        liveSession, runtime, hints, retry.silentRounds, retry::onConfigWorks, ::pathFailed
    )
    private val network = DesktopNetworkChanges(liveSession, paths, backups, retry, trafficLog, tracer) { access.updateAppTraffic(it) }
    private val recovery = DesktopRecovery(liveSession, paths, backups, retry, network, ::startBackup)

    private fun pathFailed(sample: WindowsSimpleConnection, failure: LinkFailure, detail: String, proof: Long) {
        recovery.pathFailed(sample, failure, detail, proof)
    }

    private fun startBackup(request: ReserveCheck, id: String, replacement: DesktopReplacement?): Boolean =
        launcher.backup(request, id, replacement)

    val pathReading = paths.pathReading
    fun checkPathNow() = paths.checkPathNow()

    private fun coreRunning(sample: WindowsSimpleConnection) {
        signIn.rememberRunning(sample)
        trafficLog.endObservation()
        startBoost(sample)
    }

    private val mounted = DesktopMounted(shelf, ::holdingSimpleSource, ::simpleProfiles) { expertLibrary?.invoke() }
    internal val subscriptions = DesktopFeedUpdates(shelf, store, importer, mounted, tunnel)
    internal val imports = DesktopImports(shelf, importer, mounted, subscriptions)
    internal val library = DesktopLibraryEdits(shelf, mounted, assembly, subscriptions)
    internal val archives = DesktopArchives(shelf, tunnel, library::invalidateUndo)
    internal val settings = DesktopSettings(shelf, tunnel, signInSync)
    internal val journal = DesktopJournal(tunnel, ::showMessage)

    private val workers = DesktopWorkers(liveSession)
    private val launcher = DesktopLaunch(
        liveSession, workers, retry, paths, assembly, runtimeFiles, access, signIn,
        DesktopLaunchEvents(::simpleRestriction, ::beginSimple, ::reportConnectionError)
    )
    internal val changes = DesktopSwitch(liveSession, workers, assembly, ::simpleRestriction, { advanceIntent(it) }, launcher::confirmed) {
        liveSession.desired = false
        if (tunnel.state.value.failure != TunnelFailure.STOP_UNCONFIRMED) access.releaseGuard()
        reportConnectionError(it)
    }
    internal val choices = DesktopChoices(liveSession, changes, backups, workers, ::finishConfirmedStop)
    internal val modes = DesktopModes(liveSession, changes)

    fun traceServer(server: String) {
        if (server.isNotBlank()) tracer.trace(server)
    }

    /** Always take the session lock before the store lock, as in an explicit source change. */
    private inline fun <T> withShelf(block: () -> T): T = shelf.withSession(block)

    private fun holdingSimpleSource(): Boolean = mutable.value.changingConnection ||
        liveSession.desired ||
        tunnel.state.value.status in setOf(TunnelStatus.RUNNING, TunnelStatus.RECONNECTING, TunnelStatus.STARTING) ||
        tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED

    private fun simpleProfiles(): Set<String> = buildSet {
        liveSession.active?.profileId?.let(::add)
        mutable.value.saved.selectedProfileId?.let(::add)
        boostRuntime.activity.value.services.values.mapNotNullTo(this) { it.profileId }
    }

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

    fun dismissConnectionError() {
        mutable.update { it.copy(connectionError = null) }
    }

    /** All power keys, including the tray, bind consent to the same member and library. */
    fun connect() {
        withShelf {
            finishConfirmedStop()
            simpleRestriction()?.let {
                reportConnectionError(it)
                return
            }
            if (liveSession.expertReserved.value) {
                advanceIntent()
                reportConnectionError(EXPERT_ACTIVE)
                return
            }
            if (!liveSession.open || workers.busy || holdingSimpleSource()) return
            val saved = state.value.saved
            val folder = saved.selectedFolderId
            val id = folder ?: saved.selectedProfileId
            val choice = id?.let { choices.selection(saved, it, folder != null, tunnel.state.value) }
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
        if (!liveSession.choiceCurrent(choice) || choice.active) return
        if (choice.before != choice.updated && !change { choice.updated }) return
        launcher.confirmed(null, state.value.saved, null)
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
        if (!liveSession.open || workers.busy || holdingSimpleSource() || !liveSession.choiceCurrent(choice)) {
            showMessage("Сеанс или кассета изменились. Проверьте источник и нажмите «Подключить» ещё раз.")
            return false
        }
        simpleRestriction()?.let {
            reportConnectionError(it)
            return false
        }
        return true
    }

    internal fun reportResume(issue: ResumeIssue?) = signIn.report(issue)

    /** Restore the confirmed member, using normal recovery if it is now unavailable.
     * Starting a different folder member here could also change the mode via its override. */
    internal fun resumeAtSignIn() = synchronized(connectLock) {
        val saved = state.value.saved
        if (!saved.autostart || liveSession.desired || liveSession.expertReserved.value) return@synchronized
        if (!sessionMarks.matchesLaunch(saved, WindowsElevation.isElevated)) {
            reportResume(ResumeIssue.UNVERIFIED)
            return@synchronized
        }
        launcher.atSignIn(saved)
    }

    /** All intent changes share connectLock with stop, launch admission, and the health acknowledgement. */
    private fun advanceIntent(quick: QuickAttempt? = null, reason: String = "Состояние сеанса изменилось."): Long {
        pendingStart.value = null
        pendingStop = null
        if (pendingQuick !== quick) pendingQuick?.refuse(reason)
        retry.cancel()
        pendingQuick = quick
        paths.invalidate()
        boostRuntime.detach()
        trafficLog.boostTraffic.clear()
        trafficLog.endObservation()
        return liveSession.generation.incrementAndGet()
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
            return liveSession.wants(connection.intentGeneration) &&
                observed.status == TunnelStatus.RUNNING &&
                observed.attemptId == connection.nativeAttempt
        }
        trafficLog.boostTraffic.beginSession()
        boostRuntime.attach(
            connection, plan,
            BoostAccess(
                ownsSession = ::owns,
                enabled = { shelf.boostSource?.folderId == plan.folderId },
                pauseReason = { liveSession.boostPauseReason(plan) },
                network = { liveSession.boostNetwork },
                probe = { candidate, url ->
                    if (!owns() || candidate.handshake?.let { checks.handshakeBudget.tryTake(it, checks.elapsedMs()) } == false) {
                        null
                    } else {
                        runtime.coreApi.probeBoost(candidate.tag, url, 5_000)
                    }
                },
                select = { selector, tag -> synchronized(connectLock) { owns() && runtime.coreApi.selectBoost(selector, tag) } },
                traffic = { trafficLog.boostTraffic.sample(System::currentTimeMillis) },
                networkRevision = { liveSession.measurements.generation },
            )
        )
    }

    private fun beginSimple(resetFailover: Boolean, quick: QuickAttempt?): Long {
        liveSession.desired = true
        val next = advanceIntent(quick)
        workers.startLaunch()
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
        access.updateAppTraffic()
        return next
    }

    private fun reportConnectionError(message: String, routeOwnerId: String? = null) {
        tunnel.logDiagnostic("Подключение не запущено: $message")
        mutable.update { it.copy(message = message, connectionError = ConnectionError(message, routeOwnerId)) }
    }

    /** The same profile can reconnect behind a modal sheet. Only its original launch may be stopped. */
    internal fun disconnectIfCurrent(attemptId: Long): Boolean = synchronized(connectLock) {
        val live = tunnel.state.value
        val source = liveSession.active ?: return@synchronized false
        if (attemptId != live.attemptId ||
            live.status != TunnelStatus.RUNNING ||
            !liveSession.wants(source.intentGeneration) ||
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
        if (pendingStop != ticket || ticket != liveSession.generation.get() || liveSession.desired) return
        pendingStop = null
        mutable.update { workers.status(it) }
        trafficLog.sessionTrail.record(state.value.vpnStatus(tunnel.state.value), null)
        access.updateAppTraffic()
        if (status == TunnelStatus.STOPPED) boostRuntime.retireRoutes()
    }

    fun disconnect() {
        synchronized(connectLock) {
            signIn.forgetRunning()
            tunnel.noteUserStop()
            liveSession.desired = false
            val stopTicket = advanceIntent(reason = "Сеанс остановлен.")
            pendingStop = stopTicket
            tunnel.stop()
            boostScope.launch(runtime.stopDispatcher) {
                val result = tunnel.state.first { it.status != TunnelStatus.STOPPING }
                synchronized(connectLock) { finishStop(stopTicket, result.status) }
            }
            // Stop means normal connectivity right away, with nothing left blocked.
            access.clear()
            mutable.update {
                val stopped = it.copy(
                    message = "", tried = null, hold = null, connectionError = null, recoveryPending = false,
                    reserveNotBeforeMs = null, replacement = null,
                    waitingForNetwork = false, reachability = TunnelReachability.UNCHECKED, healthMessage = "",
                    tunnelLatencyMs = null
                )
                workers.status(stopped, stopping = true)
            }
            trafficLog.sessionTrail.record(state.value.vpnStatus(tunnel.state.value), null)
        }
    }

    internal val guardState get() = simpleGuard.status

    internal fun expertOrigin(
        visible: StoredState? = null,
        shown: TunnelSnapshot? = null,
    ): WindowsModeOrigin? = withShelf {
        val live = tunnel.state.value
        val saved = state.value.saved
        val changing = liveSession.expertReserved.value || workers.busy || state.value.changingConnection
        val stopping = live.status == TunnelStatus.STOPPING || live.failure == TunnelFailure.STOP_UNCONFIRMED
        val stale = shown != null && (shown.status != live.status || shown.attemptId != live.attemptId)
        if (changing || stopping || stale) return@withShelf null
        if (visible != null && visible != saved) return@withShelf null
        val launch = tunnel.captureRunningLaunch()
        if (live.status == TunnelStatus.RUNNING &&
            launch == null ||
            !liveSession.activeOrRecovering(live) &&
            tunnel.hasOwnedProcess()
        ) {
            return@withShelf null
        }
        WindowsModeOrigin(
            saved, liveSession.generation.get(), liveSession.desired, live.status, live.attemptId, launch,
            liveSession.connectedVpnProfileId()
        )
    }

    internal fun expertReservationCurrent(ticket: Long, saved: StoredState) = withShelf {
        liveSession.expertReserved.value &&
            !liveSession.desired &&
            liveSession.generation.get() == ticket &&
            state.value.saved == saved &&
            !tunnel.hasOwnedProcess()
    }

    /** The consent check and the retirement of the current attempt share the same intent lock. */
    internal fun reserveExpertMode(
        expected: WindowsModeOrigin,
        stillDesired: () -> Boolean = { true },
    ): Long = synchronized(connectLock) {
        val nextGeneration = synchronized(shelf) {
            check(expected.sameAs(expertOrigin()) && stillDesired()) { WindowsExpertRequest.CHANGED }
            check(liveSession.expertReserved.compareAndSet(false, true)) { "Эксперт уже запускается" }
            val next = advanceIntent()
            simpleRestoreLease = WindowsSimpleRestoreLease.capture(
                liveSession.active, expected.launched,
                liveSession.desired, expected.generation, next, expected.saved
            )
            liveSession.desired = false
            next
        }
        try {
            check(tunnel.stop(waitForExit = true)) {
                "Предыдущее подключение ещё работает. Эксперт не запущен."
            }
            // Expert owns the VPN now: the next sign-in must not bring the basic VPN back instead.
            signIn.forgetRunning()
            access.clear()
            mutable.update {
                it.copy(
                    reachability = TunnelReachability.UNCHECKED, healthMessage = "", tunnelLatencyMs = null,
                    tried = null, hold = null, replacement = null, reserveNotBeforeMs = null,
                    recoveryPending = false, waitingForNetwork = false
                )
            }
        } catch (error: Exception) {
            simpleRestoreLease = null
            liveSession.expertReserved.value = false
            throw error
        }
        nextGeneration
    }

    /** Only call after the Expert host confirms shutdown or its owned process has exited. */
    fun releaseExpertMode(restorePrevious: Boolean = false) {
        synchronized(connectLock) {
            if (!liveSession.expertReserved.compareAndSet(true, false)) return
            val lease = simpleRestoreLease
            simpleRestoreLease = null
            synchronized(shelf) restore@{
                if (restorePrevious &&
                    lease?.permitsRestore(
                        liveSession.generation.get(), state.value.saved,
                        tunnel.hasOwnedProcess()
                    ) == true
                ) {
                    simpleRestriction()?.let { restriction ->
                        liveSession.desired = false
                        reportConnectionError(restriction)
                        return@restore
                    }
                    launcher.restore(lease.connection)
                }
            }
        }
    }

    fun workspaceDirectory(): Path = store.workDirectory()

    private fun change(block: (StoredState) -> StoredState) = shelf.change(block)

    // Start after every dependency used by the first native poll has been initialized.
    private val monitor = DesktopMonitor(
        liveSession, runtime, trafficLog, paths,
        DesktopMonitorEvents(network::scanLink, ::coreRunning, recovery::coreFailed, backups::queue) { access.updateAppTraffic() }
    )
    private val monitorThread = thread(name = "lernet-windows-diagnostics", isDaemon = true, block = monitor::run)

    override fun close() {
        subscriptions.stop()
        val stopped = synchronized(connectLock) {
            if (!liveSession.open) return
            liveSession.active?.let(signIn::rememberRunning)
            liveSession.desired = false
            advanceIntent()
            val confirmed = tunnel.stop(waitForExit = true)
            // Retire the internal proxy while we still own the session. A pending stop keeps the route closed.
            if (confirmed) access.clear() else access.updateAppTraffic()
            liveSession.open = false
            confirmed
        }
        if (stopped) {
            sessionMarks.closedCleanly()
            runBlocking { withTimeoutOrNull(1_200) { boostRuntime.retireRoutes()?.join() } }
        } else {
            tunnel.logDiagnostic("Остановка ядра при выходе не подтверждена")
        }
        boostScope.cancel()
        monitorThread.interrupt()
        paths.close()
        tracer.close()
        probePool.shutdownNow()
    }
}

/** Resting configs ([ConfigPenalties]) in the work folder, one line per config. */
private const val PENALTIES_FILE = "config-penalties.txt"

/** A free loopback port for the internal listener; sing-box binds it right after. */
internal fun freeLoopbackPort(): Int =
    ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
