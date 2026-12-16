package app.lernet.desktop

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.redact.JournalArchive
import app.lernet.config.redact.JournalRedactor
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.text.CoreFailureWords
import app.lernet.engine.text.UserText
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class TunnelStatus { STOPPED, STARTING, RUNNING, RECONNECTING, STOPPING, FAILED }
enum class TunnelFailure { TUN_PERMISSION, STOP_UNCONFIRMED }

data class TunnelSnapshot(
    val status: TunnelStatus = TunnelStatus.STOPPED,
    val message: String = "",
    val logs: List<String> = emptyList(),
    val reconnectAttempt: Int = 0,
    val failure: TunnelFailure? = null,
    val attemptId: Long = 0,
    val runningSinceEpochMs: Long? = null,
)

interface TunnelLifecycle {
    fun coreRunning()
    fun tunnelFailed()
}

/** Exact launch inputs stay in memory; default identity-based toString never exposes the configuration. */
internal class WindowsLaunchSnapshot(
    val executable: Path,
    val config: String,
    val quick: QuickAttempt? = null,
)

/** The Windows executable owns TUN, routes and DNS; the desktop UI never handles packets. */
class WindowsBoxProcess internal constructor(
    private val directory: Path,
    private val launchRun: (Path, Path) -> Process,
    private val checkCommand: ((Path, List<String>) -> String)?,
    private val readinessDelayMs: Long,
) : AutoCloseable {
    /** Raw core log lines for passive checks (the block detector). Never blocks the reader. */
    @Volatile var lineListener: ((String) -> Unit)? = null
    private var userStopPending = false
    constructor(directory: Path) : this(directory, { executable, configFile ->
        ProcessBuilder(executable.toString(), "run", "-c", configFile.toString())
            .directory(directory.toFile()).redirectErrorStream(true).start()
    }, null, 900)

    val policyControlCapabilities = PolicyControlCapabilities.RESTART_ONLY
    private val generation = AtomicLong()
    private val mutable = MutableStateFlow(TunnelSnapshot())
    val state: StateFlow<TunnelSnapshot> = mutable

    private class ActiveCore(val child: Process, val launch: WindowsLaunchSnapshot, val configFile: Path)

    @Volatile private var desired = false
    private val processLock = Any()
    private var activeCore: ActiveCore? = null

    @Volatile var journalMaxMb: Int = 100
        private set
    private val missedRecords = MutableStateFlow(false)
    val journalIncomplete: StateFlow<Boolean> = missedRecords

    fun setJournalLimit(megabytes: Int) {
        val next = megabytes.coerceIn(1, 500)
        journalMaxMb = next
        // Shrinking a journal can copy many megabytes. Keep that work off the UI thread.
        thread(name = "lernet-journal-limit", isDaemon = true) {
            keepJournal {
                synchronized(journalLock) {
                    if (journalMaxMb != next) return@synchronized
                    val limit = next.toLong() * 1024 * 1024 / 2
                    retainTail(directory.resolve("session.log"), limit)
                    retainTail(directory.resolve("session.log.1"), limit)
                }
            }
        }
    }

    private inline fun keepJournal(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Do not try to log the failure through the same writer.
            missedRecords.value = true
        }
    }

    /** Told when a core (re)start is up and when the tunnel gives up for good. */
    @Volatile var lifecycle: TunnelLifecycle? = null
    private val journalLock = Any()

    fun start(executable: Path, config: String) {
        start(WindowsLaunchSnapshot(executable, config))
    }

    internal fun acceptsCompiledConfig(executable: Path, config: String): Boolean = runCatching {
        Files.createDirectories(directory)
        val file = Files.createTempFile(directory, "route-check-", ".json")
        try {
            Files.writeString(file, config)
            checkConfig(executable, file)
        } finally {
            Files.deleteIfExists(file)
        }
    }.isSuccess

    private fun checkConfig(executable: Path, file: Path) {
        val checked = commandOutput(executable, "check", "-c", file.toString())
        check(!checked.contains("FATAL", ignoreCase = true)) { checked }
    }

    internal fun start(launch: WindowsLaunchSnapshot) = synchronized(processLock) {
        check(stop(waitForExit = true)) { "Предыдущее ядро ещё не завершилось. Новый туннель не запущен." }
        val ticket = generation.incrementAndGet()
        desired = true
        mutable.value = TunnelSnapshot(TunnelStatus.STARTING, "Проверяем конфигурацию", attemptId = ticket)
        thread(name = "lernet-windows-engine", isDaemon = true) { LaunchAttempt(ticket, launch).run() }
        ticket
    }

    /** Preflight owns the temporary file until startIfCurrent transfers it to the running core. */
    private inner class LaunchAttempt(private val ticket: Long, private val launch: WindowsLaunchSnapshot) {
        private val lastFatal = AtomicReference<String?>(null)
        private val current: Boolean get() = desired && generation.get() == ticket

        fun run() {
            var file: Path? = null
            var child: Process? = null
            try {
                checkVersion()
                Files.createDirectories(directory)
                // A cancelled preflight must not overwrite the next launch's configuration.
                val activeFile = Files.createTempFile(directory, "active-$ticket-", ".json")
                file = activeFile
                Files.writeString(activeFile, launch.config)
                checkConfig(launch.executable, activeFile)
                val running = startIfCurrent(activeFile) ?: return
                child = running
                monitor(running)
            } catch (error: Exception) {
                failed(error)
            } finally {
                if (child == null) file?.let(::deleteConfig) else clearProcess(child)
            }
        }

        private fun checkVersion() {
            val version = commandOutput(launch.executable, "version")
            check(version.contains(PINNED_CORE_VERSION)) {
                "Нужно ядро $PINNED_CORE_VERSION; найдено: ${version.lineSequence().firstOrNull().orEmpty()}"
            }
        }

        private fun startIfCurrent(file: Path): Process? = synchronized(processLock) {
            // Stop invalidates the ticket under the same lock used for actual process creation.
            if (!current) return@synchronized null
            mutable.update { it.copy(status = TunnelStatus.STARTING, message = "Запускаем туннель") }
            launchRun(launch.executable, file).also {
                activeCore = ActiveCore(it, launch, file)
            }
        }

        private fun monitor(running: Process) {
            val reader = thread(name = "lernet-windows-log", isDaemon = true) { readOutput(running) }
            if (current) {
                if (readinessDelayMs > 0) Thread.sleep(readinessDelayMs)
                markReady(running)
            }
            // Even when stop wins the race with startup, observe the exit before deleting our file.
            val code = running.waitFor()
            reader.join(1_000)
            exited(running, code)
        }

        private fun readOutput(running: Process) {
            running.inputStream.bufferedReader().useLines { lines ->
                val redactor = JournalRedactor()
                lines.forEach { raw ->
                    val line = redactor.record(raw)
                    if (line.contains("FATAL", ignoreCase = true)) lastFatal.set(line)
                    if (generation.get() == ticket) runCatching { lineListener?.invoke(line) }
                    val safeLine = DiagnosticLevels.safeText(line).take(8192)
                    mutable.update { if (it.attemptId == ticket) it.copy(logs = (it.logs + safeLine).takeLast(400)) else it }
                    keepJournal { appendJournal(line) }
                }
            }
        }

        private fun markReady(running: Process) = synchronized(processLock) {
            if (running.isAlive && current && activeCore?.child === running) {
                mutable.update {
                    it.copy(
                        status = TunnelStatus.RUNNING, message = "Ядро запущено",
                        runningSinceEpochMs = System.currentTimeMillis()
                    )
                }
                lifecycle?.let { listener -> runCatching { listener.coreRunning() } }
            }
        }

        private fun exited(running: Process, code: Int) = synchronized(processLock) {
            val lateStop = activeCore?.child === running && !desired && mutable.value.failure == TunnelFailure.STOP_UNCONFIRMED
            clearProcess(running)
            if (lateStop) {
                mutable.update { it.copy(status = TunnelStatus.STOPPED, message = "Отключено", failure = null) }
                admit(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "cleanup", "code" to "ok", "stage" to "late_exit")
            }
            if (!current) return@synchronized
            if (isTunPermissionFailure(lastFatal.get())) {
                permissionDenied(code)
            } else {
                unexpectedExit(running, code)
            }
            desired = false
            reportLaunchFailure(launch)
        }

        private fun permissionDenied(code: Int) {
            admit(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "code" to code.toString(), "session" to ticket.toString())
            admit(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "permission", "session" to ticket.toString())
            mutable.update {
                it.copy(
                    status = TunnelStatus.FAILED,
                    message = "Windows не дала включить VPN. Запустите LerNET от имени администратора " +
                        "или выберите режим «Прокси» в настройках.",
                    failure = TunnelFailure.TUN_PERMISSION
                )
            }
        }

        private fun unexpectedExit(running: Process, code: Int) {
            val runId = runCatching {
                val started = running.info().startInstant().orElse(null)?.toEpochMilli()
                val pid = running.pid()
                if (started == null) pid.toString() else "$pid:$started"
            }.getOrNull()
            admit(
                DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "code" to code.toString(),
                "run" to runId, "session" to ticket.toString(),
            )
            // Plain words as on the phone; the raw core line and exit code stay in the technical journal.
            val reason = lastFatal.get()?.let { " · " + CoreFailureWords.title(it) }.orEmpty()
            logDiagnostic(
                "core exited (code $code)" + lastFatal.get()?.let { ": " + SecretRedactor.redact(it).take(180) }.orEmpty()
            )
            mutable.update {
                it.copy(status = TunnelStatus.FAILED, message = "Ядро завершило работу$reason")
            }
        }

        private fun failed(error: Exception) = synchronized(processLock) {
            if (generation.get() != ticket) return@synchronized
            desired = false
            logDiagnostic("Ошибка запуска ядра: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            admit(
                DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "failed", "stage" to "core",
                "session" to ticket.toString(), "code" to error.javaClass.simpleName
            )
            mutable.update {
                it.copy(
                    status = TunnelStatus.FAILED,
                    message = UserText.of(error, "VPN не запустился. Подробности — в журнале.")
                )
            }
            reportLaunchFailure(launch)
        }
    }

    private fun reportLaunchFailure(launch: WindowsLaunchSnapshot) {
        launch.quick?.refuse(mutable.value.message)
        lifecycle?.let { listener -> runCatching { listener.tunnelFailed() } }
    }

    /** UI switch, before the process is destroyed. Close and failures do not use this. */
    fun noteUserStop() = synchronized(processLock) {
        userStopPending = true
        admit(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "user_stop", "stage" to "ui")
    }

    /** False means shutdown is still pending or could not be confirmed; callers must not acquire another TUN. */
    fun stop(waitForExit: Boolean = false): Boolean = synchronized(processLock) {
        desired = false
        val ticket = generation.incrementAndGet()
        val running = activeCore?.child
        if (running != null) {
            mutable.update { it.copy(status = TunnelStatus.STOPPING, message = "Отключаем…", failure = null, reconnectAttempt = 0) }
            runCatching { running.destroy() }.onFailure { logDiagnostic("Остановка ядра: ${it.message}") }
            val finish = {
                runCatching {
                    if (!running.waitFor(2, TimeUnit.SECONDS)) {
                        running.destroyForcibly()
                        running.waitFor(1, TimeUnit.SECONDS)
                    }
                }.onFailure { logDiagnostic("Проверка остановки ядра: ${it.message}") }
                synchronized(processLock) {
                    val stopped = !running.isAlive
                    if (stopped) clearProcess(running)
                    if (generation.get() == ticket) {
                        if (userStopPending) noteCleanup(stopped)
                        mutable.update {
                            it.copy(
                                status = if (stopped) TunnelStatus.STOPPED else TunnelStatus.FAILED,
                                failure = if (stopped) null else TunnelFailure.STOP_UNCONFIRMED,
                                message = if (stopped) "Отключено" else "Не удалось подтвердить, что VPN остановлен", reconnectAttempt = 0
                            )
                        }
                    }
                    stopped
                }
            }
            if (waitForExit) {
                return@synchronized finish()
            } else {
                thread(name = "lernet-windows-stop", isDaemon = true) { finish() }
                return@synchronized false
            }
        }
        mutable.update { it.copy(status = TunnelStatus.STOPPED, message = "Отключено", failure = null, reconnectAttempt = 0) }
        if (userStopPending) noteCleanup(true)
        true
    }

    private fun noteCleanup(stopped: Boolean) {
        userStopPending = false
        admit(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "cleanup", "code" to if (stopped) "ok" else "fail", "stage" to "ui")
    }

    internal fun captureRunningLaunch(): WindowsLaunchSnapshot? = synchronized(processLock) {
        activeCore?.takeIf { desired && mutable.value.status == TunnelStatus.RUNNING && it.child.isAlive }?.launch
    }

    internal fun hasOwnedProcess(): Boolean = synchronized(processLock) { activeCore?.child?.isAlive == true }

    /** Both the exit observer and stop can get here first. Only the owner releases the file, before publishing STOPPED. */
    private fun clearProcess(running: Process) = synchronized(processLock) {
        val owned = activeCore ?: return@synchronized
        if (owned.child === running && !running.isAlive) {
            activeCore = null
            deleteConfig(owned.configFile)
        }
    }

    private fun deleteConfig(file: Path) {
        try {
            Files.deleteIfExists(file)
        } catch (_: IOException) {
            logDiagnostic("Не удалось удалить временный файл конфигурации после работы ядра.")
        } catch (_: SecurityException) {
            logDiagnostic("Windows запретила удаление временного файла конфигурации.")
        }
    }

    override fun close() {
        stop(waitForExit = true)
    }

    private val sessionJournal = DiagnosticJournal()

    /** Keep failed preflight details alongside the regular core journal and in the diagnostics tab. */
    fun logDiagnostic(message: String, keepAddress: Boolean = false) {
        val safeMessage = SecretRedactor.redact(message).replace('\r', ' ').replace('\n', ' ').take(2048)
        val visible = if (keepAddress) safeMessage else DiagnosticLevels.safeText(safeMessage)
        val line = "${OffsetDateTime.now()} [preflight] $visible"
        mutable.update { it.copy(logs = (it.logs + line).takeLast(400)) }
        keepJournal { appendJournal(safeMessage, keepAddress) }
    }

    /**
     * «Сохранить журнал»: the previous and the current segment, oldest first, with secrets removed once more
     * (lines are already redacted on write). [header] goes on top: version and system, no personal data.
     */
    fun writeJournal(header: String, output: OutputStream, maxBytes: Long = Long.MAX_VALUE) {
        val frozen = synchronized(journalLock) {
            JournalArchive.open(listOf("session.log.1", "session.log").map { directory.resolve(it).toFile() })
        }
        frozen.use { snapshot ->
            val partial = missedRecords.value
            output.write((header.trimEnd() + "\n\n").toByteArray())
            if (partial) output.write((JournalArchive.GAPS + "\n\n").toByteArray())
            if (snapshot.writeTo(output, maxBytes) == 0L) {
                val empty = if (partial) "Нет доступных записей." else "Журнал пуст. Сохранённых записей пока нет."
                output.write((empty + "\n").toByteArray())
            }
        }
    }

    internal fun journalText(header: String, maxBytes: Long = 20L * 1024 * 1024): String =
        ByteArrayOutputStream().also { writeJournal(header, it, maxBytes) }.toString(Charsets.UTF_8)

    private fun admit(event: DiagEvent, kind: DiagKind, vararg fields: Pair<String, String?>) {
        // A locked or full journal must never prevent cleanup or a terminal state.
        keepJournal { appendJournal(DiagnosticJournal.wire(event, kind, *fields), keepAddress = false) }
    }

    private fun appendJournal(line: String, keepAddress: Boolean = false) {
        synchronized(journalLock) {
            Files.createDirectories(directory)
            val current = directory.resolve("session.log")
            val previous = directory.resolve("session.log.1")
            val limit = journalMaxMb.coerceIn(1, 500).toLong() * 1024 * 1024
            val segmentLimit = limit / 2
            val now = System.currentTimeMillis()
            val stored = when {
                line.startsWith("LERNET_DIAG ") || line.startsWith("LERNET_NETWORK ") ->
                    sessionJournal.incoming(line, now) ?: return@synchronized
                else -> sessionJournal.text(DiagnosticLevels.current, line, keepAddress, now)
            }
            val bytes = (stored.take(8192) + "\n").toByteArray(Charsets.UTF_8)
            retainTail(current, segmentLimit)
            retainTail(previous, segmentLimit)
            if (Files.exists(current) && Files.size(current) + bytes.size > segmentLimit) {
                Files.move(current, previous, StandardCopyOption.REPLACE_EXISTING)
            }
            Files.write(current, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }
    }

    private fun retainTail(path: Path, maxBytes: Long) {
        if (!Files.exists(path) || Files.size(path) <= maxBytes) return
        writeSelectedFile(path) { output ->
            Files.newInputStream(path).buffered().use { input ->
                input.skipNBytes(Files.size(path) - maxBytes - 1L)
                while (true) {
                    val byte = input.read()
                    if (byte < 0 || byte == 10) break
                }
                input.copyTo(output)
            }
        }
    }

    private fun commandOutput(executable: Path, vararg args: String): String {
        checkCommand?.let { return it(executable, args.toList()) }
        check(Files.isRegularFile(executable)) { "Не найден sing-box.exe: $executable" }
        Files.createDirectories(directory)
        val outputFile = Files.createTempFile(directory, "core-check-", ".log")
        try {
            val checked = ProcessBuilder(listOf(executable.toString()) + args)
                .directory(directory.toFile())
                .redirectErrorStream(true)
                .redirectOutput(outputFile.toFile())
                .start()
            check(checked.waitFor(15, TimeUnit.SECONDS)) {
                checked.destroyForcibly()
                "sing-box не ответил за 15 секунд"
            }
            val bytes = Files.newInputStream(outputFile).use { it.readNBytes(64_000) }
            val output = bytes.toString(Charsets.UTF_8)
            check(checked.exitValue() == 0) { output.ifBlank { "sing-box завершился с кодом " + checked.exitValue() } }
            return output
        } finally {
            Files.deleteIfExists(outputFile)
        }
    }

    companion object {
        const val PINNED_CORE_VERSION = "1.14.1-lx.8"

        internal fun isTunPermissionFailure(line: String?): Boolean = line != null &&
            line.contains("configure tun interface", ignoreCase = true) &&
            (
                line.contains("Access is denied", ignoreCase = true) ||
                    line.contains("permission denied", ignoreCase = true) ||
                    line.contains("Отказано в доступе", ignoreCase = true)
                )
    }
}
