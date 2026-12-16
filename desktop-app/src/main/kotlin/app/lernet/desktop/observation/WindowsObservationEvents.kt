package app.lernet.desktop.observation

import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState
import app.lernet.engine.text.UserText
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Existing journals only: this reader never enables a log, auditing, or network activity. */
internal class WindowsObservationEvents(
    private val runner: ObservationCommandRunner = SystemObservationCommandRunner,
    private val systemDirectory: File = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32"),
) {
    fun read(now: Long = System.currentTimeMillis()): ObservationSource = execute(
        EVENTS_SCRIPT, now, "events", "Что заметила Windows",
        "События за последние 30 минут. Windows записывает только включённые журналы; отсутствие записи не доказывает отсутствие сбоя.",
    )

    fun readTrace(file: File, now: Long = System.currentTimeMillis()): ObservationSource {
        // The path is encoded as data, never interpolated into PowerShell syntax.
        val pathData = Base64.getEncoder().encodeToString(file.absolutePath.toByteArray(StandardCharsets.UTF_8))
        val script = "\$tracePath = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$pathData'))\n" +
            COMMON_SCRIPT + "\n" + TRACE_SCRIPT
        return execute(
            script, now, "trace-events", "События короткой записи",
            "События TCP/IP из локального ETL. Видны только поля, которые предоставил источник Windows; это не расшифровка трафика."
        )
    }

    private fun execute(script: String, now: Long, id: String, title: String, explanation: String): ObservationSource {
        val result = try {
            runner.run(
                listOf(
                    File(systemDirectory, "WindowsPowerShell/v1.0/powershell.exe").absolutePath,
                    "-NoProfile", "-NonInteractive", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(script.toByteArray(StandardCharsets.UTF_16LE))
                ),
                35_000
            )
        } catch (error: Exception) {
            return ObservationSource(
                id, title, explanation, SourceState.ERROR,
                detail = UserText.withReason("Не удалось прочитать источник", error),
                capturedAt = now, complete = false
            )
        }
        if (result.timedOut) {
            return ObservationSource(
                id, title, explanation, SourceState.TIMEOUT,
                detail = "Чтение журнала заняло больше 35 секунд.", capturedAt = now, complete = false
            )
        }
        observationOutputProblem(result)?.let {
            return ObservationSource(
                id, title, explanation, SourceState.ERROR,
                detail = it, capturedAt = now, complete = false
            )
        }
        return parse(result.output, id, title, explanation, now)
    }

    internal fun parse(
        output: String,
        id: String = "events",
        title: String = "Что заметила Windows",
        explanation: String = "Существующие события Windows",
        now: Long = System.currentTimeMillis()
    ): ObservationSource = try {
        val envelope = Json.parseToJsonElement(output.trim().removePrefix("\uFEFF")) as JsonObject
        var clipped = !requireNotNull(envelope.completeFlag())
        val received = envelope["rows"] as JsonArray
        val rows = received.take(250).map { event(it as JsonObject) { clipped = true } }
        val statuses = channels(envelope)
        val allStatusesComplete = statuses.all { it.completeFlag() == true }
        val available = statuses.count { it.string("state") in setOf("AVAILABLE", "EMPTY") }
        val missing = statuses.filter { it.string("state") !in setOf("AVAILABLE", "EMPTY") }
        require(rows.isNotEmpty() || statuses.none { it.string("state") == "AVAILABLE" })
        require(rows.isEmpty() || statuses.any { it.string("state") != "EMPTY" })
        val complete = missing.isEmpty() && !clipped && received.size < 250 && allStatusesComplete
        val status = eventState(statuses, available, rows.isEmpty())
        val detail = buildString {
            append("Прочитано журналов · $available из ${statuses.size}. Событий · ${rows.size}.")
            if (missing.isNotEmpty()) append(" Недоступны " + missing.joinToString { it.string("name") } + ".")
            if (clipped) append(" Часть полей сокращена.")
            if (received.size >= 250 || statuses.any { it.string("state") == "AVAILABLE" && it.completeFlag() != true }) {
                append(" Показана ограниченная выборка.")
            }
        }
        val channelRows = statuses.map { channel ->
            EvidenceRow(
                "channel:${channel.string("name")}", channel.string("name"),
                mapOf("Статус источника" to channel.string("state"), "Описание" to channel.string("detail"))
            )
        }
        ObservationSource(id, title, explanation, status, rows + channelRows, detail, now, complete = complete)
    } catch (error: Exception) {
        ObservationSource(
            id, title, explanation, SourceState.ERROR,
            detail = observationJsonProblem(error), capturedAt = now, complete = false
        )
    }

    private fun event(row: JsonObject, clipped: () -> Unit): EvidenceRow {
        val fields = (row["fields"] as JsonObject).mapValues { (key, field) ->
            require(key.isNotBlank() && key.length <= 256 && field is JsonPrimitive && field.isString)
            if (field.content.length > 1_024) clipped()
            field.content.take(1_024)
        }
        val recordId = row.string("id")
        val recordTitle = row.string("title")
        require(recordId.isNotBlank() && recordTitle.isNotBlank() && fields.size <= 256)
        return EvidenceRow(recordId, recordTitle, fields)
    }

    private fun channels(envelope: JsonObject): List<JsonObject> {
        val statuses = (envelope["channels"] as JsonArray).map { it as JsonObject }
        require(statuses.size in 1..64 && statuses.distinctBy { it.string("name") }.size == statuses.size)
        val states = SourceState.entries.map { it.name }.toSet()
        statuses.forEach {
            require(it.string("name").isNotBlank() && it.string("state") in states)
            requireNotNull(it.completeFlag())
        }
        return statuses
    }

    private fun eventState(statuses: List<JsonObject>, available: Int, empty: Boolean) = when {
        available > 0 -> if (empty) SourceState.EMPTY else SourceState.AVAILABLE
        statuses.all { it.string("state") == "ACCESS_DENIED" } -> SourceState.ACCESS_DENIED
        statuses.all { it.string("state") == "UNSUPPORTED" } -> SourceState.UNSUPPORTED
        statuses.all { it.string("state") == "TIMEOUT" } -> SourceState.TIMEOUT
        else -> SourceState.ERROR
    }

    private fun JsonObject.string(key: String) = requireNotNull(
        (this[key] as? JsonPrimitive)?.takeIf {
            it.isString && it.content.length <= 1_024
        }?.content
    )

    companion object {
        private fun script(name: String): String = checkNotNull(
            WindowsObservationEvents::class.java.getResourceAsStream("/observation/$name.ps1")
        ).bufferedReader(Charsets.UTF_8).use { it.readText().trim() }

        private val COMMON_SCRIPT by lazy { script("common") }
        internal val EVENTS_SCRIPT by lazy { COMMON_SCRIPT + "\n" + script("events") }
        private val TRACE_SCRIPT by lazy { script("trace") }
    }
}
