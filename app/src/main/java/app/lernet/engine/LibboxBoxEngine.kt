package app.lernet.engine

import android.content.Context
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.compile.AssembledKeys
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.redact.LerNetLog
import app.lernet.vpn.EngineProcessHost
import app.lernet.vpn.LibboxCommandHandler
import app.lernet.vpn.LibboxNative
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.LibboxStatusClient
import app.lernet.vpn.VpnRuntime
import app.lernet.vpn.expert.ExpertVpnSession
import app.lernet.vpn.expert.ExpertVpnToken
import app.lernet.engine.policy.TunHoldPolicy
import app.lernet.engine.policy.TunIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.HTTPHeaders
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.OverrideOptions
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout

@Singleton
class LibboxBoxEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val host: EngineProcessHost,
) : BoxEngine {
    private val mutex = Mutex()
    private val generation = AtomicInteger(0)
    private val _events = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 64)

    @Volatile
    private var server: CommandServer? = null
    private var statusClient: LibboxStatusClient? = null
    private var setupDone = false

    override val isNativeAvailable: Boolean = true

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
        if (ExpertVpnSession.isOwned) {
            emitFailed(intent, ConnectionCause.InvalidConfig(listOf(context.getString(R.string.expert_platform_simple_conflict))))
            return
        }
        if (compiledJson.isBlank()) {
            emitFailed(intent, ConnectionCause.InvalidConfig(listOf("пустой compiled JSON")))
            return
        }
        val gen = generation.get()
        mutex.withLock {
            if (ExpertVpnSession.isOwned) {
                emitFailed(intent, ConnectionCause.InvalidConfig(listOf(context.getString(R.string.expert_platform_simple_conflict))))
                return
            }
            if (generation.get() != gen) {
                LerNetLog.w(TAG, "start aborted: stop requested")
                return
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
                return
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

    override suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> =
        withContext(Dispatchers.IO) {
            try {
                val running = server
                if (running == null) {
                    CrashTrail.mark("L7 skipped: command server not started")
                    return@withContext Result.failure(IllegalStateException("command server not started"))
                }
                CrashTrail.mark("before probe CommandServer.ready")
                val ready = runCatching { running.ready() }.getOrDefault(false)
                if (!ready) {
                    CrashTrail.mark("L7 skipped: command server not ready")
                    return@withContext Result.failure(IllegalStateException("command server not ready"))
                }
                CrashTrail.mark("before urlTestOutbound tag=$tag timeoutMs=$timeoutMs")
                Result.success(probeViaCommandClient(tag, url, timeoutMs))
            } catch (error: Throwable) {
                CrashTrail.recordFailure("L7 probe", error)
                Result.failure(error)
            }
        }

    override suspend fun probeBoost(tag: String, url: String, timeoutMs: Int): BoostProbe? =
        withContext(Dispatchers.IO) {
            try {
                if (server?.ready() != true) return@withContext null
                val client = Libbox.newStandaloneCommandClient()
                try {
                    val result = client.urlTestOutbound(tag, url, timeoutMs)
                    val failure = result.error.orEmpty().lowercase(java.util.Locale.ROOT)
                    when {
                        failure.startsWith("outbound or endpoint not found") || server == null -> null
                        failure.contains("deadline exceeded") || failure.contains("timeout") || failure.contains("timed out") ->
                            BoostProbe(BoostOutcome.TIMEOUT)
                        failure.isNotBlank() -> BoostProbe(BoostOutcome.ERROR)
                        else -> BoostProbe.reply(result.delay)
                    }
                } finally {
                    runCatching { client.disconnect() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    override suspend fun selectBoost(selector: String, tag: String): Boolean = withContext(Dispatchers.IO) {
        if (server == null) return@withContext false
        try {
            val client = Libbox.newStandaloneCommandClient()
            try {
                client.selectOutbound(selector, tag)
                true
            } finally {
                runCatching { client.disconnect() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun validateBoostConfig(compiledJson: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                setupIfNeeded()
                Libbox.checkConfig(compiledJson)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (rejected: Exception) {
                LerNetLog.w(TAG, "Boost configuration check rejected (${rejected.javaClass.simpleName})")
                false
            }
        }
    }

    fun notifyRevoked() {
        emitFailed(null, ConnectionCause.ServiceRevoked)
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
        LerNetLog.i(TAG, "assembled json: $compiledJson")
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
            Libbox.newCommandServer(LibboxCommandHandler(::onServiceStopRequested), platform)
        }
        CrashTrail.mark("after newCommandServer")
        CrashTrail.mark("before CommandServer.start")
        nativeCall("CommandServer.start") { created.start() }
        CrashTrail.mark("after CommandServer.start")
        CrashTrail.mark("before startOrReloadService")
        nativeCall("startOrReloadService") { created.startOrReloadService(compiledJson, OverrideOptions()) }
        CrashTrail.mark("after startOrReloadService")
        server = created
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
        runCatching {
            val client = LibboxStatusClient { event ->
                val emitted = _events.tryEmit(EngineSignal(intent, event))
                if (!emitted) {
                    LerNetLog.w(TAG, "status event dropped")
                }
            }
            statusClient = client
            client.start()
        }.onFailure { error ->
            LerNetLog.w(TAG, "status client attach failed: ${error.message}", error)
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

    private fun onServiceStopRequested() {
        CrashTrail.mark("before handler closeService")
        runCatching { server?.closeService() }
            .onFailure { LerNetLog.w(TAG, "handler closeService: ${it.message}", it) }
    }

    private fun closeStatusClient() {
        val running = statusClient
        statusClient = null
        running?.close()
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

    private fun emitStarted(intent: Long) {
        val emitted = _events.tryEmit(EngineSignal(intent, EngineEvent.Started))
        if (!emitted) {
            LerNetLog.w(TAG, "Started event dropped")
        }
    }

    private fun probeViaCommandClient(tag: String, url: String, timeoutMs: Int): Int {
        CrashTrail.mark("before newStandaloneCommandClient")
        val client = try {
            Libbox.newStandaloneCommandClient()
        } catch (error: Throwable) {
            CrashTrail.recordFailure("L7 newStandaloneCommandClient", error)
            throw error
        }
        CrashTrail.mark("after newStandaloneCommandClient")
        try {
            // Standalone unary calls manage their own RPC connection; connect() requires a stream handler.
            return urlTestOrGet(client, tag, url, timeoutMs)
        } finally {
            CrashTrail.mark("before L7 client.disconnect")
            runCatching { client.disconnect() }
                .onFailure { LerNetLog.w(TAG, "L7 probe client disconnect: ${it.message}", it) }
        }
    }

    private fun urlTestOrGet(client: CommandClient, tag: String, url: String, timeoutMs: Int): Int {
        CrashTrail.mark("before urlTestOutbound JNI tag=$tag")
        val tested = try {
            client.urlTestOutbound(tag, url, timeoutMs)
        } catch (error: Throwable) {
            CrashTrail.recordFailure("L7 urlTestOutbound", error)
            null
        }
        if (tested != null) {
            val failure = tested.error
            if (!failure.isNullOrBlank()) {
                error("urlTest $tag: $failure")
            }
            CrashTrail.mark("after urlTestOutbound JNI delay=${tested.delay}")
            return tested.delay
        }
        CrashTrail.mark("before getURLViaOutbound tag=$tag")
        val fetched = try {
            client.getURLViaOutbound(tag, url, timeoutMs, GET_URL_LIMIT, HTTPHeaders())
        } catch (error: Throwable) {
            CrashTrail.recordFailure("L7 getURLViaOutbound", error)
            throw error
        }
        if (fetched.status() !in 200..299) {
            error("getURL $tag HTTP ${fetched.status()}")
        }
        CrashTrail.mark("after getURLViaOutbound status=${fetched.status()}")
        return fetched.elapsedMs()
    }

    private fun emitFailed(intent: Long?, cause: ConnectionCause) {
        val emitted = _events.tryEmit(EngineSignal(intent, EngineEvent.Failed(cause)))
        if (!emitted) {
            LerNetLog.w(TAG, "Failed event dropped: ${cause.labelRu()}")
        }
    }

    companion object {
        private const val TAG = "LerNet.Libbox"
        private const val GRACEFUL_CLOSE_MS = 2_000L
        private const val GET_URL_LIMIT = 2_048
        private const val READY_WAIT_NS = 8_000_000_000L
        private const val READY_POLL_MS = 50L
    }
}
