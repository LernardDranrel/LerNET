package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.JournalRedactor
import app.lernet.desktop.protection.ProtectionLease
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertBackendEvent
import app.lernet.engine.policy.ExpertExitCommand
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertFlowSnapshot
import app.lernet.engine.policy.ExpertFolderIndex
import app.lernet.engine.policy.ExpertNativeStatusEvidence
import app.lernet.engine.policy.ExpertProbeResult
import app.lernet.engine.policy.ExpertRuntimeBackend
import app.lernet.engine.policy.ExpertServiceReport
import app.lernet.engine.policy.ExpertStateUncertainException
import app.lernet.engine.policy.ExpertTunnelAck
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.policy.directNetworkFacts
import app.lernet.engine.policy.expertNativeFailureExplanation
import app.lernet.engine.text.UserText
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.PolicyProgram
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Owns one native process. Policy replacement never launches a second ingress. */
internal interface WindowsExpertOwner {
    fun workspaceDirectory(): Path
    fun admissionCurrent(): Boolean
    fun reserveExpertMode()
    fun releaseExpertMode(restorePrevious: Boolean = false)
}

internal class WindowsExpertBackend(
    private val simple: WindowsExpertOwner,
    private val scope: CoroutineScope,
    private val assemble: (PolicyProgram) -> PolicyAssembledConfig,
    private val log: (String) -> Unit,
    private val controlReady: (Path, Int) -> Unit = { _, _ -> },
    private val elevated: () -> Boolean = { WindowsElevation.isElevated },
    private val prepareBinary: ((Path) -> Path)? = null,
    private val verifyRoutes: (ExpertNativeAck) -> String? = { WindowsRouteInspector.checkExpert(it.interfaceId) },
    private val physicalNetwork: () -> String = { WindowsPhysicalNetwork.select().name },
    private val spawn: (List<String>, Path) -> Process = { arguments, directory ->
        ProcessBuilder(arguments).directory(directory.toFile()).redirectErrorStream(true).start()
    },
    private val prepareIngress: (Path, String, () -> ProtectionLease) -> JsonObject? = { _, _, _ -> null },
    private val beforeStop: () -> Unit = {},
    private val prepareControlSecret: (Path, String) -> Path = ::createControlSecret,
    private val permitIngress: (ExpertNativeAck, () -> ProtectionLease) -> Unit = { _, _ -> },
) : ExpertRuntimeBackend {
    private data class OwnedControl(val process: Process, val client: ExpertControlClient, val epoch: Long)
    private class ExitOrder {
        var accepted = 0L
    }
    private data class Applied(val ack: ExpertNativeAck, val config: PolicyAssembledConfig, val owner: OwnedControl) {
        val folders = ExpertFolderIndex(config)
        val commands = ConcurrentHashMap<ExpertExitKey, ExitOrder>()
    }
    private val lifecycleLock = Any()
    private val epoch = AtomicLong()
    val operationGeneration: Long get() = epoch.get()
    private val mutableEvents = MutableSharedFlow<ExpertBackendEvent>(extraBufferCapacity = 1024)

    @Volatile private var process: Process? = null

    @Volatile private var client: ExpertControlClient? = null

    @Volatile private var applied: Applied? = null

    @Volatile private var tagBindings: Map<String, ExpertExitKey> = emptyMap()

    @Volatile private var negotiated = PolicyControlCapabilities.RESTART_ONLY

    @Volatile private var negotiatedEpoch: Long? = null

    @Volatile private var nativeNetworkEpoch: Long? = null

    @Volatile var underlayInterface: String? = null
        private set

    @Volatile var corePath: Path? = null
        private set

    @Volatile var controlPort: Int? = null
        private set
    private var polling: Job? = null
    private var reserved = false
    private var revocationPending = false
    private var handover: AppTraffic.Handover? = null
    private var refreshingLink: Any? = null
    override val capabilities get() = negotiated
    override val events = mutableEvents.asSharedFlow()
    val assembled: PolicyAssembledConfig? get() = applied?.config
    val identity: TunIdentity? get() = applied?.ack?.identity()
    fun processLease(): ProtectionLease? = process?.takeIf { it.isAlive }?.let(::leaseFor)

    override suspend fun negotiateCapabilities(): PolicyControlCapabilities {
        val ticket = epoch.get()
        return withContext(Dispatchers.IO) {
            val owner = ensureControl(ticket)
            val result = owner.client.capabilities()
            synchronized(lifecycleLock) {
                check(isCurrent(owner)) { "Проверка возможностей отменена" }
                negotiated = result
                negotiatedEpoch = ticket
            }
            result
        }
    }

    override suspend fun start(program: PolicyProgram): ExpertTunnelAck = withContext(Dispatchers.IO) {
        val ticket = requireNotNull(negotiatedEpoch) { "Запуск управления отменён; повтори включение" }
        check(ticket == epoch.get()) { "Запуск был отменён" }
        check(elevated()) { "Эксперту нужны права администратора для общего туннеля" }
        val owner = ensureControl(ticket)
        val local = owner.client
        check(capabilities.preservesTun && capabilities.atomicRules && capabilities.independentExits) {
            "Встроенное ядро не подтвердило постоянный туннель и независимые выходы"
        }
        synchronized(lifecycleLock) {
            check(isCurrent(owner) && applied == null) { "Ожидается завершение предыдущего сеанса" }
        }
        try {
            // Keep the existing connection until both the real network and the new
            // configuration are ready. A delayed preflight cannot take a later session.
            awaitPhysicalUnderlay(ticket)
            val config = assemble(program)
            check(config.isValid) { config.errors.joinToString("\n") }
            synchronized(lifecycleLock) {
                check(isCurrent(owner)) { "Запуск был отменён" }
                check(applied == null) { "Эксперт уже запущен" }
                check(simple.admissionCurrent()) { WindowsExpertRequest.CHANGED }
                handover = AppTraffic.Handover().also { it.begin() }
                simple.reserveExpertMode()
                reserved = true
            }
            val ingress = Json.parseToJsonElement(config.ingressJson) as JsonObject
            val tunName = (ingress["inbounds"] as? JsonArray)?.filterIsInstance<JsonObject>()
                ?.firstOrNull { it.nativeString("type") == "tun" }
                ?.nativeString("interface_name", 256)
                ?: error("В конфигурации отсутствует имя общего туннеля")
            val guardedAdapter = prepareIngress(requireNotNull(corePath), tunName) { leaseFor(owner.process) }
            synchronized(lifecycleLock) { check(isCurrent(owner)) { "Запуск был отменён" } }
            check(simple.admissionCurrent()) { WindowsExpertRequest.CHANGED }
            val response = local.request(
                "start",
                buildJsonObject {
                    put("revision", program.revision)
                    put("ingress", ingress)
                    put("policy", Json.parseToJsonElement(config.policyJson))
                    put("exits", Json.parseToJsonElement(config.exitManifestJson))
                    if (guardedAdapter != null) put("guarded_adapter", guardedAdapter)
                }
            )
            val ack = local.acknowledgement(response)
            check(ack.revision == program.revision) { "Ядро подтвердило другую версию схемы" }
            verifyRoutes(ack)?.let { error(it) }
            synchronized(lifecycleLock) {
                check(isCurrent(owner)) { "Запуск был отменён" }
                check(simple.admissionCurrent()) { WindowsExpertRequest.CHANGED }
                permitIngress(ack) { leaseFor(owner.process) }
                check(isCurrent(owner)) { "Запуск был отменён" }
                check(simple.admissionCurrent()) { WindowsExpertRequest.CHANGED }
                applied = Applied(ack, config, owner)
                tagBindings = config.exitTags.entries.associate { it.value to it.key }
                handover?.ready()
            }
            config.notes.forEach { log("Схема применена: $it") }
            startPolling(owner)
            ExpertTunnelAck(ack.identity(), ack.revision)
        } catch (failure: Exception) {
            // An explicit Stop records its epoch before waiting for cleanup and must never revive Simple.
            val restorePrevious = epoch.get() == ticket && simple.admissionCurrent()
            shutdownOwnedProcess(owner, restorePrevious)
            throw failure
        }
    }

    override suspend fun apply(program: PolicyProgram, expected: TunIdentity): ExpertTunnelAck = withContext(Dispatchers.IO) {
        val before = requireApplied(expected)
        val config = assemble(program)
        check(config.isValid) { config.errors.joinToString("\n") }
        val local = before.owner.client
        val ack = try {
            local.acknowledgement(
                local.request(
                    "apply",
                    identityPayload(before.ack) {
                        put("revision", program.revision)
                        put("policy", Json.parseToJsonElement(config.policyJson))
                        put("exits", Json.parseToJsonElement(config.exitManifestJson))
                    }
                )
            )
        } catch (failure: Exception) {
            // A lost response can occur after native publication. Only status can prove which plan is active.
            val actual = runCatching {
                val body = local.request("status", timeoutMs = 4_000)
                check(body.nativeBoolean("running") == true) { "Ядро не подтвердило работающий туннель" }
                local.acknowledgement(body)
            }.getOrNull()
            when {
                actual?.identity() == expected && actual.revision == program.revision -> actual
                actual == before.ack && failure is ExpertControlRejectedException && failure.status in 400..499 -> throw failure
                else -> {
                    shutdownOwnedProcess(before.owner)
                    throw ExpertStateUncertainException(
                        "Ядро не подтвердило активную версию. Общий TUN остановлен; повтори запуск.", failure
                    )
                }
            }
        }
        if (ack.identity() != expected || ack.revision != program.revision) {
            shutdownOwnedProcess(before.owner)
            throw ExpertStateUncertainException("Идентификатор туннеля или версия схемы изменились без подтверждения")
        }
        synchronized(lifecycleLock) {
            check(applied === before && isCurrent(before.owner)) { "Применение было отменено" }
            applied = Applied(ack, config, before.owner)
            tagBindings = tagBindings + config.exitTags.entries.associate { it.value to it.key }
            handover?.revised()
        }
        config.notes.forEach { log("Схема применена: $it") }
        ExpertTunnelAck(expected, ack.revision)
    }

    override suspend fun stop(expected: TunIdentity?) = withContext(Dispatchers.IO) {
        // Stop without an identity also cancels an in-flight start. A repeat addressed to an
        // earlier tunnel cannot claim the replacement between negotiation and publication.
        if (expected == null) {
            shutdownOwnedProcess()
        } else {
            synchronized(lifecycleLock) {
                val current = applied
                if (current == null && !revocationPending) return@synchronized
                check(current == null || current.ack.identity() == expected) { "Нельзя остановить другой туннель" }
                shutdownOwnedProcess()
            }
        }
    }

    override suspend fun wakeExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) =
        exitCommand("wake", key, command, lifecycle.startupTimeoutMs.toInt())

    override suspend fun sleepExit(key: ExpertExitKey, command: ExpertExitCommand) =
        exitCommand("sleep", key, command, 4_000)

    override suspend fun recoverExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) =
        exitCommand("recover", key, command, lifecycle.startupTimeoutMs.toInt())

    private suspend fun exitCommand(operation: String, key: ExpertExitKey, command: ExpertExitCommand, timeout: Int) =
        withContext(Dispatchers.IO) {
            val before = requireApplied(command.owner.identity)
            val tag = before.config.exitTags[key] ?: error("Выход отсутствует в активной схеме")
            // The local HTTP control call is blocking. Serialize only commands
            // for this physical exit, leaving stop and other exits independent.
            val order = before.commands.computeIfAbsent(key) { ExitOrder() }
            synchronized(order) {
                check(applied === before && isCurrent(before.owner)) { "Подключение изменилось." }
                command.checkCurrent(before.ack.identity(), before.ack.revision, order.accepted)
                order.accepted = command.order
                val response = before.owner.client.request(operation, identityPayload(before.ack) { put("tag", tag) }, timeout)
                check(response.nativeBoolean("ok") == true && applied === before && isCurrent(before.owner)) {
                    "Ядро не подтвердило изменение состояния выхода."
                }
            }
        }

    override suspend fun clearClosed(expected: TunIdentity, revision: Long, ids: Set<String>) = withContext(Dispatchers.IO) {
        val before = requireApplied(expected)
        check(before.ack.revision == revision) { "Рабочая схема изменилась." }
        val rows = ExpertNativeStatusEvidence.nativeFlowIds(ids)
        val response = before.owner.client.request(
            "clear_history",
            identityPayload(before.ack) {
                put("flow_ids", JsonArray(rows.map { JsonPrimitive(it) }))
            },
            4_000
        )
        check(response.nativeBoolean("ok") == true) { "Ядро не подтвердило очистку истории." }
    }

    suspend fun networkChanged() = withContext(Dispatchers.IO) {
        val change = Any()
        val before = synchronized(lifecycleLock) {
            val current = applied ?: return@withContext
            refreshingLink = change
            handover?.pause()
            current
        }
        try {
            // Keep the TUN and wait for the next current poll to prove both native and Windows routes.
            val underlay = runCatching { physicalNetwork() }.getOrNull() ?: return@withContext
            before.owner.client.request(
                "network_changed", identityPayload(before.ack) { put("underlay_interface", underlay) }, 4_000
            )
        } finally {
            synchronized(lifecycleLock) { if (refreshingLink === change) refreshingLink = null }
        }
        Unit
    }

    override suspend fun probeExit(
        key: ExpertExitKey,
        timeoutMs: Long,
        expected: ExpertTunnelAck
    ): ExpertProbeResult = withContext(Dispatchers.IO) {
        val before = requireApplied(expected.identity)
        check(before.ack.revision == expected.revision && isCurrent(before.owner)) { "Подключение изменилось." }
        val tag = before.config.exitTags[key] ?: return@withContext ExpertProbeResult(null, "Выход отсутствует в активной схеме")
        val budget = timeoutMs.coerceIn(1_000, 45_000).toInt()
        val response = before.owner.client.request(
            "probe",
            identityPayload(before.ack) {
                put("tag", tag)
                put("url", before.config.probeUrl)
                put("timeout_ms", budget)
            },
            (budget + 1_000).coerceAtMost(60_000)
        )
        check(applied === before && isCurrent(before.owner)) { "Подключение изменилось." }
        ExpertProbeResult(
            response.nativeLong("https_latency_ms")?.takeIf { it > 0 },
            response.nativeString("reason", 256)?.let(::nativeReason)
        )
    }

    private suspend fun awaitPhysicalUnderlay(ticket: Long): String {
        var last: Exception? = null
        repeat(180) {
            check(ticket == epoch.get()) { "Запуск был отменён" }
            check(simple.admissionCurrent()) { WindowsExpertRequest.CHANGED }
            try {
                return physicalNetwork().also {
                    log(DiagnosticJournal.wire(DiagEvent.UNDERLAY_WAIT, DiagKind.EDGE, "outcome" to "found"))
                }
            } catch (failure: Exception) {
                last = failure
                log(DiagnosticJournal.wire(DiagEvent.UNDERLAY_WAIT, DiagKind.STATE, "state" to "absent"))
                delay(1_000)
            }
        }
        last?.let { throw it }
        error(
            "Нет подключённого физического адаптера. Подключите Wi‑Fi или Ethernet. Параметры другого VPN не изменяются."
        )
    }

    private fun ensureControl(ticket: Long): OwnedControl = synchronized(lifecycleLock) {
        check(ticket == epoch.get()) { "Запуск управления отменён" }
        if (revocationPending) {
            throw ExpertStateUncertainException("Windows не подтвердила отзыв разрешения туннеля; повтори «Остановить»")
        }
        val existing = process
        client?.takeIf { existing?.isAlive == true }?.let {
            return@synchronized OwnedControl(requireNotNull(existing), it, ticket)
        }
        check(elevated()) { "Запусти LerNET от имени администратора для Эксперта" }
        val directory = simple.workspaceDirectory().resolve("expert-runtime")
        Files.createDirectories(directory)
        val secured = prepareBinary?.invoke(directory) ?: WindowsExpertProtection.prepareProtectedCore(installCore(directory)).getOrThrow()
        check(ticket == epoch.get()) { "Запуск управления отменён" }
        corePath = secured
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
        val tokenFile = prepareControlSecret(secured, token)
        val privateDirectory = tokenFile.parent
        val ready = CompletableFuture<Int>()
        val child = try {
            spawn(
                listOf(
                    secured.toString(), "expert", "--listen", "127.0.0.1:0",
                    "--owner-pid", ProcessHandle.current().pid().toString(),
                    "--owner-started-ms", ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli().toString(),
                    "--token-file", tokenFile.toString(),
                ),
                secured.parent
            )
        } catch (failure: Exception) {
            Files.deleteIfExists(tokenFile)
            Files.deleteIfExists(privateDirectory)
            throw failure
        }
        process = child
        thread(name = "lernet-expert-output", isDaemon = true) {
            try {
                child.inputStream.bufferedReader().useLines { lines ->
                    val redactor = JournalRedactor()
                    lines.forEach { line ->
                        if (line.startsWith("LERNET_CONTROL_READY ")) {
                            val value = Json.parseToJsonElement(line.substringAfter(' ')) as JsonObject
                            val port = value.nativeInt("port")
                            check(port != null && port in 1..65535)
                            ready.complete(port)
                        } else {
                            try {
                                log(redactor.record(line.replace(token, "***")).take(4_000))
                            } catch (failure: Exception) {
                                // The line is already off the pipe. File and redactor errors keep the drain going.
                                if (!DiagnosticJournal.writerFailureKillsProcess(failure)) return@forEach
                                child.destroy()
                                ready.completeExceptionally(IllegalStateException("Не удалось сохранить журнал ядра", failure))
                                return@useLines
                            }
                        }
                    }
                }
                if (!ready.isDone) {
                    ready.completeExceptionally(IllegalStateException("Ядро завершилось до открытия управления"))
                }
            } catch (failure: Exception) {
                runCatching { log(DiagnosticJournal.wire(DiagEvent.STDOUT_BROKEN, DiagKind.EDGE, "code" to "reader")) }
                ready.completeExceptionally(IllegalStateException("Не удалось прочитать состояние ядра", failure))
            }
        }
        try {
            val port = ready.get(30, TimeUnit.SECONDS)
            check(ticket == epoch.get()) { "Запуск управления отменён" }
            controlPort = port
            val local = ExpertControlClient(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), token).also {
                client = it
                controlReady(secured, port)
            }
            OwnedControl(child, local, ticket)
        } catch (failure: Exception) {
            child.destroyForcibly()
            check(child.waitFor(5, TimeUnit.SECONDS)) { "Windows не подтвердила отмену запуска ядра" }
            process = null
            client = null
            controlPort = null
            throw IllegalStateException("Ядро не открыло локальное управление за 30 секунд", failure)
        } finally {
            Files.deleteIfExists(tokenFile)
            Files.deleteIfExists(privateDirectory)
        }
    }

    private fun startPolling(owner: OwnedControl) = synchronized(lifecycleLock) {
        if (!isCurrent(owner)) return@synchronized
        polling?.cancel()
        polling = scope.launch(Dispatchers.IO) { poll(owner) }
    }

    private suspend fun poll(owner: OwnedControl) {
        var failed = 0
        while (epoch.get() == owner.epoch) {
            val snapshot = applied?.takeIf { it.owner === owner } ?: return
            val route = synchronized(lifecycleLock) {
                if (applied === snapshot && refreshingLink == null) handover?.observe() else null
            }
            if (route == null) {
                delay(1_000)
                continue
            }
            try {
                check(owner.process.isAlive) { "Процесс ядра завершился." }
                val response = owner.client.request("status", timeoutMs = 4_000)
                if (!receiveStatus(response, snapshot, route)) return
                failed = 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                route.resolve(false)
                if (epoch.get() != owner.epoch) return
                if (!owner.process.isAlive) {
                    reportProcessExit(snapshot, failure)
                    return
                }
                if (applied !== snapshot) {
                    failed = 0
                } else if (++failed >= 3) {
                    reportUnconfirmed(snapshot)
                }
            }
            delay(1_000)
        }
    }

    private suspend fun reportUnconfirmed(snapshot: Applied) {
        mutableEvents.emit(
            ExpertBackendEvent.NetworkStatus(
                snapshot.ack.identity(), snapshot.ack.revision,
                "Ядро не подтвердило состояние туннеля. Повторяем проверку.",
            )
        )
    }

    private fun interruptAppRequests(snapshot: Applied) = synchronized(lifecycleLock) {
        if (applied === snapshot) handover?.interrupt()
    }

    private suspend fun reportProcessExit(snapshot: Applied, failure: Exception) {
        interruptAppRequests(snapshot)
        log(DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "code" to "dead"))
        val reason = UserText.withReason("Связь с ядром потеряна", failure)
        mutableEvents.emit(ExpertBackendEvent.TunnelLost(snapshot.ack.identity(), reason))
    }

    private suspend fun receiveStatus(
        body: JsonObject,
        snapshot: Applied,
        route: AppTraffic.Handover.Check,
    ): Boolean {
        if (applied !== snapshot) return true
        val actual = snapshot.owner.client.acknowledgement(body)
        check(actual == snapshot.ack) { "Ядро сообщило о другом туннеле или другой версии схемы" }
        val report = ExpertServiceReport.read(body, nativeNetworkEpoch)
        when (report.state) {
            ExpertServiceReport.State.OUTDATED -> return true
            ExpertServiceReport.State.UNKNOWN -> {
                if (!route.resolve(false)) return true
                reportUnconfirmed(snapshot)
                return true
            }
            ExpertServiceReport.State.STOPPED -> {
                interruptAppRequests(snapshot)
                val code = body.nativeString("stop_reason", 256)
                log(DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "code" to "status_stop", "state" to code))
                val reason = code?.let(::nativeReason) ?: "Ядро сообщило об остановке туннеля"
                mutableEvents.emit(ExpertBackendEvent.TunnelLost(actual.identity(), reason))
                return false
            }
            ExpertServiceReport.State.RUNNING -> Unit
        }
        val networkCode = report.networkFailure
        val routeFailure = if (networkCode == null && (report.networkChanged || route.paused)) {
            route.hold()
            verifyRoutes(actual)
        } else {
            null
        }
        if (applied !== snapshot || !isCurrent(snapshot.owner)) return true
        val usable = networkCode == null && routeFailure == null
        if (!route.resolve(usable, changed = report.networkChanged)) return true
        mutableEvents.emit(
            ExpertBackendEvent.NetworkStatus(
                actual.identity(), actual.revision, routeFailure ?: networkCode?.let(::nativeReason),
                recovering = networkCode == "expert_underlay_unavailable",
            )
        )
        mutableEvents.emit(
            ExpertBackendEvent.RetiredCleanupSnapshot(
                ExpertNativeStatusEvidence.retiredCleanupFailures(body), actual.identity(), actual.revision,
            )
        )
        val underlay = body.nativeString("underlay_interface", 256)
        if (report.networkChanged) {
            val epoch = requireNotNull(report.networkEpoch)
            log(DiagnosticJournal.wire(DiagEvent.NET_EPOCH, DiagKind.EDGE, "state" to epoch.toString()))
            mutableEvents.emit(ExpertBackendEvent.NetworkChanged(actual.identity(), actual.revision, epoch))
        }
        if (underlay != null && underlay != underlayInterface) {
            log(DiagnosticJournal.wire(DiagEvent.UNDERLAY_BOUND, DiagKind.EDGE, "state" to underlay.replace(' ', '_')))
        }
        // Logging or emitting can yield to Stop/Apply. Commit both fields only for the surviving owner.
        val byTag = synchronized(lifecycleLock) {
            if (applied !== snapshot || epoch.get() != snapshot.owner.epoch) return true
            nativeNetworkEpoch = report.networkEpoch
            underlayInterface = underlay ?: underlayInterface
            tagBindings
        }
        val exits = (body["exits"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val value = entry as? JsonObject ?: return@mapNotNull null
            val key = value.nativeString("tag")?.let(byTag::get) ?: return@mapNotNull null
            val phase = nativeExitPhase(value)
            val reason = value.nativeString("reason", 256)?.let(::nativeReason)
                ?: if (phase == ExitPhase.READY && value.nativeString("health", 64) != "healthy") {
                    "Работа выхода через HTTPS пока не подтверждена"
                } else {
                    null
                }
            val active = value.nativeInt("active_flows")?.coerceAtLeast(0) ?: 0
            ExpertExitState(
                key, phase, latencyMs = value.nativeLong("latency_ms")?.takeIf { it > 0 }, reason = reason,
                activeFlows = active,
                drainingFlows = ExpertNativeStatusEvidence.drainingFlows(value, active),
                pendingFlows = value.nativeInt("pending_flows")?.coerceAtLeast(0) ?: 0,
                lastCheckMs = value.nativeLong("last_check_ms")
            )
        }
        mutableEvents.emit(
            ExpertBackendEvent.ExitsSnapshot(
                exits, actual.identity(), revision = actual.revision,
                selections = snapshot.folders.selected(body)
            )
        )
        val observedAtMs = System.currentTimeMillis()
        directNetworkFacts(body, observedAtMs)?.let {
            mutableEvents.emit(ExpertBackendEvent.DirectNetworkSnapshot(it, actual.identity(), actual.revision))
        }
        mutableEvents.emit(ExpertFlowSnapshot.read(body, byTag, actual.identity(), actual.revision, observedAtMs))
        val observedTags = listOf("exits", "flows").flatMap { field ->
            (body[field] as? JsonArray).orEmpty().mapNotNull { item ->
                val value = item as? JsonObject ?: return@mapNotNull null
                if (field == "exits") {
                    value.nativeString("tag")
                } else {
                    value.nativeString("selected_outbound") ?: value.nativeString("outbound")
                }
            }
        }.toSet() + snapshot.config.exitTags.values
        synchronized(lifecycleLock) {
            if (applied === snapshot) tagBindings = tagBindings.filterKeys { it in observedTags }
        }
        return true
    }

    private fun requireApplied(expected: TunIdentity? = null): Applied {
        val current = requireNotNull(applied) { "Туннель Эксперта не запущен" }
        check(expected == null || current.ack.identity() == expected) { "Операция относится к другому туннелю" }
        return current
    }

    private fun isCurrent(owner: OwnedControl): Boolean =
        epoch.get() == owner.epoch && process === owner.process && client === owner.client && owner.process.isAlive

    private fun leaseFor(owned: Process): ProtectionLease {
        check(owned.isAlive) { "Собственное ядро уже остановлено" }
        return ProtectionLease(owned.pid(), owned.info().startInstant().orElseThrow().toEpochMilli())
    }

    private fun shutdownOwnedProcess(expectedOwner: OwnedControl? = null, restorePrevious: Boolean = false) {
        // Explicit Stop cancels preparation before waiting for the lifecycle lock. A late failed operation must not cancel a successor.
        if (expectedOwner == null) epoch.incrementAndGet()
        synchronized(lifecycleLock) {
            var cleanupEpoch = epoch.get()
            if (expectedOwner != null) {
                if (epoch.get() != expectedOwner.epoch || process !== expectedOwner.process || client !== expectedOwner.client) return
                cleanupEpoch = epoch.incrementAndGet()
            }
            handover?.interrupt()
            polling?.cancel()
            val owned = process
            // A failed revocation never prevents terminating our core, but must not restore an unprotected mode.
            val revocationFailure = if (owned != null || revocationPending) runCatching(beforeStop).exceptionOrNull() else null
            // Core exit is not proof of guardian revocation. Preserve a failed operation
            // independently of the process reference so an explicit Stop can retry it.
            revocationPending = revocationFailure != null
            owned?.destroy()
            if (owned != null && !owned.waitFor(5, TimeUnit.SECONDS)) {
                owned.destroyForcibly()
                check(owned.waitFor(5, TimeUnit.SECONDS)) { "Windows не подтвердила остановку собственного ядра" }
            }
            if (process === owned) {
                process = null
                client = null
                applied = null
                tagBindings = emptyMap()
                controlPort = null
                negotiated = PolicyControlCapabilities.RESTART_ONLY
                negotiatedEpoch = null
                nativeNetworkEpoch = null
                underlayInterface = null
                refreshingLink = null
                if (reserved) {
                    simple.releaseExpertMode(revocationFailure == null && restorePrevious && epoch.get() == cleanupEpoch)
                    reserved = false
                }
            }
            if (revocationFailure != null) {
                throw ExpertStateUncertainException(
                    "Ядро остановлено, но Windows не подтвердила отзыв разрешения туннеля. Системная защита сохранена.",
                    revocationFailure,
                )
            }
            handover?.finish()
            handover = null
        }
    }

    private fun installCore(directory: Path): Path {
        BundledCore.install(directory)
        val expected = javaClass.getResourceAsStream("/runtime/lernet-core.exe.sha256")?.bufferedReader()?.use {
            it.readText().trim().substringBefore(' ').uppercase(Locale.ROOT)
        }
            ?: error("В сборке отсутствует контрольная сумма экспертного ядра")
        check(expected.matches(Regex("[0-9A-F]{64}"))) { "Некорректная контрольная сумма ядра" }
        val target = directory.resolve("lernet-core.exe")
        if (Files.isRegularFile(target) && checksum(target) == expected) return target
        val temporary = Files.createTempFile(directory, "core-", ".part")
        try {
            val source = javaClass.getResourceAsStream("/runtime/lernet-core.exe") ?: error("В сборке отсутствует экспертное ядро")
            source.use { Files.copy(it, temporary, StandardCopyOption.REPLACE_EXISTING) }
            check(checksum(temporary) == expected) { "Контрольная сумма экспертного ядра не совпала" }
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
        return target
    }

    private fun checksum(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02X".format(it) }
    }

    private fun identityPayload(
        ack: ExpertNativeAck,
        extra: JsonObjectBuilder.() -> Unit = {},
    ) = buildJsonObject {
        put("instance_id", ack.instanceId)
        put("interface_id", ack.interfaceId)
        put("expected_revision", ack.revision)
        extra()
    }

    private fun ExpertNativeAck.identity() = TunIdentity(instanceId, interfaceId)

    private fun nativeReason(code: String): String = when (code) {
        "exit_sleeping" -> "Выход спит; проверка не пробуждает его"
        "https_probe_failed" -> "HTTPS-запрос через этот выход не получил ответа"
        "exit_unavailable" -> "Выход недоступен в текущей схеме"
        "exit_pending_flow_limit" -> "Очередь первого подключения заполнена"
        else -> expertNativeFailureExplanation(code)
    }
}

/** Protocol readiness alone does not prove that traffic still reaches the destination. */
internal fun nativeExitPhase(value: JsonObject): ExitPhase = ExpertNativeStatusEvidence.exitPhase(
    value.nativeString("phase", 64), value.nativeString("health", 64),
)

private fun JsonPrimitive.plainNativeString(maxLength: Int): String? =
    takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() && it.length <= maxLength && it.none(Char::isISOControl) }

private fun JsonObject.nativeString(field: String, maxLength: Int = 512): String? =
    (get(field) as? JsonPrimitive)?.plainNativeString(maxLength)

private fun JsonObject.nativeLong(field: String): Long? =
    (get(field) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 }

private fun JsonObject.nativeInt(field: String): Int? =
    (get(field) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 0 }

private fun JsonObject.nativeBoolean(field: String): Boolean? =
    (get(field) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
