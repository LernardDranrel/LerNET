package app.lernet.desktop

import app.lernet.config.redact.DiagnosticJournal
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** File rotation stays at 5_000_000 bytes and one previous file. A disk error is remembered, not thrown. */
internal fun flushExpertJournal(journal: DiagnosticJournal, root: Path, nowMs: Long) {
    journal.drain(nowMs).forEach { line -> appendExpertLine(journal, root, line) }
}

internal fun writeExpertJournal(journal: DiagnosticJournal, root: Path, message: String, nowMs: Long) {
    val line = journal.incoming(message, nowMs) ?: return
    appendExpertLine(journal, root, line)
}

private fun appendExpertLine(journal: DiagnosticJournal, root: Path, line: String) {
    try {
        val file = root.resolve("expert.log")
        if (Files.exists(file) && Files.size(file) > 5_000_000) {
            Files.move(
                file, root.resolve("expert.log.1"), StandardCopyOption.REPLACE_EXISTING,
            )
        }
        Files.writeString(
            file, line + "\n",
            StandardOpenOption.CREATE, StandardOpenOption.APPEND,
        )
    } catch (failure: Exception) {
        journal.noteDrop()
        failure.javaClass
    }
}
