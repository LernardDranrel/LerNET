package app.lernet.desktop

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.ProfileDns
import app.lernet.engine.text.UserText
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

data class OutboundProbeResult(
    val latencyMs: Long? = null,
    val message: String = "",
    val diagnostics: List<String> = emptyList(),
    val stage: String = "prepare",
)

/**
 * Preflight uses a temporary sing-box process with a localhost-only inbound.
 * Clash's delay endpoint sends an HTTP request via the real outbound, including
 * its TLS/Reality/XHTTP handshake. It never creates a TUN or changes OS routes.
 */
object OutboundProbe {
    private val json = Json { ignoreUnknownKeys = true }

    fun check(
        profile: StoredProfile,
        saved: StoredState,
        executable: Path,
        workDirectory: Path,
        timeoutMs: Int = 30_000
    ): OutboundProbeResult {
        val started = System.nanoTime()
        val outbound = profile.selectedOutbound ?: return OutboundProbeResult(message = "Нет выбранного сервера")
        val assembled = assemble(profile, saved, outbound)
        if (!assembled.isValid) return OutboundProbeResult(message = assembled.errors.joinToString("; ").take(180))
        val directory = runCatching {
            Files.createDirectories(workDirectory)
            Files.createTempDirectory(workDirectory, "preflight-")
        }.getOrElse { return OutboundProbeResult(message = "Нет доступа к папке данных для временной проверки") }
        val check = TemporaryCheck(assembled, saved.healthUrl, directory, timeoutMs, started)
        return check.run(executable)
    }

    private fun assemble(profile: StoredProfile, saved: StoredState, outbound: NormalizedOutbound): AssembledConfig {
        val compiled = RouteCompiler.compile(
            listOf(
                RuleNode("probe-else", null, true, 0, RuleMatch(), RouteAction.PROXY),
            )
        )
        val policy = runCatching {
            DnsPolicy.valueOf(if (profile.dnsPolicy == "SYSTEM") saved.defaultDnsPolicy else profile.dnsPolicy)
        }.getOrDefault(DnsPolicy.DEFAULT)
        return ConfigAssembler.assemble(
            outbound = outbound,
            compiledRoute = compiled,
            mode = RunMode.PROXY,
            logLevel = "debug",
            dns = ProfileDns(profile.dnsJson, policy),
            options = AssemblyOptions(
                defaults = saved.engineDefaults(strict = EngineDefaults().strictRoute),
                platform = EnginePlatform.WINDOWS,
            ),
        )
    }

    private enum class Stage(val code: String, val label: String) {
        PREPARE("prepare", "подготовка конфигурации"),
        CORE("core", "запуск временного ядра"),
        HTTP("http", "HTTP-проверка через локальный delay API ядра"),
    }

