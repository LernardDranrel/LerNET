package app.lernet.log

import android.content.Context
import android.os.Looper
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagFact
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.redact.JournalArchive
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.log.CrashFailureSink
import app.lernet.engine.log.CrashReport
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.CrashTrailSink
import app.lernet.engine.log.DurableFile
import app.lernet.engine.log.DurableRingFile
import app.lernet.engine.log.EngineLogWindow
import app.lernet.engine.log.JournalCeiling
import app.lernet.engine.log.LastCrumbPolicy
import app.lernet.engine.log.SessionHealth
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.redact.LogPersist
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.NoSuchFileException
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionHandler
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppLogStore(
    private val dir: File,
    private val filesDir: File = dir.parentFile ?: dir,
    private val appContext: Context? = null,
) {
    private val sessionFile: File get() = File(dir, SESSION_NAME)
    private val crashFile: File get() = File(dir, CRASH_NAME)
    private val pendingFile: File get() = File(dir, PENDING_NAME)
    private val crumbFile: File get() = File(dir, CRUMB_NAME)
    private val ringFile: File get() = File(dir, RING_NAME)
    private val stateFile: File get() = File(dir, STATE_NAME)
    private val seenFile: File get() = File(dir, SEEN_NAME)
    val crashLastFile: File get() = File(filesDir, CRASH_LAST_NAME)
    private var ringCeilingBytes: Int = JournalCeiling.bytes(JournalCeiling.DEFAULT_MB)
    private val ring = DurableRingFile(ringFile, ringCeilingBytes)
    private val engineWindow = EngineLogWindow()
    private val persistLines = AtomicInteger()
    private val lost = MutableStateFlow(false)

    /** Sticky for this process. A later successful append cannot restore a missed diagnostic. */
    val incomplete = lost.asStateFlow()
    private val skipped = AtomicInteger()
    private val journalWriter = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(2_048),
        { runnable -> Thread(runnable, "lernet-journal").apply { isDaemon = true } },
        RejectedExecutionHandler { runnable, executor ->
            // Never recurse into execute() or fall back to writing on the UI thread when saturated.
            lost.value = true
            skipped.incrementAndGet()
            if (!executor.isShutdown) {
                executor.queue.poll()
                executor.queue.offer(runnable)
            }
        },
    )
    private val serviceOwners = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())

    @Volatile
    var previousUnclean: Boolean = false
        private set

    @Volatile
    var offerBanner: Boolean = false
        private set

    @Volatile
    private var freezeLastCrumb: Boolean = false

    private inline fun bestEffort(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Reporting a journal failure via LerNetLog would re-enter the same failing writer.
            lost.value = true
        }
    }

    private fun enqueue(write: () -> Unit) = bestEffort {
        journalWriter.execute {
            if (skipped.getAndSet(0) > 0) {
                bestEffort {
                    DiagnosticJournal.process.admit(
                        DiagnosticLevels.current,
                        DiagFact(DiagEvent.WRITER_FAIL, DiagKind.STATE, code = "queue"),
                        System.currentTimeMillis(),
                    )?.let { ring.append(it, sync = false) }
                }
            }
            bestEffort(write)
        }
    }

    private fun store(file: File, text: String) = bestEffort { DurableFile.write(file, text) }

    fun install() {
        bestEffort { dir.mkdirs() }
        bestEffort { filesDir.mkdirs() }
        val previous = readMarker()
        previousUnclean = SessionHealth.previousUnclean(previous)
        offerBanner = SessionHealth.shouldOffer(
            previousMarker = previous,
            pendingExists = pendingFile.exists(),
            ringBytes = ringFile.takeIf { it.exists() }?.length() ?: 0L,
            crashLastModifiedMs = crashLastFile.takeIf { it.exists() && it.length() > 0 }?.lastModified(),
            seenCrashModifiedMs = runCatching { seenFile.takeIf { it.exists() }?.let(DurableFile::read)?.toLong() }.getOrNull(),
            acknowledged = ackFile.exists(),
            exit = lastProcessExit(appContext, stateFile.lastModified()),
        )
        if (offerBanner) {
            store(pendingFile, "1")
        }
        freezeLastCrumb = offerBanner
        store(stateFile, SessionHealth.MARKER_IDLE)
        LerNetLog.persist = LogPersistToFile()
        CrashTrail.persistCrumb = CrashTrailSink { step ->
            val safe = DiagnosticLevels.safeText(step)
            enqueue { ring.append("${Instant.now()} $safe") }
            val overwrite = LastCrumbPolicy.overwriteLastFile(freezeLastCrumb, step)
            freezeLastCrumb = LastCrumbPolicy.nextFrozen(freezeLastCrumb, step)
            if (overwrite) store(crumbFile, safe)
        }
        CrashTrail.persistFailure = CrashFailureSink { site, error ->
            enqueue { writeCaughtFailure(site, error) }
        }
        enqueue { flushSession() }
        CrashTrail.mark(
            "log store ready unclean=$previousUnclean offer=$offerBanner " +
                "crashLast=${crashLastFile.exists()} ring=${ringFile.length()}",
        )
    }

    @Synchronized
    fun flushSession(): File {
        store(sessionFile, LerNetLog.buffer.snapshot())
        return sessionFile
    }

    /** The caller supplies an explicitly selected destination. No public mirror or persistent staging file. */
    internal fun writeShareBundle(output: OutputStream): JournalExport {
        val sources = JournalSources()
        val crumb = sources.text(crumbFile)
        val primary = sources.text(crashLastFile)
        val crash = primary.ifBlank { sources.text(File(dir, CRASH_LAST_NAME)) }
        val session = SecretRedactor.redact(LerNetLog.buffer.snapshot())
        val recent = SecretRedactor.redact(engineWindow.snapshot())
        val backup = primary.isBlank() && crash.isNotBlank()
        val frozen = sources.read(ringFile) { synchronized(ring) { JournalArchive.open(listOf(ringFile)) } }
        fun write(text: String) = output.write(text.toByteArray(Charsets.UTF_8))
        return frozen.use { snapshot ->
            val gaps = lost.value
            val result = when {
                sources.unavailable || backup -> JournalExport.PARTIAL
                gaps -> JournalExport.GAPS
                else -> JournalExport.SAVED
            }
            if (result == JournalExport.PARTIAL) write("Часть файлов журнала недоступна. Ниже только прочитанные данные.\n\n")
            if (gaps) write(JournalArchive.GAPS + "\n\n")
            writeCrashSummary(crash, backup, crumb, ::write)
            write("=== SESSION-RING ===\n")
            if (snapshot == null || snapshot.writeTo(output) == 0L) write("no session-ring\n")
            write("\n\n=== ENGINE-TAIL 5MIN ===\n${recent.ifBlank { "no engine tail" }}\n\n")
            write("=== SESSION ===\n$session")
            result
        }
    }

    private fun writeCrashSummary(crash: String, backup: Boolean, crumb: String, write: (String) -> Unit) {
        val body = crash.replace("\r\n", "\n").removePrefix("=== CRASH-LAST ===\n").trimEnd()
        val last = "\n=== LAST CRUMB ===\n"
        write("=== CRASH-LAST ===\n")
        if (backup) write("Резервная копия\n")
        write("${body.ifBlank { "no crash-last" }}\n\n")
        if (last !in body) {
            write("=== LAST CRUMB ===\n${crumb.ifBlank { "no crumb" }}\n\n")
        } else if (crumb.isNotBlank() && crumb.trimEnd() != body.substringAfterLast(last)) {
            write("=== CURRENT CRUMB ===\n$crumb\n\n")
        }
    }

    private fun safeThread(thread: Thread): String =
        DiagnosticLevels.safeText(thread.name.replace('\r', ' ').replace('\n', ' '))

    private fun safeStack(error: Throwable): String {
        // A message can contain newlines and fake "at ..." lines. Only keep known stack frames verbatim.
        val chain = generateSequence(error) { it.cause }.take(16).toList()
        val frames = chain.asSequence().flatMap { it.stackTrace.asSequence() }.take(2048).mapTo(hashSetOf()) { "at $it" }
        val type = error.javaClass.name
        val rendered = error.stackTraceToString()
        val summary = if (rendered.startsWith(type)) rendered.drop(type.lastIndexOf('.') + 1) else rendered
        return SecretRedactor.redact(summary).lineSequence().joinToString("\n") { line ->
            if (line.trimStart() in frames) line else DiagnosticLevels.safeText(line)
        }
    }

    private fun recordFailure(event: String, threadName: String, error: Throwable) = bestEffort {
        val type = error.javaClass.name.substringAfterLast('.')
        ring.append(DiagnosticLevels.safeText("${Instant.now()} $event thread=$threadName $type: ${error.message}"))
    }

    fun writeCrash(thread: Thread, error: Throwable, pending: Boolean = true) {
        // Commit the tiny marker first. Rendering a crash may itself run out of memory or disk.
        bestEffort { ackFile.delete() }
        if (pending) store(pendingFile, "1")
        val stack = safeStack(error)
        val threadName = safeThread(thread)
        val crumb = SecretRedactor.redact(readOrEmpty(crumbFile))
        val last = CrashReport.renderLast(
            timestamp = Instant.now().toString(),
            threadName = threadName,
            stack = stack,
            crumb = crumb,
        )
        store(crashLastFile, last)
        store(File(dir, CRASH_LAST_NAME), last)
        recordFailure("CRASH", threadName, error)
        val report = buildString {
            append(last)
            appendLine()
            append(
                CrashReport.render(
                    threadName = threadName,
                    stack = stack,
                    logs = LerNetLog.buffer.snapshot(),
                ),
            )
        }
        store(crashFile, report)
        flushSession()
    }

    fun writeCaughtFailure(site: String, error: Throwable) {
        val stack = safeStack(error)
        val threadName = safeThread(Thread.currentThread())
        recordFailure("CAUGHT $site", threadName, error)
        val report = CrashReport.render(
            threadName = threadName,
            stack = stack,
            logs = LerNetLog.buffer.snapshot(),
        )
        store(crashFile, report)
        flushSession()
    }

    fun ringBytes(): Long = if (ringFile.exists()) ringFile.length() else 0L

    fun ringCeiling(): Int = ringCeilingBytes

    fun applyJournalCap(maxBytes: Int) {
        ringCeilingBytes = maxBytes
        bestEffort { ring.applyCap(maxBytes) }
    }

    fun clearPending() {
        offerBanner = false
        bestEffort { pendingFile.delete() }
        val modified = crashLastFile.takeIf { it.exists() }?.lastModified()
        if (modified != null) {
            store(seenFile, modified.toString())
        }
        store(ackFile, "1")
    }

    /** A UI-only process is reclaimable. Track both simple and Expert service lifetimes, including replacements. */
    @Synchronized
    fun watchService(owner: Any) {
        if (serviceOwners.add(owner) && serviceOwners.size == 1) {
            bestEffort { ackFile.delete() }
            store(stateFile, SessionHealth.MARKER_RUNNING)
        }
    }

    @Synchronized
    fun serviceStopped(owner: Any) {
        if (serviceOwners.remove(owner) && serviceOwners.isEmpty()) markClean()
    }

    @Synchronized
    fun markClean() {
        if (serviceOwners.isNotEmpty()) return
        store(stateFile, SessionHealth.MARKER_CLEAN)
        bestEffort { ackFile.delete() }
        freezeLastCrumb = false
        CrashTrail.mark(LastCrumbPolicy.CLEAN_MARKER)
    }

    private val ackFile: File get() = File(dir, ACK_NAME)

    private fun readMarker(): String? =
        runCatching { stateFile.takeIf { it.exists() }?.let(DurableFile::read)?.trim() }.getOrNull()

    private fun readOrEmpty(file: File): String =
        runCatching { file.takeIf { it.exists() }?.let(DurableFile::read) }.getOrNull().orEmpty()

    private inner class LogPersistToFile : LogPersist {
        override fun onLine(line: String) {
            engineWindow.add(line)
            if (Looper.myLooper() == Looper.getMainLooper()) {
                enqueue { persistLine(line) }
            } else {
                bestEffort { persistLine(line) }
            }
        }
    }

    private fun persistLine(line: String) {
        val urgent = line.contains("dns query fail") ||
            line.contains("HARD_STOP") ||
            line.contains("dns health")
        val lineNumber = persistLines.incrementAndGet()
        ring.append("${Instant.now()} $line", sync = urgent || lineNumber % 16 == 0)
    }

    companion object {
        const val SESSION_NAME = "session.log"
        const val CRASH_NAME = "crash-report.txt"
        const val CRASH_LAST_NAME = "crash-last.txt"
        const val PENDING_NAME = "crash-pending"
        const val CRUMB_NAME = "last-crumb.txt"
        const val RING_NAME = "session-ring.log"
        const val STATE_NAME = "session-state"
        const val SEEN_NAME = "crash-last-seen"
        const val ACK_NAME = "crash-ack"
    }
}

/** Missing files are normal on first launch. A failed read must keep the previous crash available for retry. */
private class JournalSources {
    var unavailable = false
        private set

    fun text(file: File): String = SecretRedactor.redact(read(file) { DurableFile.read(file) }.orEmpty())

    fun <T> read(file: File, block: () -> T): T? = try {
        if (file.isDirectory || file.parentFile?.isFile == true) throw IOException("Недоступен файл журнала")
        block()
    } catch (_: NoSuchFileException) {
        null
    } catch (_: IOException) {
        unavailable = true
        null
    } catch (_: SecurityException) {
        unavailable = true
        null
    }
}
