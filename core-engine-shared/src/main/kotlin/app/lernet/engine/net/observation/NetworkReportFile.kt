package app.lernet.engine.net.observation

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/** A report is passive evidence only. No configuration import, DNS, navigation or URI handling here. */
@OptIn(ExperimentalSerializationApi::class)
object NetworkReportFile {
    private val format = Json {
        prettyPrint = true
        encodeDefaults = true
    }
    private val compact = Json(format) { prettyPrint = false }
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_DEPTH = 20

    enum class Problem(val hint: String) {
        SIZE("Отчёт слишком велик. Для просмотра откройте файл до 16 МБ с меньшим числом записей."),
        FORMAT("Не удалось прочитать отчёт сети LerNET. Выберите JSON, сохранённый из раздела «Анализ сети»."),
        VERSION("Эта версия файла пока не поддерживается. Откройте отчёт в той версии LerNET, которая его сохранила."),
        READ("Файл недоступен. Проверьте доступ и выберите его снова.");

        val exportHint: String get() = when (this) {
            SIZE -> "Отчёт не помещается в лимит для чтения. Уберите из файла первый снимок или сведения о соединениях и сохраните снова."
            else -> "Не удалось подготовить отчёт для повторного чтения. Проверьте состав и обновите снимок."
        }
    }

    class Invalid(val problem: Problem) : Exception(problem.hint)

    class Prepared internal constructor(private val data: ByteArrayOutputStream) {
        val size: Int get() = data.size()
        fun writeTo(destination: OutputStream) = data.writeTo(destination)
    }

    /** Finish validation before opening a user-selected file for replacement, including Android SAF. */
    fun prepare(report: NetworkSnapshot): Prepared {
        try {
            validatePair(report)
        } catch (problem: Invalid) {
            throw problem
        } catch (_: IllegalArgumentException) {
            throw Invalid(Problem.FORMAT)
        }
        fun encode(layout: Json): Prepared {
            val sink = CheckedBuffer()
            layout.encodeToStream(report, sink)
            return Prepared(sink)
        }
        return try {
            encode(format)
        } catch (problem: Invalid) {
            if (problem.problem != Problem.SIZE) throw problem
            // Indentation can be much larger than the evidence in a long table.
            encode(compact)
        }
    }

    fun write(report: NetworkSnapshot, destination: OutputStream) = prepare(report).writeTo(destination)

    fun read(input: InputStream): NetworkSnapshot {
        try {
            val stream = input.buffered()
            stream.mark(3)
            if (stream.read() != 0xef || stream.read() != 0xbb || stream.read() != 0xbf) stream.reset()
            val guarded = Bounded(stream)
            val snapshot = format.decodeFromStream<NetworkSnapshot>(guarded)
            // Check the whole document, including a possible second object or oversized tail.
            while (true) {
                val next = guarded.read()
                if (next < 0) break
                require(next == 32 || next in 9..13)
            }
            validatePair(snapshot)
            return snapshot
        } catch (problem: Invalid) {
            throw problem
        } catch (_: IOException) {
            throw Invalid(Problem.READ)
        } catch (_: Exception) {
            // Decoding exceptions may embed a line from the file. Do not copy its contents to UI or logs.
            throw Invalid(Problem.FORMAT)
        }
    }

    fun family(snapshot: NetworkSnapshot): String = snapshot.platform.substringBefore(' ')

    /** Separate traces are attached to a passive snapshot for export but are never system table changes. */
    fun forComparison(snapshot: NetworkSnapshot) = snapshot.copy(
        sources = snapshot.sources.filterNot { it.id == "trace-events" },
        baseline = null, changes = emptyList(), diagnosticLog = emptyList(), diagnosticLogCapturedAt = null,
    )

    private fun validatePair(snapshot: NetworkSnapshot) {
        validate(snapshot)
        snapshot.baseline?.let { baseline ->
            validate(baseline)
            require(baseline.baseline == null && family(baseline) == family(snapshot))
        }
    }

    private fun validate(s: NetworkSnapshot) {
        if (s.schemaVersion != 1) throw Invalid(Problem.VERSION)
        require(family(s) in setOf("Android", "Windows") && s.platform.length <= 120)
        require(s.startedAt >= 0 && s.finishedAt >= 0 && s.id.length in 1..256)
        if (s.sources.size > 256 ||
            s.sources.sumOf { it.rows.size } > 50_000 ||
            s.findings.size > 2_000 ||
            s.diagnosticLog.size > 4_000
        ) {
            throw Invalid(Problem.SIZE)
        }
        validateSources(s.sources)
        require(s.sources.isNotEmpty() || s.findings.isNotEmpty() || s.diagnosticLog.isNotEmpty())
    }

    private fun validateSources(sources: List<ObservationSource>) {
        val seen = hashSetOf<String>()
        for (source in sources) {
            require(source.id.length in 1..128 && seen.add(source.id) && source.title.length <= 512)
            require(source.rows.all { it.fields.size <= 256 && it.title.length <= 16_384 })
            // Empty Windows event channels still carry one metadata row per channel.
            require(
                source.state != SourceState.EMPTY ||
                    source.rows.isEmpty() ||
                    source.id in setOf("events", "trace-events") &&
                    source.rows.all { it.id.startsWith("channel:") }
            )
        }
    }

    private class CheckedBuffer : ByteArrayOutputStream(16 * 1024) {
        private val budget = DocumentBudget()
        override fun write(b: Int) {
            budget.accept(b and 255)
            super.write(b)
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            budget.accept(buffer, offset, length)
            super.write(buffer, offset, length)
        }
    }

    private class Bounded(source: InputStream) : FilterInputStream(source) {
        private val budget = DocumentBudget()
        override fun read(): Int = super.read().also { if (it >= 0) budget.accept(it) }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) budget.accept(buffer, offset, count)
            return count
        }
    }

    /** Use exactly the same byte, structure and allocation limits when writing and reading. */
    private class DocumentBudget {
        private var size = 0
        private var depth = 0
        private var entries = 0
        private var quoted = false
        private var escaped = false

        fun accept(buffer: ByteArray, offset: Int, length: Int) {
            if (length > MAX_BYTES - size) throw Invalid(Problem.SIZE)
            for (index in offset until offset + length) accept(buffer[index].toInt() and 255)
        }
        fun accept(byte: Int) {
            if (++size > MAX_BYTES) throw Invalid(Problem.SIZE)
            if (quoted) {
                if (escaped) {
                    escaped = false
                } else if (byte == '\\'.code) {
                    escaped = true
                } else if (byte == '"'.code) {
                    quoted = false
                }
                return
            }
            when (byte) {
                '"'.code -> quoted = true
                '['.code, '{'.code -> if (++depth > MAX_DEPTH) throw Invalid(Problem.FORMAT)
                ']'.code, '}'.code -> require(--depth >= 0)
                ','.code -> if (++entries > 400_000) throw Invalid(Problem.SIZE)
            }
        }
    }
}
