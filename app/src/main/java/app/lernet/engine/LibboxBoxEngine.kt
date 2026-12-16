package app.lernet.engine

import android.content.Context
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.compile.AssembledKeys
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.GeoRuleSetStore
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.policy.TunHoldPolicy
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.redact.LerNetLog
import app.lernet.vpn.EngineProcessHost
import app.lernet.vpn.LibboxCommandHandler
import app.lernet.vpn.LibboxNative
import app.lernet.vpn.LibboxPlatform
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.LibboxStatusClient
import app.lernet.vpn.VpnRuntime
import app.lernet.vpn.expert.ExpertVpnSession
import app.lernet.vpn.expert.ExpertVpnToken
import dagger.hilt.android.qualifiers.ApplicationContext
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.OverrideOptions
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class LibboxBoxEngine internal constructor(
    private val context: Context,
    private val host: EngineProcessHost,
    source: LocalSubscription,
) : BoxEngine {
    @Inject constructor(@ApplicationContext context: Context, host: EngineProcessHost) :
        this(context, host, LibboxStatusClient)

    private val statusScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val streams = LocalEngineStreams(source)
    private val mutex = Mutex()
    private val generation = AtomicInteger(0)
    private val _events = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 64)

    @Volatile
    private var server: CommandServer? = null
    private var statusJob: Job? = null
    private var setupDone = false

    override val isNativeAvailable: Boolean = true
    override val reportsIndividualConnections: Boolean = true

    override val engineVersion: String
        get() = LibboxNative.loadedVersion ?: LibboxNative.PINNED_VERSION

    override val events: Flow<EngineSignal> = _events.asSharedFlow()

    override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
        runCatching { startGuarded(compiledJson, mode, intent) }
            .onFailure { error ->
                val message = error.message ?: error.toString()
                LerNetLog.e(TAG, "start escaped: $message", error)
                CrashTrail.recordFailure("engine.start", error)
                runCatching { releaseOrHold(mode, stopRequested = false) }
                emitFailed(intent, EngineErrorMapper.map(message))
            }
    }

    private suspend fun startGuarded(compiledJson: String, mode: RunMode, intent: Long) {
        if (rejectExpertConflict(intent)) return
        if (compiledJson.isBlank()) return emitFailed(intent, ConnectionCause.InvalidConfig(listOf("пустой compiled JSON")))
        val gen = generation.get()
        mutex.withLock {
            // An Expert reservation can win while Simple waits for the lock.
            if (rejectExpertConflict(intent)) return@withLock
            if (generation.get() != gen) {
                LerNetLog.w(TAG, "start aborted: stop requested")
                return@withLock
            }
            runCatching {
                withContext(Dispatchers.IO) { startLocked(compiledJson, mode) }
            }.onFailure { error ->
                closeStatusClient()
                closeServerLocked()
                releaseOrHold(mode, stopRequested = generation.get() != gen)
                val message = error.message ?: error.toString()
                LerNetLog.e(TAG, "libbox start failed: $message", error)
                CrashTrail.recordFailure("engine.startLocked", error)
                emitFailed(intent, EngineErrorMapper.map(message))
                return@withLock
            }
            if (generation.get() == gen) {
                emitStarted(intent)
                attachStatusClient(intent)
            } else {
                LerNetLog.w(TAG, "start finished after stop; not claiming ready")
                abort()
            }
        }
    }

    private suspend fun rejectExpertConflict(intent: Long): Boolean {
        if (!ExpertVpnSession.isOwned) return false
        emitFailed(intent, ConnectionCause.InvalidConfig(listOf(context.getString(R.string.expert_platform_simple_conflict))))
        return true
    }

    override suspend fun stop() {
        generation.incrementAndGet()
        val closed = withTimeoutOrNull(GRACEFUL_CLOSE_MS) {
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    closeStatusClient()
                    closeServerLocked()
                }
            }
        }
        if (closed == null) {
            LerNetLog.e(TAG, "graceful libbox close timed out after ${GRACEFUL_CLOSE_MS}ms")
        }
        // A delayed simple-mode stop must never tear down a newly reserved Expert service.
        if (!ExpertVpnSession.isOwned) host.stop()
    }

    override fun abort() {
        if (!ExpertVpnSession.isOwned) host.stop()
    }

    /**
     * A failed VPN start keeps the already established interface: with no reader behind it, apps
     * cannot leak around the tunnel while the controller retries. The controller still removes it
     * through [stop] on user stop, revoke or a final failure.
     */
    private fun releaseOrHold(mode: RunMode, stopRequested: Boolean) {
        val vpnUp = VpnRuntime.current() != null
        if (TunHoldPolicy.holdOnStartFailure(mode, stopRequested, vpnUp)) {
            LerNetLog.w(TAG, "start failed; VPN interface kept closed until retry or stop")
            CrashTrail.mark("start failed: tun held closed")
            return
        }
        abort()
    }

    /** Serializes the handover with every simple-mode start and drains the previous service first. */
    suspend fun reserveExpert(
        stillDesired: () -> Boolean = { true },
        onFailure: (TunIdentity?, String) -> Unit,
    ): ExpertVpnToken = mutex.withLock {
        check(stillDesired()) { "Expert handover was superseded before draining Simple" }
        check(!ExpertVpnSession.isOwned) { "Expert VPN is already active" }
        generation.incrementAndGet()
        withContext(Dispatchers.IO) {
            closeStatusClient()
            closeServerLocked()
            host.stop()
            withTimeout(8_000L) {
                while (VpnRuntime.current() != null || LibboxPlatformRegistry.peek() != null) delay(25L)
            }
            check(stillDesired()) { "Expert handover was superseded before service reservation" }
            ExpertVpnSession.reserve(onFailure)
        }
    }

    /** Serialized with Simple and Expert admission. Never starts a VPN service or installs a listener. */
    override suspend fun probeIdle(
        config: ConfigAssembler.Diagnostic,
        url: String,
        timeoutMs: Int,
        stillCurrent: () -> Boolean,
    ): Result<Int>? {
        val owner = generation.get()
        return mutex.withLock {
            fun idle() = owner == generation.get() &&
                server == null &&
                !ExpertVpnSession.isOwned &&
                VpnRuntime.current() == null &&
                LibboxPlatformRegistry.peek() == null &&
                stillCurrent()
            if (!idle()) return@withLock null
            withContext(Dispatchers.IO) {
                try {
                    setupIfNeeded()
                    GeoRuleSetStore.prepareFor(context, config.json)
                    Libbox.checkConfig(config.json)
                    if (!idle()) return@withContext null
                    val temporary = Libbox.newCommandServer(
                        LibboxCommandHandler(), LibboxPlatform(context, vpn = null, tunRequired = false),
                    )
                    try {
                        temporary.start()
                        temporary.startOrReloadService(config.json, OverrideOptions())
                        awaitCommandServerReady(temporary)
                        if (!idle()) return@withContext null
                        val result = CommandSession(temporary, ::idle).probe(config.tag, url, timeoutMs)
                        if (idle()) result.map { it.coerceAtLeast(1) } else null
                    } finally {
                        runCatching { temporary.closeService() }
                        runCatching { temporary.close() }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (idle()) Result.failure(error) else null
                }
            }
        }
    }

    private fun commandSession(): CommandSession? {
        val owner = generation.get()
        val running = server ?: return null
        return CommandSession(running) { generation.get() == owner && server === running }
    }

    override suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> {
        val session = commandSession() ?: return Result.failure(IllegalStateException("command server not started"))
        return withContext(Dispatchers.IO) { session.probe(tag, url, timeoutMs) }
    }

    override suspend fun probeBoost(tag: String, url: String, timeoutMs: Int): BoostProbe? {
        val session = commandSession() ?: return null
        return withContext(Dispatchers.IO) { session.boost(tag, url, timeoutMs) }
    }

    override suspend fun selectBoost(selector: String, tag: String): Boolean {
        // Pin the owner before dispatch. A queued switch must not target a replacement at the same socket.
        val session = commandSession() ?: return false
        return withContext(Dispatchers.IO) {
            mutex.withLock { session.select(selector, tag) }
        }
    }

    override suspend fun validateCompiledConfig(compiledJson: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                setupIfNeeded()
                GeoRuleSetStore.prepareFor(context, compiledJson)
                Libbox.checkConfig(compiledJson)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (rejected: Exception) {
                LerNetLog.w(TAG, "Optional routes rejected (${rejected.javaClass.simpleName})")
                false
            }
        }
    }

    fun notifyRevoked() {
        statusScope.launch(start = CoroutineStart.UNDISPATCHED) {
            emitFailed(null, ConnectionCause.ServiceRevoked)
        }
        abort()
    }

    private suspend fun startLocked(compiledJson: String, mode: RunMode) {
        val build = "versionName=${BuildConfig.VERSION_NAME} versionCode=${BuildConfig.VERSION_CODE} " +
            "gitSha=${BuildConfig.GIT_SHA}"
        LerNetLog.i(TAG, "engine start $build")
        CrashTrail.mark("engine start $build")
        CrashTrail.mark("startLocked enter mode=$mode bytes=${compiledJson.length} stack=${ConfigAssembler.TUN_STACK}")
        setupIfNeeded()
        CrashTrail.mark("assembled-tun-keys=${AssembledKeys.summarize(compiledJson)}")
        CrashTrail.mark(
            "before checkConfig ${compiledJson.length} bytes mode=$mode stack=${ConfigAssembler.TUN_STACK} dns_mode=omit",
        )
        LerNetLog.i(TAG, "checkConfig ${compiledJson.length} bytes mode=$mode")
        GeoRuleSetStore.prepareFor(context, compiledJson)
        nativeCall("checkConfig") { Libbox.checkConfig(compiledJson) }
        CrashTrail.mark("after checkConfig")
        closeStatusClient()
        closeServerLocked()
        CrashTrail.mark("before host.start $mode")
        LerNetLog.i(TAG, "starting host $mode")
        nativeCall("host.start") { host.start(mode) }
        CrashTrail.mark("after host.start")
        val platform = LibboxPlatformRegistry.await()
        CrashTrail.mark("platform ready ${platform.javaClass.simpleName}")
        CrashTrail.mark("before newCommandServer")
        val created = nativeCall("newCommandServer") {
            val handler = commandHandler()
            Libbox.newCommandServer(handler, platform).also(handler::bind)
        }
        CrashTrail.mark("after newCommandServer")
        // A failure in start or startOrReloadService must close this server too.
        server = created
        CrashTrail.mark("before CommandServer.start")
        nativeCall("CommandServer.start") { created.start() }
        CrashTrail.mark("after CommandServer.start")
        CrashTrail.mark("before startOrReloadService")
        nativeCall("startOrReloadService") { created.startOrReloadService(compiledJson, OverrideOptions()) }
        CrashTrail.mark("after startOrReloadService")
        awaitCommandServerReady(created)
        LerNetLog.i(TAG, "command server started ready=${runCatching { created.ready() }.getOrDefault(false)}")
    }

    private fun <T> nativeCall(site: String, block: () -> T): T = try {
        block()
    } catch (error: Throwable) {
        CrashTrail.recordFailure(site, error)
        throw error
    }

    private fun attachStatusClient(intent: Long) {
        statusJob = statusScope.launch {
            for (stream in LocalStream.entries) {
                launch {
                    streams.watch(stream) { event -> _events.emit(EngineSignal(intent, event)) }
                }
            }
        }
    }

    private fun setupIfNeeded() {
        if (setupDone) return
        val root = File(context.filesDir, "libbox")
        val working = File(root, "working")
        val temp = File(root, "temp")
        working.mkdirs()
        temp.mkdirs()
        CrashTrail.mark("native: await libboxReady (SFA path, no Seq.setContext)")
        try {
            LibboxNative.bootstrap(
                context,
                basePath = root.absolutePath,
                workingPath = working.absolutePath,
                tempPath = temp.absolutePath,
            )
            setupDone = LibboxNative.isReady
        } catch (error: Throwable) {
            CrashTrail.recordFailure("Libbox.setup", error)
            throw error
        }
    }

    private fun awaitCommandServerReady(created: CommandServer) {
        CrashTrail.mark("before CommandServer.ready poll")
        val deadlineNs = System.nanoTime() + READY_WAIT_NS
        while (System.nanoTime() < deadlineNs) {
            val ready = runCatching { created.ready() }.getOrDefault(false)
            if (ready) {
                CrashTrail.mark("command server ready")
                return
            }
            Thread.sleep(READY_POLL_MS)
        }
        error("command server not ready after ${READY_WAIT_NS / 1_000_000}ms")
    }

    internal fun commandHandler(): LibboxCommandHandler = LibboxCommandHandler { owner ->
        if (server !== owner) return@LibboxCommandHandler
        CrashTrail.mark("before handler closeService")
        runCatching { owner.closeService() }
            .onFailure { LerNetLog.w(TAG, "handler closeService: ${it.message}", it) }
    }

    private suspend fun closeStatusClient() {
        val running = statusJob
        statusJob = null
        running?.cancelAndJoin()
    }

    private fun closeServerLocked() {
        val running = server
        server = null
        if (running == null) return
        CrashTrail.mark("before closeService")
        runCatching { running.closeService() }
            .onFailure { LerNetLog.w(TAG, "closeService: ${it.message}", it) }
        CrashTrail.mark("before CommandServer.close")
        runCatching { running.close() }
            .onFailure { LerNetLog.w(TAG, "command server close: ${it.message}", it) }
    }

    private suspend fun emitStarted(intent: Long) {
        _events.emit(EngineSignal(intent, EngineEvent.Started))
    }

    private suspend fun emitFailed(intent: Long?, cause: ConnectionCause) {
        _events.emit(EngineSignal(intent, EngineEvent.Failed(cause)))
    }

    companion object {
        private const val TAG = "LerNet.Libbox"
        private const val GRACEFUL_CLOSE_MS = 2_000L
        private const val READY_WAIT_NS = 8_000_000_000L
        private const val READY_POLL_MS = 50L
    }
}