    private class TemporaryCheck(
        private val assembled: AssembledConfig,
        private val healthUrl: String,
        private val directory: Path,
        private val timeoutMs: Int,
        private val started: Long,
    ) {
        private val configFile = directory.resolve("probe.json")
        private val logFile = directory.resolve("probe.log")
        private var stage = Stage.PREPARE
        private var inboundPort = 0

        fun run(executable: Path): OutboundProbeResult {
            var process: Process? = null
            return try {
                val api = LocalCoreApi()
                inboundPort = ServerSocket(0).use { it.localPort }
                val probeConfig = localInbound(assembled.json, inboundPort)
                val config = api.inject(bindProbeUnderlay(probeConfig, WindowsPhysicalNetwork.select().name))
                Files.writeString(configFile, config)
                stage = Stage.CORE
                val running = ProcessBuilder(executable.toAbsolutePath().toString(), "run", "-c", configFile.toString())
                    .directory(directory.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(logFile.toFile())
                    .start()
                process = running
                awaitReady(running, api.port, timeoutMs.coerceAtMost(5_000))
                stage = Stage.HTTP
                measure(api)
            } catch (error: Exception) {
                failure(error)
            } finally {
                process?.let(::stop)
                deleteWhenReleased(configFile)
                deleteWhenReleased(logFile)
                deleteWhenReleased(directory)
            }
        }

        private fun measure(api: LocalCoreApi): OutboundProbeResult {
            val remaining = (timeoutMs - elapsedMs()).toInt()
            check(remaining > 0) { "Бюджет проверки исчерпан при запуске ядра" }
            return try {
                val latency = api.delay(assembled.proxyTag, healthUrl, remaining)
                OutboundProbeResult(latencyMs = latency, message = "HTTP через выбранный узел", stage = stage.code)
            } catch (error: Exception) {
                failure(error, delayFailed = true)
            }
        }

        private fun elapsedMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        private fun failure(error: Exception, delayFailed: Boolean = false): OutboundProbeResult {
            val message = when (error) {
                is InterruptedException -> "Проверка прервана"
                is FileSystemException -> "Нет доступа к файлам временной проверки"
                else -> UserText.of(error, "Узел не ответил через VPN")
            }
            val elapsed = elapsedMs()
            val httpDetail = if (delayFailed && error !is InterruptedException && !Thread.currentThread().isInterrupted) {
                ProbeDiagnostics.httpDetail(
                    healthUrl, inboundPort, (timeoutMs - elapsed).toInt(),
                    assembled.userProxy?.let { LocalProxyAccess(inboundPort, it.username, it.password) }
                )
            } else {
                ""
            }
            val coreLines = runCatching { Files.readAllLines(logFile).filter(String::isNotBlank).takeLast(40) }
                .getOrDefault(emptyList())
                .map(ProbeDiagnostics::clean)
            return OutboundProbeResult(
                message = ProbeDiagnostics.clean(message),
                diagnostics = listOf(
                    "Этап: ${stage.label}; до отказа $elapsed мс; общий лимит $timeoutMs мс",
                    "Локальный API ядра сообщает результат проверки; его HTTP-код не является доказанным ответом проверяемого сайта.",
                    "Причина: ${ProbeDiagnostics.cause(error)}", httpDetail
                ).filter(String::isNotBlank) + coreLines,
                stage = stage.code,
            )
        }

        private fun stop(running: Process) {
            running.destroy()
            if (runCatching { running.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false).not()) {
                running.destroyForcibly()
                runCatching { running.waitFor(2, TimeUnit.SECONDS) }
            }
        }
    }

    private fun localInbound(raw: String, port: Int): String {
        val root = json.parseToJsonElement(raw).jsonObject
        val inbound = (root["inbounds"] as JsonArray).first().jsonObject
        val local = JsonObject(inbound.toMutableMap().apply { put("listen_port", JsonPrimitive(port)) })
        val route = (root["route"] as JsonObject).toMutableMap().apply {
            // Disable detection before explicitly binding only outbound sockets.
            // The local listener remains on loopback; probes must escape our TUN.
            put("auto_detect_interface", JsonPrimitive(false))
        }
        return JsonObject(
            root.toMutableMap().apply {
                put("inbounds", JsonArray(listOf(local)))
                put("route", JsonObject(route))
            }
        ).toString()
    }

    private fun awaitReady(process: Process, port: Int, timeoutMs: Int) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.toLong())
        while (System.nanoTime() < deadline) {
            if (!process.isAlive) error("Временное ядро завершилось до проверки")
            val open = runCatching {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) }
            }.isSuccess
            if (open) return
            Thread.sleep(100)
        }
        error("Ядро не открыло порт проверки")
    }

    internal fun bindProbeUnderlay(config: String, interfaceName: String): String {
        val root = json.parseToJsonElement(config).jsonObject
        val route = (root["route"] as? JsonObject).orEmpty()
        return JsonObject(
            root + (
                "route" to JsonObject(
                    route + mapOf(
                        "default_interface" to JsonPrimitive(interfaceName),
                        "auto_detect_interface" to JsonPrimitive(false),
                    )
                )
                )
        ).toString()
    }

    private fun deleteWhenReleased(path: Path) {
        repeat(15) {
            if (runCatching { Files.deleteIfExists(path) }.isSuccess) return
            runCatching { Thread.sleep(100) }
        }
    }
}
