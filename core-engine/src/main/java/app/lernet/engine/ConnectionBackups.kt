package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.net.AppTraffic
import app.lernet.engine.ConnectionController.Companion.CANDIDATE_BUDGET_WAIT_MS
import app.lernet.engine.ConnectionController.Companion.CANDIDATE_CHECK_TIMEOUT_MS
import app.lernet.engine.ConnectionController.Companion.TAG
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.net.BackupProbe
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ProbeTransport
import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.BackupReach
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.MachineContext
import app.lernet.engine.policy.MachineState
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.PolicyCommand
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.ReachRoute
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.redact.LerNetLog
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Separate the authority to change exits from ordinary settings refreshes.
 * Switching off and back on is a new decision even when the folder id is unchanged. */
internal class ConnectionPolicy(val machine: MachineContext, previous: ConnectionPolicy? = null) {
    val folderRevision: Any = previous?.takeIf {
        it.machine.failover == machine.failover && it.machine.group == machine.group
    }?.folderRevision ?: Any()
}

/** One folder decision owns preparation, background checks and the final handover. */
internal class ConnectionBackups(private val owner: ConnectionController) {
    private val scope = owner.scope
    private val diagnostics = owner.diagnostics
    private val snapshot = owner.published
    private val timing = owner.timing
    private val clock = owner.clock
    private val elapsedMs get() = owner.elapsedMs
    private val underlayAvailable = owner.underlayAvailable

    @Volatile var library: BackupLibrary? = null
    var pending: BackupStart? = null
    private var switchJob: Job? = null
    private var groupJob: Job? = null
    private var watch: Job? = null
    private val rotation = BackupRotation()

    fun cancel() {
        cancelChecks()
        switchJob?.cancel()
    }

    fun cancelChecks() {
        groupJob?.cancel()
        watch?.cancel()
    }

    fun cancelGroup() = groupJob?.cancel()
    fun resetRotation() = rotation.reset()

    private inner class BackupWindow(val issued: ConnectionPolicy, val previous: String?) {
        val group = issued.machine.group?.takeIf {
            issued.machine.failover.enabled && previous in it.outboundIds
        }
        val epoch = owner.intentEpoch
        val network = diagnostics.measurements.generation

        fun sameSession() = epoch == owner.intentEpoch &&
            network == diagnostics.measurements.generation &&
            snapshot.value.activeOutboundId == previous

        fun permitted(now: ConnectionPolicy = owner.policy) = group != null &&
            now.folderRevision === issued.folderRevision &&
            network == diagnostics.measurements.generation &&
            underlayAvailable()

        fun current() = sameSession() && permitted()
    }

    /** Folder backups the running core carries, so a backup is checked by a real request through it. */
    suspend fun standbyCandidates(activeOutboundId: String): List<NormalizedOutbound> {
        val window = BackupWindow(owner.policy, activeOutboundId)
        val group = window.group ?: return emptyList()
        val library = this.library ?: return emptyList()
        val candidates = library.candidates(group.outboundIds)
        if (window.issued.folderRevision !== owner.policy.folderRevision) return emptyList()
        val readings = diagnostics.recentReadings(group.outboundIds, candidates)
        val order = readings.order(group.connection, group.outboundIds, activeOutboundId, clock())
        val selected = mutableListOf<NormalizedOutbound>()
        for (id in order) {
            if (selected.size == ConfigAssembler.MAX_STANDBY) break
            val outbound = candidates.profile(id)?.selectedOutbound()
            if (outbound != null && outbound.id == id && ConfigAssembler.canStandBy(outbound)) {
                HandshakeKey.fromOutboundJson(outbound.singBoxJson)?.let { diagnostics.keys[id] = it }
                selected += outbound.copy(id = id)
            }
        }
        return selected
    }

