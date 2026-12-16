package app.lernet.desktop

import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyDocuments
import app.lernet.engine.policy.PolicyPhysicalExit
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

internal class TestExpertOutput(
    val stdoutTail: String = "",
    val brokenStdout: Boolean = false,
    val log: (String) -> Unit = {},
)

internal class TestExpertHandover(
    val admission: () -> Boolean = { true },
    val reserve: () -> Unit = {},
    val release: () -> Unit = {},
    val permit: (ExpertNativeAck) -> Unit = {},
    val revoke: () -> Unit = {},
)

/** Fake child and loopback control server. No Windows service or network adapter is used. */
internal class ExpertControlFixture(
    private val handover: TestExpertHandover = TestExpertHandover(),
    private val output: TestExpertOutput = TestExpertOutput(),
    private val prepare: ((Path) -> Path)? = null,
    private val routeCheck: (ExpertNativeAck) -> String? = { null },
    private val physicalExits: List<PolicyPhysicalExit> = emptyList(),
    private val physical: () -> String = { "Ethernet" },
) : AutoCloseable {
    private val directory = Files.createTempDirectory("lernet-expert-fake-")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
    private val executor = Executors.newCachedThreadPool { action -> Thread(action, "expert-fake-http").apply { isDaemon = true } }
    val spawned = AtomicInteger()
    var healthUrl = "https://health.example/204"
    val probeUrls = CopyOnWriteArrayList<String>()
    val reservations = AtomicInteger()
    val releases = AtomicInteger()
    val restored = AtomicBoolean(false)
    val beforeStops = AtomicInteger()
    val permits = AtomicInteger()
    var process: Process? = null
    val requestEntered = CountDownLatch(1)
    val continueRequest = CountDownLatch(1)

    @Volatile var blockedOperation: String? = null

    @Volatile var applyMode = "normal"

    @Volatile var clearRequest: JsonObject? = null
    val exitCommands = CopyOnWriteArrayList<String>()

    @Volatile var exitResponse = """{"ok":false}"""

    @Volatile var clearResponse = """{"ok":false}"""

    @Volatile var statusFields: String? = null

    @Volatile private var running = false

    @Volatile private var revision = 0L

    @Volatile private var token = ""
    val backend: WindowsExpertBackend

    init {
        server.createContext("/lernet/v1") { exchange ->
            if (exchange.requestHeaders.getFirst("Authorization") != "Bearer $token") {
                exchange.sendResponseHeaders(401, -1)
                exchange.close()
                return@createContext
            }
            val operation = exchange.requestURI.path.substringAfterLast('/')
            val request = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }.takeIf { it.isNotBlank() }
                ?.let { Json.parseToJsonElement(it) as JsonObject }
            if (operation == blockedOperation) {
                requestEntered.countDown()
                check(continueRequest.await(20, TimeUnit.SECONDS))
                val rejected = """{"error":"old_operation_failed"}""".toByteArray()
                exchange.sendResponseHeaders(500, rejected.size.toLong())
                exchange.responseBody.use { it.write(rejected) }
                return@createContext
            }
            var status = 200
            val body = when (operation) {
                "wake", "sleep", "recover" -> {
                    check(request?.get("tag")?.jsonPrimitive?.content == "known")
                    check(request.get("expected_revision")?.jsonPrimitive?.content == revision.toString())
                    exitCommands += operation
                    exitResponse
                }
                "clear_history" -> {
                    clearRequest = request
                    clearResponse
                }
                "probe" -> {
                    probeUrls += request!!.getValue("url").jsonPrimitive.content
                    """{"ok":true,"https_latency_ms":32}"""
                }
                "capabilities" ->
                    """{"protocol_version":1,"preserves_tun":true,"hot_policy_apply":true,
                    "atomic_prepare_commit":true,"destination_redirect":true,"independent_exit_lifecycle":true,
                    "bounded_first_flow_wait":true}"""
                "start" -> {
                    running = true
                    revision = request!!["revision"]!!.jsonPrimitive.content.toLong()
                    ack()
                }
                "apply" -> when (applyMode) {
                    "reject" -> {
                        status = 422
                        """{"error":"policy_start_failed"}"""
                    }
                    "lost-response", "stopped" -> {
                        revision = request!!["revision"]!!.jsonPrimitive.content.toLong()
                        if (applyMode == "stopped") running = false
                        status = 500
                        """{"error":"response_lost"}"""
                    }
                    else -> {
                        revision = request!!["revision"]!!.jsonPrimitive.content.toLong()
                        ack()
                    }
                }
                "status" -> ack().dropLast(1) + "," +
                    (statusFields ?: "\"running\":$running,\"exits\":[],\"flows\":[],\"folders\":[]") + "}"
                else -> """{"ok":true}"""
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.executor = executor
        server.start()
        backend = WindowsExpertBackend(
            object : WindowsExpertOwner {
                override fun workspaceDirectory() = directory
                override fun admissionCurrent() = handover.admission()
                override fun reserveExpertMode() {
                    reservations.incrementAndGet()
                    handover.reserve()
                }
                override fun releaseExpertMode(restorePrevious: Boolean) {
                    restored.set(restorePrevious)
                    handover.release()
                    releases.incrementAndGet()
                }
            },
            scope, assemble = { program ->
                PolicyAssembledConfig(
                    PolicyDocuments("{}", """{"inbounds":[{"type":"tun","interface_name":"LerNET-fixture"}]}""", "{}", "{}"),
                    program, physicalExits, emptyList(), probeUrl = healthUrl,
                )
            },
            log = output.log,
            guard = WindowsIngressGuard(
                beforeStop = {
                    beforeStops.incrementAndGet()
                    handover.revoke()
                },
                permitIngress = { ack, _ ->
                    permits.incrementAndGet()
                    handover.permit(ack)
                },
            ),
            platform = WindowsExpertPlatform(
                elevated = { true },
                physicalNetwork = physical,
                prepareBinary = { prepare?.invoke(it) ?: it.resolve("lernet-core.exe") },
                verifyRoutes = routeCheck,
                prepareControlSecret = { core, value ->
                    check(core.startsWith(directory))
                    val privateDirectory = Files.createTempDirectory(directory, "fake-control-")
                    privateDirectory.resolve("control-token").also { Files.writeString(it, value) }
                },
                spawn = { args, _ ->
                    spawned.incrementAndGet()
                    assertTrue(args[args.indexOf("--owner-started-ms") + 1].toLong() > 0)
                    assertEquals("--token-file", args[args.lastIndex - 1])
                    token = Files.readString(Path.of(args.last()))
                    FakeProcess(
                        "LERNET_CONTROL_READY {\"port\":${server.address.port},\"protocol_version\":1}\n${output.stdoutTail}",
                        output.brokenStdout,
                    ).also {
                        process = it
                    }
                }
            ),
        )
    }

    suspend fun awaitWorkers() = withTimeout(5_000) {
        scope.coroutineContext.job.children.toList().joinAll()
    }

    private fun ack() = """{"instance_id":"instance","interface_id":"lernet:17:7","revision":$revision}"""

    override fun close() {
        runBlocking { backend.stop(null) }
        scope.cancel()
        server.stop(0)
        executor.shutdownNow()
        Files.walk(directory).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }
}

private class FakeProcess(ready: String, broken: Boolean = false) : Process() {
    private val alive = AtomicBoolean(true)
    private val input = if (broken) BrokenStream() else ByteArrayInputStream(ready.toByteArray())
    override fun getInputStream(): InputStream = input
    override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
    override fun waitFor(): Int {
        alive.set(false)
        return 0
    }
    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = !alive.get()
    override fun exitValue(): Int {
        check(!alive.get())
        return 0
    }
    override fun destroy() {
        alive.set(false)
    }
    override fun destroyForcibly(): Process {
        destroy()
        return this
    }
    override fun isAlive(): Boolean = alive.get()
}

private class BrokenStream : InputStream() {
    override fun read(): Int = throw IOException("stdout closed")
}
