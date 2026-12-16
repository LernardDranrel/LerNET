package app.lernet.desktop

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.JournalRedactor
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Drain output independently of polling. A missing handshake and a broken pipe are separate failures. */
internal class ExpertControlOutput(
    private val child: Process,
    private val token: String,
    private val log: (String) -> Unit,
) {
    private val ready = CompletableFuture<Int>()
    private val redactor = JournalRedactor()

    fun start(): CompletableFuture<Int> {
        thread(name = "lernet-expert-output", isDaemon = true) {
            try {
                child.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith("LERNET_CONTROL_READY ")) {
                            acceptPort(line)
                        } else if (!append(line)) {
                            break
                        }
                    }
                }
                if (!ready.isDone) ready.completeExceptionally(IllegalStateException("Ядро завершилось до открытия управления"))
            } catch (failure: Exception) {
                runCatching { log(DiagnosticJournal.wire(DiagEvent.STDOUT_BROKEN, DiagKind.EDGE, "code" to "reader")) }
                ready.completeExceptionally(IllegalStateException("Не удалось прочитать состояние ядра", failure))
            }
        }
        return ready
    }

    private fun acceptPort(line: String) {
        val value = Json.parseToJsonElement(line.substringAfter(' ')) as JsonObject
        val port = (value["port"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        check(port != null && port in 1..65535)
        ready.complete(port)
    }

    private fun append(line: String): Boolean = try {
        log(redactor.record(line.replace(token, "***")).take(4_000))
        true
    } catch (failure: Exception) {
        if (DiagnosticJournal.writerFailureKillsProcess(failure)) {
            child.destroy()
            ready.completeExceptionally(IllegalStateException("Не удалось сохранить журнал ядра", failure))
            false
        } else {
            // The record is already off the pipe. A file error must not stall later messages.
            true
        }
    }
}