    /**
     * A probe nominates a candidate. The original intent, native callbacks and counters stay
     * live while the rules are being read and the configuration and journal are prepared.
     * Only the final admission publishes the new outbound and its success banner.
     */
    inner class BackupStart(
        private val proposal: MachineState,
        private val command: PolicyCommand.StartEngine,
        val previous: String,
        issued: ConnectionPolicy,
    ) {
        private val window = BackupWindow(issued, previous)
        private val original = owner.machineState.snapshot
        private val library = this@ConnectionBackups.library
        private var admittedEpoch: Long? = null

        private fun ownsReview() = pending === this && owner.machineState.checking && window.sameSession()

        fun current() = ownsReview() && window.permitted()

        fun prepare(verified: Profile?) {
            pending = this
            switchJob?.cancel()
            switchJob = scope.launch {
                val target = if (window.permitted() && command.outboundId in window.group?.outboundIds.orEmpty()) {
                    library?.target(command.outboundId, verified)
                } else {
                    null
                }
                owner.mutex.withLock {
                    ensureActive()
                    if (!ownsReview()) return@launch
                    if (target == null || original.activeProfileId == null || !window.permitted()) {
                        reject()
                        return@launch
                    }
                }
                val (profile, nodes) = requireNotNull(target)
                val session = owner.installed
                val options = StartOptions(original.mode, session.logLevel, session.defaults, session.userProxy, session.healthUrl)
                SimpleStart(owner, profile, options, command.reason, window.epoch, replacement = this@BackupStart).run(nodes)
                admittedEpoch?.let { saveSelection(profile, it) }
            }
        }

        /** Under owner.mutex and owner.intents after a successful durable write. */
        fun admit(): Long? {
            if (!current()) return null
            pending = null
            owner.machineState = proposal
            return owner.intents.next().also { admittedEpoch = it }
        }

        fun reject(withdrawn: Boolean = !window.permitted()) {
            if (!ownsReview()) return
            pending = null
            if (withdrawn) {
                owner.dispatchLocked(PolicyEvent.ProbeCompleted(emptySet(), withdrawn = true))
            } else {
                // A genuinely unusable target rests. The transient proposal is never shown.
                owner.machineState = proposal
                owner.native.ready = false
                owner.dispatchLocked(PolicyEvent.SwitchFailed(previous))
            }
        }

        fun storageFailed(profile: Profile) {
            val current = current()
            reject(withdrawn = true)
            if (!current) return
            val group = window.group ?: return
            val attempt = FailoverAttempt(
                owner.names.displayName(profile), "Выход ответил, но не удалось сохранить смену. Проверьте свободное место.",
                clock(), profile.id,
            )
            val retry = snapshot.value.nextCheckAtMs?.let { (it - clock()).coerceAtLeast(0L) }?.let(RecheckJitter::label)
            snapshot.update {
                it.copy(tried = FailoverReport.merge(it.tried, group.name, listOf(attempt), retry, group.id))
            }
            owner.publishReading()
        }

        private suspend fun saveSelection(profile: Profile, epoch: Long) {
            val change = FailoverSelection(
                requireNotNull(original.activeProfileId), profile.id, window.group?.takeIf { it.selectedAsFolder }?.id, original.mode,
            ) {
                val current = snapshot.value
                owner.intentEpoch == epoch &&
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

    private suspend fun markBackupWriteFailure(change: FailoverSelection) = owner.mutex.withLock {
        if (!change.stillCurrent()) return@withLock
        val current = owner.machineState.snapshot
        val previous = current.banner ?: return@withLock
        val notice = previous.copy(selectionWriteFailed = true)
        owner.machineState = owner.machineState.copy(snapshot = current.copy(banner = notice))
        snapshot.update { if (it.banner === previous) it.copy(banner = notice) else it }
    }

    fun startGroupCheck(command: PolicyCommand.ProbeGroup, issued: ConnectionPolicy) {
        owner.checks.cancelConnectTimeout()
        groupJob?.cancel()
        val window = BackupWindow(issued, snapshot.value.activeOutboundId)
        groupJob = scope.launch { GroupCheck(window).run(command) }
    }

    private inner class GroupCheck(private val window: BackupWindow) {
        private val checked = mutableSetOf<String>()
        private val attempts = mutableListOf<FailoverAttempt>()
        private var winner: Profile? = null

        suspend fun run(command: PolicyCommand.ProbeGroup) {
            val source = library
            val group = window.group
            if (source != null && group != null && window.current()) {
                rememberFailure()
                search(group, command, source.candidates(group.outboundIds))
            }
            winner?.selectedOutboundId?.let { awaitSwitchBudget(it) }
            owner.mutex.withLock { finish() }
        }

        private suspend fun search(group: ManualFailoverGroup, command: PolicyCommand.ProbeGroup, candidates: FolderCandidates) {
            if (!window.current()) return
            val observed = diagnostics.recentReadings(group.outboundIds, candidates)
            val ordered = observed.order(group.connection, command.outboundIds, window.previous, clock())
            for (id in ordered) {
                if (!window.current() || winner != null) break
                candidates.profile(id)?.let { checkOne(id, group, it) }
            }
        }

        /** Keep the current profile, service and durable selection while a verified spare waits.
         * A reply from the primary, a new network or a new selection cancels this job. */
        private suspend fun awaitSwitchBudget(id: String) {
            val key = diagnostics.keys[id] ?: return
            while (window.current()) {
                val now = elapsedMs
                val wait = owner.handshakeBudget.waitMs(key, now)
                if (wait == 0L) return
                owner.mutex.withLock {
                    if (!window.current() || !owner.machineState.checking) return
                    val dueAt = clock() + wait
                    owner.machineState = owner.machineState.copy(snapshot = owner.machineState.snapshot.copy(nextCheckAtMs = dueAt))
                    snapshot.update { it.copy(nextCheckAtMs = dueAt, reserveNotBeforeMs = now + wait) }
                    owner.publishReading()
                }
                withTimeoutOrNull(wait) {
                    owner.policies.first { it.folderRevision !== window.issued.folderRevision }
                }
            }
        }

        private fun rememberFailure() {
            val failed = snapshot.value
            val name = failed.activeProfileId?.let { owner.names.launchName(it, owner.installed) } ?: return
            attempts += FailoverAttempt(
                name, failedReason(failed.cause ?: ConnectionCause.TunnelHealthFailed("")), clock(), failed.activeProfileId,
            )
        }

        private suspend fun checkOne(id: String, group: ManualFailoverGroup, profile: Profile) {
            val outbound = profile.selectedOutbound()?.takeIf { it.id == id } ?: return
            val name = group.labels[id] ?: owner.names.displayName(profile)
            val tag = installedTag(profile, outbound)
            if (owner.native.ready && tag == null) {
                if (attempts.size < 10) {
                    attempts += FailoverAttempt(name, "нет проверяемого выхода в этом сеансе", clock(), profile.id)
                }
                return
            }
            if (checked.isNotEmpty()) delay(timing.candidateGapMs())
            val ticket = diagnostics.beginMeasurement(outbound)
            val result = checkCandidate(profile, outbound, tag, window::current) ?: return
            currentCoroutineContext().ensureActive()
            if (!window.current()) return
            diagnostics.measuredPath(ticket, result.getOrNull())
            checked += id
            owner.names.launched[profile.id] = name
            if (result.isSuccess) {
                winner = profile
            } else {
                attempts += FailoverAttempt(name, candidateFailure(result.exceptionOrNull()), clock(), profile.id)
            }
        }

        private fun finish() {
            if (!window.sameSession() || !owner.machineState.checking) return
            val latest = owner.policy
            val withdrawn = !window.permitted(latest)
            val chosen = winner?.takeUnless { withdrawn }
            val replies = chosen?.selectedOutboundId?.let(::setOf).orEmpty()
            owner.dispatchLocked(PolicyEvent.ProbeCompleted(replies, checked, withdrawn), chosen, latest)
            if (chosen == null && !withdrawn && attempts.isNotEmpty()) window.group?.let(::report)
        }

        private fun report(group: ManualFailoverGroup) {
            val wait = snapshot.value.nextCheckAtMs?.let { (it - clock()).coerceAtLeast(0L) }?.let(RecheckJitter::label)
            snapshot.update {
                it.copy(tried = FailoverReport.merge(it.tried, group.name, attempts, wait, group.id))
            }
            owner.recordSession()
        }
    }

    private fun installedTag(profile: Profile, outbound: NormalizedOutbound): String? {
        if (!owner.native.ready) return null
        val session = owner.installed
        val boost = session.boost?.candidates?.drop(1)?.firstOrNull {
            it.profileId == profile.id && it.matches(outbound)
        }
        if (boost != null || session.standbyRefused) return boost?.tag
        val json = snapshot.value.compiledJson ?: return null
        return ConfigAssembler.installedStandby(json, outbound, session.defaults)
    }

    private suspend fun reserveDial(outbound: NormalizedOutbound, allowed: () -> Boolean): Boolean {
        val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson) ?: return true
        diagnostics.keys[outbound.id] = key
        val wait = diagnostics.budgetWaitMs(key)
        if (wait > CANDIDATE_BUDGET_WAIT_MS) return false
        if (wait > 0L) delay(wait)
        return allowed() && diagnostics.takeBudget(key)
    }

    /** TCP reachability never qualifies a replacement. A skipped probe leaves the member's rating alone. */
    private suspend fun checkCandidate(
        profile: Profile,
        outbound: NormalizedOutbound,
        tag: String?,
        current: () -> Boolean,
    ): Result<Long>? {
        fun allowed() = current() && underlayAvailable() && (owner.native.ready == (tag != null))
        if (!allowed() || !reserveDial(outbound, ::allowed)) return null
        return probeSample {
            val result = if (tag != null) {
                owner.engine.probeOutbound(tag, owner.sessionHealthUrl, CANDIDATE_CHECK_TIMEOUT_MS)
            } else {
                val config = runCatching {
                    ConfigAssembler.diagnostic(outbound, profile.dnsJson, profile.dnsPolicy, owner.installed.defaults)
                }.getOrNull() ?: return@probeSample null
                owner.engine.probeIdle(config, owner.sessionHealthUrl, CANDIDATE_CHECK_TIMEOUT_MS, ::allowed) ?: return@probeSample null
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

    /** Check one member at a time. BackupReach decides which path and which handshake budget are allowed. */
    fun armBackupWatch() {
        watch?.cancel()
        val probe = owner.probes.backupProbe ?: return
        watch = scope.launch {
            while (true) {
                delay(timing.backupDelayMs())
                checkNextBackup(probe)
            }
        }
    }

    private suspend fun checkNextBackup(probe: BackupProbe) {
        val snap = snapshot.value
        if (snap.state != ConnectionState.CONNECTED) return
        val window = BackupWindow(owner.policy, snap.activeOutboundId)
        val group = window.group ?: return
        val id = rotation.next(group.outboundIds, window.previous) ?: return
        val profile = library?.candidates(listOf(id))?.profile(id) ?: return
        sampleBackup(probe, profile, window)
    }

    private suspend fun sampleBackup(probe: BackupProbe, profile: Profile, window: BackupWindow) {
        val outbound = profile.selectedOutbound() ?: return
        val endpoint = OutboundEndpoint.parse(outbound.singBoxJson) ?: return
        if (!window.current() || endpoint.transport != ProbeTransport.TCP) return
        val check = diagnostics.beginMeasurement(outbound)
        val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access
        val route = BackupReach.route(tunnelUp = access != null, tcp = true, userAsked = false)
        // Do not spend a connection slot on a skipped or withdrawn check.
        val allowed = when (route) {
            ReachRoute.SKIP -> false
            ReachRoute.TUNNEL -> diagnostics.takeActiveBudget()
            ReachRoute.DIRECT -> {
                val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson)
                key == null || owner.handshakeBudget.tryTake(key, elapsedMs)
            }
        }
        if (allowed && window.current()) {
            val result = optionalBackup("background dial") {
                probe.check(endpoint, if (route == ReachRoute.TUNNEL) access else null, userAsked = false)
            }
            if (result != null && window.current()) {
                diagnostics.measurements.server(check, BackupHealth(result.ok, result.latencyMs, clock(), result.throughTunnel))
                LerNetLog.i(TAG, "backup check ${endpoint.label()} ok=${result.ok} tunnel=${result.throughTunnel}")
            }
        }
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
