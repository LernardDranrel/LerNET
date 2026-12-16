package app.lernet.engine.expert

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.config.net.AppTraffic
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.ConnectionController
import app.lernet.engine.LibboxBoxEngine
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.SimpleModeRestorePoint
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.GeoRuleSetStore
import app.lernet.engine.policy.ExpertBackendEvent
import app.lernet.engine.policy.ExpertExitCommand
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertFlowSnapshot
import app.lernet.engine.policy.ExpertFolderIndex
import app.lernet.engine.policy.ExpertNativeStatusEvidence as SharedNativeStatusEvidence
import app.lernet.engine.policy.ExpertProbeResult
import app.lernet.engine.policy.ExpertRuntimeBackend
import app.lernet.engine.policy.ExpertServiceReport
import app.lernet.engine.policy.ExpertStateUncertainException
import app.lernet.engine.policy.ExpertStatusDiagnostics
import app.lernet.engine.policy.ExpertTunnelAck
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.policy.directNetworkFacts
import app.lernet.engine.policy.expertNativeFailureExplanation
import app.lernet.engine.redact.LerNetLog
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.PolicyProgram
import app.lernet.settings.SettingsStore
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.LerNetVpnService
import app.lernet.vpn.LibboxNative
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.VpnRuntime
import app.lernet.vpn.expert.AndroidExpertEnvironment
import app.lernet.vpn.expert.ExpertVpnSession
import app.lernet.vpn.expert.ExpertVpnToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Android owns one VpnService; native generations only replace policy and independent exit resources. */
@Singleton
class ExpertAndroidEngine internal constructor(
    private val context: Context,
    private val simpleEngine: LibboxBoxEngine,
    private val simpleController: ConnectionController,
    private val environment: AndroidExpertEnvironment,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val bridge: ExpertSessionProvider,
) : ExpertRuntimeBackend {
    @Inject constructor(
        @ApplicationContext context: Context,
        simpleEngine: LibboxBoxEngine,
        simpleController: ConnectionController,
        environment: AndroidExpertEnvironment,
        settings: SettingsStore,
        scope: CoroutineScope,
    ) : this(context, simpleEngine, simpleController, environment, settings, scope, ExpertNativeBridge())

    fun simpleOrigin() = simpleController.modeSwitchSource()

    private val mutex = Mutex()
    private val workspace = AtomicReference<PolicyWorkspace?>(null)
    private class StartPermit(
        val automatic: Boolean,
        val source: SimpleModeOrigin,
        val arm: () -> Boolean,
        val current: () -> Boolean,
    )
    private val permit = AtomicReference<StartPermit?>(null)
    private val restartJournal = ExpertRestartJournal(ExpertRestartFileStorage(context.filesDir.resolve("expert-restart.json")))
    private val mutableRestoreWarning = MutableStateFlow<String?>(null)
    val restoreWarning = mutableRestoreWarning.asStateFlow()
    private val mutableEvents = MutableSharedFlow<ExpertBackendEvent>(extraBufferCapacity = 256)
    private var token: ExpertVpnToken? = null

    @Volatile
    private var native: ExpertNativeSession? = null
    private var nativeAck: ExpertNativeAck? = null

    @Volatile
    private var appliedSnapshot: NativeAppliedSnapshot? = null

    @Volatile
    private var tun: TunIdentity? = null
    private var serviceTun: TunIdentity? = null
    private var polling: Job? = null
    private var exitTags: Map<ExpertExitKey, String> = emptyMap()
    private val tagBindings = mutableMapOf<String, ExpertExitKey>()
    private var observedNetworkEpoch: Long? = null
    private val statusDiagnostics = ExpertStatusDiagnostics()

    @Volatile
    private var serviceLoss = ExpertServiceLoss()
    private val underlayResetPending = AtomicBoolean(false)
    private val operationEpoch = AtomicLong(0)
    private val modeIntentEpoch = AtomicLong(0)

    @Volatile
    private var stopping = false

    override val capabilities: PolicyControlCapabilities get() = bridge.capabilities
    override val events: Flow<ExpertBackendEvent> = mutableEvents.asSharedFlow()

    init {
        scope.launch(Dispatchers.IO) {
            DefaultNetworkMonitor.changes.drop(1).collect {
                val loss = serviceLoss
                if (appliedSnapshot == null || stopping || loss.failed || serviceLoss !== loss) return@collect
                // Hold app requests immediately. A poll begun before this callback cannot resume them.
                underlayResetPending.set(true)
                loss.handover.pause()
            }
        }
    }

    fun updateWorkspace(snapshot: PolicyWorkspace) {
        workspace.set(snapshot)
    }

    internal fun restoreCandidate(editor: PolicyWorkspace): PolicyWorkspace? = restartJournal.restoreCandidate(editor)

    /** Single-use authorization. A rejected compilation must not authorize a later start. */
    internal fun authorizeStart(
        automatic: Boolean,
        source: SimpleModeOrigin,
        arm: () -> Boolean,
        current: () -> Boolean,
    ) {
        permit.set(StartPermit(automatic, source, arm, current))
    }

    internal fun clearStartPermit() {
        permit.set(null)
    }

    /** Called synchronously at a UI mode/connection intent, before coroutine dispatch. */
    fun noteModeIntent() {
        modeIntentEpoch.incrementAndGet()
        operationEpoch.incrementAndGet()
    }

    private fun verifyVpnAccess() {
        environment.inspect().vpn.startBlock?.let { error(context.getString(it)) }
        check(VpnService.prepare(context) == null) { context.getString(R.string.expert_platform_missing_permission) }
    }

    override suspend fun start(program: PolicyProgram): ExpertTunnelAck = mutex.withLock {
        check(native == null && token == null) { "Expert session is already running" }
        val granted = checkNotNull(permit.getAndSet(null)) { "No pending Expert authorization" }
        val restoring = granted.automatic
        check(granted.current() && granted.source == simpleOrigin() && (!restoring || granted.source.idle)) {
            context.getString(R.string.expert_start_changed)
        }
        val epoch = operationEpoch.incrementAndGet()
        val modeEpoch = modeIntentEpoch.get()
        fun current() = operationEpoch.get() == epoch && modeIntentEpoch.get() == modeEpoch && granted.current()
        fun suspended() = current() && simpleController.intentEpoch == granted.source.epoch + 1
        val loss = ExpertServiceLoss()
        serviceLoss = loss
        stopping = false
        val supported = capabilities
        check(supported.preservesTun && supported.atomicRules && supported.independentExits) {
            context.getString(R.string.expert_platform_native_missing)
        }
        verifyVpnAccess()
        val source = workspace.get() ?: error("Expert workspace has not been initialized")
        require(source.saved.revision == program.revision) { "Expert workspace revision changed before start" }
        require(AndroidProtectedRuleGate.supports(program, Build.VERSION.SDK_INT)) {
            context.getString(R.string.expert_platform_package_protection_unavailable)
        }
        val preferences = settings.settings.first()
        val defaults = preferences.engineDefaults
        val assembled = withContext(Dispatchers.Default) {
            PolicyConfigAssembler.assemble(
                source, program, EnginePlatform.ANDROID, defaults = defaults, ruleSetDirectory = simpleController.ruleSetDirectoryPath,
                probeUrl = preferences.healthUrl,
            )
        }
        require(assembled.isValid) { assembled.errors.joinToString("; ") }
        val fingerprint = restartFingerprint(source, defaults, assembled)
        if (restoring && !withContext(Dispatchers.IO) { restartJournal.matches(fingerprint, source.selectedTemplateId) }) {
            val explanation = context.getString(R.string.expert_platform_restart_blocked)
            mutableRestoreWarning.value = explanation
            throw IllegalStateException(explanation)
        }
        // Compilation can outlive an Android permission or a handover to another VPN.
        // Leave the Simple controller untouched until ownership has been checked again.
        verifyVpnAccess()
        check(current() && simpleOrigin() == granted.source) {
            "Expert start was cancelled during policy preparation"
        }
        invalidateRestartEligibility()
        // A crash before this point must not make the last stopped template eligible again.
        check(current() && withContext(Dispatchers.IO) { granted.arm() }) {
            context.getString(if (current()) R.string.expert_resume_write_failed else R.string.expert_start_changed)
        }
        mutableRestoreWarning.value = null
        var previousSimple: SimpleModeRestorePoint? = null
        var cleanupConfirmed = false
        loss.handover.begin()
        try {
            previousSimple = simpleController.suspendForModeSwitch(granted.source, ::current)
            check(suspended()) {
                "Expert start was cancelled before service reservation"
            }
            // Capture the acquired lease even if the caller is cancelled as the draining
            // coroutine returns; withContext otherwise discards its result on cancellation.
            withContext(NonCancellable) {
                token = simpleEngine.reserveExpert(
                    stillDesired = ::suspended,
                ) { _, reason ->
                    loss.mark()
                    scope.launch { signalLost(loss, reason) }
                }
            }
            check(suspended()) {
                "Expert start was cancelled before foreground service activation"
            }
            ContextCompat.startForegroundService(
                context,
                Intent(context, LerNetVpnService::class.java).setAction(ExpertVpnSession.ACTION_START)
                    .putExtra(ExpertVpnSession.EXTRA_GENERATION, token!!.generation),
            )
            val platform = LibboxPlatformRegistry.await()
            check(VpnRuntime.current() != null && ExpertVpnSession.isOwned) { "Expert VPN service did not start" }
            val root = File(context.filesDir, "libbox")
            val working = File(root, "working").apply { mkdirs() }
            val temporary = File(root, "temp").apply { mkdirs() }
            val result = withContext(Dispatchers.IO) {
                LibboxNative.bootstrap(context, root.absolutePath, working.absolutePath, temporary.absolutePath)
                check(suspended()) {
                    "Expert start was cancelled before native preparation"
                }
                val session = bridge.create(assembled.ingressJson, platform).also { native = it }
                check(suspended()) {
                    "Expert start was cancelled before TUN activation"
                }
                val actual = session.start(program.revision, assembled.policyJson, assembled.exitManifestJson)
                check(suspended()) {
                    "Expert start finished after stop was requested"
                }
                check(actual.revision == program.revision) { "Native Expert start acknowledged a different revision" }
                check(!loss.failed) { "Expert VPN service was stopped during start" }
                val owned = ExpertVpnSession.identity ?: error("Android did not establish an owned Expert TUN")
                serviceTun = owned
                nativeAck = actual
                tun = identity(actual, owned)
                assembled.notes.forEach { LerNetLog.i(TAG, "Схема применена: $it") }
                exitTags = assembled.exitTags
                tagBindings.putAll(exitTags.entries.associate { it.value to it.key })
                appliedSnapshot = NativeAppliedSnapshot(
                    session,
                    actual,
                    tun!!,
                    owned,
                    assembled.exitTags,
                    ExpertFolderIndex(assembled),
                    assembled.probeUrl
                )
                promoteRestartEligibility(fingerprint, actual.revision, source.selectedTemplateId)
                requireOwnedTun()
                startPolling(loss)
                ExpertTunnelAck(tun!!, actual.revision)
            }
            check(suspended() && !stopping && !loss.failed) { "Expert start was superseded before publication" }
            if (DefaultNetworkMonitor.underlyingNetwork() == null || underlayResetPending.get()) {
                loss.handover.pause()
            }
            loss.handover.ready()
            result
        } catch (failure: Throwable) {
            loss.handover.interrupt()
            try {
                if (token != null || native != null) withContext(NonCancellable) { cleanup() }
                cleanupConfirmed = true
            } catch (cleanupFailure: Throwable) {
                failure.addSuppressed(cleanupFailure)
            }
            var restored = false
            var rollbackAttempted = false
            val previous = previousSimple
            val mayRollback = failure !is CancellationException || failure is TimeoutCancellationException
            if (mayRollback &&
                previous != null &&
                cleanupConfirmed &&
                current() &&
                simpleController.intentEpoch == granted.source.epoch + 1
            ) {
                rollbackAttempted = true
                try {
                    restored = withContext(NonCancellable) {
                        simpleController.restoreAfterModeSwitch(previous, {
                            current() && !ExpertVpnSession.isOwned
                        })
                    }
                } catch (restoreFailure: Exception) {
                    if (restoreFailure is CancellationException) throw restoreFailure
                    failure.addSuppressed(restoreFailure)
                }
            }
            LerNetLog.e(TAG, "Expert start failed", failure)
            // A startup budget timeout also cancels its caller. Cleanup and bounded rollback
            // must finish first; a real newer Stop/mode intent is fenced by the epochs above.
            if (failure is CancellationException) throw failure
            val message = when {
                restored -> R.string.expert_platform_start_failed_restored
                previous != null && !cleanupConfirmed -> R.string.expert_platform_start_failed_cleanup
                rollbackAttempted -> R.string.expert_platform_start_failed_restore_failed
                else -> R.string.expert_platform_start_failed
            }
            throw IllegalStateException(context.getString(message), failure)
        } finally {
            // Keep requests paused until rollback has a path, even if the native cleanup returned earlier.
            if (cleanupConfirmed) loss.handover.finish()
        }
    }

    override suspend fun apply(program: PolicyProgram, expected: TunIdentity): ExpertTunnelAck = mutex.withLock {
        check(tun == expected) { "Expert TUN identity changed before policy apply" }
        requireOwnedTun()
        val source = workspace.get() ?: error("Expert workspace has not been initialized")
        require(source.saved.revision == program.revision) { "Expert workspace revision changed before apply" }
        require(AndroidProtectedRuleGate.supports(program, Build.VERSION.SDK_INT)) {
            context.getString(R.string.expert_platform_package_protection_unavailable)
        }
        val preferences = settings.settings.first()
        val defaults = preferences.engineDefaults
        val assembled = withContext(Dispatchers.Default) {
            PolicyConfigAssembler.assemble(
                source, program, EnginePlatform.ANDROID, defaults = defaults, ruleSetDirectory = simpleController.ruleSetDirectoryPath,
                probeUrl = preferences.healthUrl,
            )
        }
        require(assembled.isValid) { assembled.errors.joinToString("; ") }
        val fingerprint = restartFingerprint(source, defaults, assembled)
        invalidateRestartEligibility()
        mutableRestoreWarning.value = null
        val previous = nativeAck ?: error("Expert native session has no acknowledgement")
        val session = native ?: error("Expert native session is not running")
        val actual = try {
            withContext(Dispatchers.IO) { session.apply(previous, program.revision, assembled.policyJson, assembled.exitManifestJson) }
        } catch (failure: Exception) {
            val observed = withContext(NonCancellable + Dispatchers.IO) {
                runCatching { runningAcknowledgement(session.status()) }.getOrNull()
            }
            if (observed == previous) {
                if (failure is CancellationException) throw failure
                LerNetLog.e(TAG, "Expert atomic preparation was rejected", failure)
                throw IllegalStateException(context.getString(R.string.expert_platform_apply_rejected), failure)
            }
            if (observed != null &&
                observed.instanceId == previous.instanceId &&
                observed.interfaceId == previous.interfaceId &&
                observed.revision == program.revision &&
                failure !is CancellationException
            ) {
                observed
            } else {
                serviceLoss.handover.interrupt()
                throw ExpertStateUncertainException(context.getString(R.string.expert_platform_apply_uncertain), failure)
            }
        }
        requireOwnedTun()
        if (actual.instanceId != previous.instanceId || actual.interfaceId != previous.interfaceId) {
            val loss = serviceLoss
            loss.mark()
            scope.launch { signalLost(loss, "native_interface_changed") }
            throw ExpertStateUncertainException(context.getString(R.string.expert_platform_apply_uncertain))
        }
        if (actual.revision != program.revision) {
            serviceLoss.handover.interrupt()
            throw ExpertStateUncertainException(context.getString(R.string.expert_platform_apply_uncertain))
        }
        nativeAck = actual
        assembled.notes.forEach { LerNetLog.i(TAG, "Схема применена: $it") }
        exitTags = assembled.exitTags
        tagBindings.putAll(exitTags.entries.associate { it.value to it.key })
        appliedSnapshot = NativeAppliedSnapshot(
            session,
            actual,
            expected,
            serviceTun!!,
            assembled.exitTags,
            ExpertFolderIndex(assembled),
            assembled.probeUrl
        )
        serviceLoss.handover.revised()
        promoteRestartEligibility(fingerprint, actual.revision, source.selectedTemplateId)
        ExpertTunnelAck(expected, actual.revision)
    }

    private suspend fun restartFingerprint(
        source: PolicyWorkspace,
        defaults: EngineDefaults,
        assembled: PolicyAssembledConfig,
    ): String = withContext(Dispatchers.IO) {
        GeoRuleSetStore.install(context)
        ExpertRestartFingerprint.calculate(
            source,
            defaults,
            listOf(
                BuildConfig.VERSION_NAME, LibboxNative.PINNED_VERSION, Build.VERSION.SDK_INT.toString(),
                assembled.probeUrl, assembled.ingressJson, assembled.policyJson, assembled.exitManifestJson,
            ),
            ExpertRestartFingerprint.ruleSetDigests(simpleController.ruleSetDirectoryPath),
        )
    }

    private suspend fun invalidateRestartEligibility() {
        try {
            withContext(Dispatchers.IO) { restartJournal.invalidate() }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            LerNetLog.e(TAG, "Expert restart eligibility could not be invalidated (${failure.javaClass.simpleName})")
            val explanation = context.getString(R.string.expert_platform_restart_invalidation_failed)
            mutableRestoreWarning.value = explanation
            throw IllegalStateException(explanation)
        }
    }

    private suspend fun promoteRestartEligibility(fingerprint: String, revision: Long, templateId: String) {
        val durable = withContext(NonCancellable + Dispatchers.IO) { restartJournal.promoteActualAck(fingerprint, revision, templateId) }
        if (!durable) {
            // The native ACK remains truthful. Only future automatic restoration is denied.
            mutableRestoreWarning.value = context.getString(R.string.expert_platform_restart_promotion_failed)
            LerNetLog.e(TAG, "Expert native ACK is active but its restart fingerprint was not persisted")
        }
    }

    override suspend fun stop(expected: TunIdentity?) {
        if (expected != null && tun != expected) return
        operationEpoch.incrementAndGet()
        stopping = true
        serviceLoss.handover.interrupt()
        appliedSnapshot = null
        // Native close cancels its session context. Do not wait for a long preparation/probe
        // under the Kotlin operation mutex before issuing that cancellation.
        var failure: Throwable? = null
        try {
            withContext(NonCancellable + Dispatchers.IO) { native?.close() }
        } catch (closeFailure: Throwable) {
            failure = closeFailure
        }
        try {
            mutex.withLock {
                withContext(NonCancellable) {
                    cleanup()
                    serviceLoss.handover.finish()
                }
            }
        } catch (cleanupFailure: Throwable) {
            if (failure == null) failure = cleanupFailure else failure.addSuppressed(cleanupFailure)
        }
        failure?.let { throw IllegalStateException(context.getString(R.string.expert_platform_close_uncertain), it) }
    }

    private fun commands(): NativeExitCommands {
        requireOwnedTun()
        return checkNotNull(appliedSnapshot).commands
    }

    override suspend fun wakeExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) = mutex.withLock {
        val active = commands()
        withContext(Dispatchers.IO) { active.wake(key, command) }
    }

    override suspend fun clearClosed(expected: TunIdentity, revision: Long, ids: Set<String>) = mutex.withLock {
        requireOwnedTun()
        val ack = nativeAck ?: error("Expert native session has no acknowledgement")
        check(tun == expected && ack.revision == revision)
        val rows = SharedNativeStatusEvidence.nativeFlowIds(ids)
        withContext(Dispatchers.IO) { (native ?: error("Expert session is not running")).clearHistory(ack, rows) }
    }

    override suspend fun sleepExit(key: ExpertExitKey, command: ExpertExitCommand) = mutex.withLock {
        val active = commands()
        withContext(Dispatchers.IO) { active.sleep(key, command) }
    }

    override suspend fun recoverExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) = mutex.withLock {
        val active = commands()
        withContext(Dispatchers.IO) { active.recover(key, command) }
        // Native rebuilds only this protocol gate. A subsequent native HTTPS result confirms
        // recovery; neither a Ready flag nor a server TCP ping proves tunnel health.
    }

    override suspend fun probeExit(key: ExpertExitKey, timeoutMs: Long, expected: ExpertTunnelAck): ExpertProbeResult {
        require(timeoutMs > 0) { "Expert probe requires a positive timeout" }
        val snapshot = appliedSnapshot ?: error(context.getString(R.string.expert_platform_native_stopped))
        if (snapshot.identity != expected.identity || snapshot.ack.revision != expected.revision) {
            return ExpertProbeResult(null, context.getString(R.string.expert_platform_probe_stale))
        }
        check(!stopping && !serviceLoss.failed && snapshot.serviceIdentity == ExpertVpnSession.identity) {
            context.getString(R.string.expert_platform_tunnel_lost)
        }
        val tag = snapshot.tags[key] ?: return ExpertProbeResult(null, context.getString(R.string.expert_platform_exit_missing))
        val raw = withContext(Dispatchers.IO) {
            snapshot.session.probeExit(snapshot.ack, tag, snapshot.probeUrl, timeoutMs.coerceAtMost(PROBE_TIMEOUT_MS))
        }
        if (appliedSnapshot !== snapshot || stopping || serviceLoss.failed || snapshot.serviceIdentity != ExpertVpnSession.identity) {
            return ExpertProbeResult(null, context.getString(R.string.expert_platform_probe_stale))
        }
        val body = ExpertNativeJson.objectValue(raw, 8_192, "Native Expert probe response")
        return ExpertProbeResult(
            ExpertNativeJson.long(body, "https_latency_ms")?.takeIf { it > 0 },
            ExpertNativeJson.string(body, "reason")?.let(::nativeReason),
        )
    }

    private fun requireOwnedTun() {
        check(!serviceLoss.failed && serviceTun != null && serviceTun == ExpertVpnSession.identity) {
            serviceLoss.handover.interrupt()
            context.getString(R.string.expert_platform_tunnel_lost)
        }
    }

    private suspend fun cleanup() {
        stopping = true
        appliedSnapshot = null
        polling?.cancel()
        polling = null
        val session = native
        val reservation = token
        // Before reservation, only Simple owns its service. A newer Simple intent may
        // already be using it, so Expert cleanup cannot stop an unreserved service.
        if (session == null && reservation == null) return
        withContext(Dispatchers.IO) {
            var failure: Throwable? = null
            try {
                session?.close()
            } catch (closeFailure: Throwable) {
                failure = closeFailure
            }
            try {
                // Android can keep a system-bound VpnService alive until its original PFD
                // closes. Explicitly close that generation instead of waiting for onDestroy.
                // Native's duplicated descriptor has an independent confirmation above.
                check(reservation != null) { "Expert native session has no VPN reservation" }
                withContext(Dispatchers.Main.immediate) {
                    val service = VpnRuntime.current() as? LerNetVpnService
                    if (service != null && service.ownsExpert(reservation)) service.stopExpert(reservation)
                    check(ExpertVpnSession.serviceCloseConfirmed(reservation)) {
                        "Expert VPN service descriptor closure is unconfirmed"
                    }
                    // Release in the same Main turn: an older queued onCreate must not
                    // attach between the empty-service confirmation and lease release.
                    if (failure == null) {
                        check(ExpertVpnSession.release(reservation)) { "Expert VPN reservation changed before cleanup completed" }
                    }
                }
            } catch (serviceCloseFailure: Throwable) {
                if (failure == null) failure = serviceCloseFailure else failure.addSuppressed(serviceCloseFailure)
            }
            failure?.let { throw IllegalStateException(context.getString(R.string.expert_platform_close_uncertain), it) }
            native = null
            token = null
            nativeAck = null
            tun = null
            serviceTun = null
            exitTags = emptyMap()
            tagBindings.clear()
            observedNetworkEpoch = null
        }
    }

    private fun startPolling(loss: ExpertServiceLoss) {
        polling?.cancel()
        polling = scope.launch(Dispatchers.IO) {
            while (loss === serviceLoss && !loss.reported && !stopping) {
                delay(1_000L)
                val route = loss.handover.observe()
                try {
                    mutex.withLock {
                        if (loss !== serviceLoss || stopping) return@launch
                        val session = native ?: return@launch
                        requireOwnedTun()
                        if (route == null) return@withLock
                        refreshNetwork(session)
                        receiveStatus(session.status(), loss, route)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (loss !== serviceLoss || stopping) return@launch
                    val identity = tun
                    val ack = nativeAck
                    if (identity == null || ack == null || loss.failed || serviceTun != ExpertVpnSession.identity) {
                        signalLost(loss, failure.message.orEmpty())
                        return@launch
                    }
                    route?.resolve(false)
                    // A missing or malformed response does not prove a stop. The next valid poll clears the warning.
                    mutableEvents.emit(
                        ExpertBackendEvent.NetworkStatus(
                            identity, ack.revision, nativeReason("expert_status_unavailable"),
                        )
                    )
                }
            }
        }
    }

    private fun refreshNetwork(session: ExpertNativeSession) {
        // Keep the pending reset while offline. Read status even without a path to rebuild.
        if (DefaultNetworkMonitor.underlyingNetwork() == null || !underlayResetPending.getAndSet(false)) return
        try {
            session.networkChanged()
        } catch (failure: Exception) {
            underlayResetPending.set(true)
            throw failure
        }
    }

    private suspend fun receiveStatus(raw: String, loss: ExpertServiceLoss, route: AppTraffic.Handover.Check) {
        val body = ExpertNativeJson.objectValue(raw, 2_000_000, "Native Expert status")
        val previous = nativeAck ?: return
        val actual = ExpertNativeAck.decode(
            JsonObject(
                body.filterKeys {
                    it in setOf("instance_id", "interface_id", "revision")
                }
            ).toString()
        )
        check(actual.instanceId == previous.instanceId && actual.interfaceId == previous.interfaceId) {
            "Native Expert status reports a changed TUN"
        }
        val owner = tun ?: return
        val report = ExpertServiceReport.read(body, observedNetworkEpoch)
        if (report.state == ExpertServiceReport.State.OUTDATED) return
        check(actual.revision == previous.revision) {
            "Native Expert reports an unacknowledged policy revision"
        }
        val underlayMissing = DefaultNetworkMonitor.underlyingNetwork() == null
        statusDiagnostics.update(body, !underlayMissing, SystemClock.elapsedRealtime())?.let {
            LerNetLog.i("LerNet.Expert", it)
        }
        if (report.state == ExpertServiceReport.State.STOPPED) {
            val reason = ExpertNativeJson.string(body, "stop_reason")?.let(::nativeReason)
                ?: context.getString(R.string.expert_platform_native_stopped)
            signalLost(loss, reason)
            return
        }
        check(report.state == ExpertServiceReport.State.RUNNING) { "Native Expert status is unconfirmed" }
        requireOwnedTun()
        val networkCode = if (underlayMissing) "expert_underlay_unavailable" else report.networkFailure
        if (!route.resolve(networkCode == null && !underlayResetPending.get(), report.networkChanged)) return
        tun?.let {
            mutableEvents.emit(
                ExpertBackendEvent.RetiredCleanupSnapshot(
                    SharedNativeStatusEvidence.retiredCleanupFailures(body), it, actual.revision,
                )
            )
        }
        tun?.let {
            mutableEvents.emit(
                ExpertBackendEvent.NetworkStatus(
                    it, actual.revision, networkCode?.let(::nativeReason),
                    recovering = networkCode == "expert_underlay_unavailable",
                )
            )
        }
        observedNetworkEpoch = report.networkEpoch
        if (report.networkChanged) {
            mutableEvents.emit(ExpertBackendEvent.NetworkChanged(owner, actual.revision, requireNotNull(report.networkEpoch)))
        }
        val exits = body["exits"] as? JsonArray ?: JsonArray(emptyList())
        require(exits.size <= 10_000) { "Native Expert returned too many physical exits" }
        val flows = body["flows"] as? JsonArray ?: JsonArray(emptyList())
        require(flows.size <= 500) { "Native Expert returned too many tracked flows" }
        // Removed physical exits remain visible while native drains their sockets. Keep the
        // binding for retained historical observations too, then prune after native eviction.
        val presentTags = buildSet {
            addAll(exitTags.values)
            exits.mapNotNullTo(this) { (it as? JsonObject)?.let { row -> ExpertNativeJson.string(row, "tag") } }
            flows.mapNotNullTo(this) {
                (it as? JsonObject)?.let { row ->
                    ExpertNativeJson.string(row, "selected_outbound") ?: ExpertNativeJson.string(row, "outbound")
                }
            }
        }
        tagBindings.keys.retainAll(presentTags)
        val byTag = tagBindings.toMap()
        val exitStates = mutableListOf<ExpertExitState>()
        for (entry in exits) {
            val exit = entry as? JsonObject ?: continue
            val key = ExpertNativeJson.string(exit, "tag")?.let(byTag::get) ?: continue
            val phase = ExpertNativeStatusEvidence.exitPhase(
                ExpertNativeJson.string(exit, "phase"), ExpertNativeJson.string(exit, "health"),
            )
            val active = ExpertNativeJson.int(exit, "active_flows")?.coerceAtLeast(0) ?: 0
            exitStates += ExpertExitState(
                key = key,
                phase = phase,
                latencyMs = ExpertNativeJson.long(exit, "latency_ms")?.takeIf { it > 0 },
                reason = ExpertNativeJson.string(exit, "reason")?.let(::nativeReason),
                activeFlows = active,
                drainingFlows = SharedNativeStatusEvidence.drainingFlows(exit, active),
                pendingFlows = ExpertNativeJson.int(exit, "pending_flows")?.coerceAtLeast(0) ?: 0,
                lastCheckMs = ExpertNativeJson.long(exit, "last_check_ms")?.takeIf { it > 0 },
            )
        }
        val selected = appliedSnapshot?.takeIf { it.ack == actual }?.folders?.selected(body).orEmpty()
        mutableEvents.emit(
            ExpertBackendEvent.ExitsSnapshot(
                exitStates, identity = tun, revision = actual.revision,
                selections = selected
            )
        )
        val observedAtMs = System.currentTimeMillis()
        directNetworkFacts(body, observedAtMs)?.let { facts ->
            mutableEvents.emit(ExpertBackendEvent.DirectNetworkSnapshot(facts, owner, actual.revision))
        }
        mutableEvents.emit(ExpertFlowSnapshot.read(body, byTag, owner, actual.revision, observedAtMs))
    }

    private suspend fun signalLost(loss: ExpertServiceLoss, reason: String) {
        loss.mark()
        val identity = loss.claim(tun, serviceLoss, stopping) ?: return
        val safe = SecretRedactor.redact(reason)
        LerNetLog.w(TAG, "Expert native session lost: $safe")
        mutableEvents.emit(ExpertBackendEvent.TunnelLost(identity, context.getString(R.string.expert_platform_tunnel_lost)))
    }

    private fun identity(ack: ExpertNativeAck, owned: TunIdentity): TunIdentity =
        TunIdentity(ack.instanceId, "${ack.interfaceId}:${owned.instanceId}")

    private fun runningAcknowledgement(raw: String): ExpertNativeAck {
        val body = ExpertNativeJson.objectValue(raw, 2_000_000, "Native Expert status")
        check(ExpertNativeJson.boolean(body, "running") == true) {
            context.getString(R.string.expert_platform_native_stopped)
        }
        val identityFields = body.filterKeys { it in setOf("instance_id", "interface_id", "revision") }
        return ExpertNativeAck.decode(JsonObject(identityFields).toString())
    }

    private fun nativeReason(reason: String): String = when (reason) {
        "exit_sleeping" -> context.getString(R.string.expert_platform_exit_sleeping)
        else -> expertNativeFailureExplanation(reason)
    }

    private data class NativeAppliedSnapshot(
        val session: ExpertNativeSession,
        val ack: ExpertNativeAck,
        val identity: TunIdentity,
        val serviceIdentity: TunIdentity,
        val tags: Map<ExpertExitKey, String>,
        val folders: ExpertFolderIndex,
        val probeUrl: String,
    ) {
        val commands = NativeExitCommands(session, ack, identity, tags)
    }

    companion object {
        private const val TAG = "LerNet.Expert"
        private const val PROBE_TIMEOUT_MS = 45_000L
    }
}
