package app.lernet.engine.boost

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BoostNetwork(val id: String, val label: String) {
    companion object {
        fun identify(key: String, label: String) = BoostNetwork(boostFingerprint(key), label.take(80))
    }
}

@Serializable
enum class BoostOutcome { REPLY, TIMEOUT, ERROR }

data class BoostProbe(val outcome: BoostOutcome, val delayMs: Int? = null) {
    companion object {
        fun reply(delayMs: Int) = BoostProbe(BoostOutcome.REPLY, delayMs.coerceAtLeast(1))
    }
}

@Serializable
data class BoostObservation(
    val folderId: String,
    val serviceId: String,
    val probeUrl: String,
    val profileId: String,
    val network: BoostNetwork,
    val atMs: Long,
    val outcome: BoostOutcome,
    val delayMs: Int? = null,
    val fingerprint: String = "",
    val automaticDomain: String? = null,
)

data class BoostCounts(val replies: Int, val attempts: Int, val timeouts: Int, val medianMs: Int?) {
    companion object {
        fun of(samples: List<BoostObservation>): BoostCounts {
            val replies = samples.filter { it.outcome == BoostOutcome.REPLY }
            val sorted = replies.mapNotNull { it.delayMs }.sorted()
            val median = if (sorted.isEmpty()) null else {
                val middle = sorted.size / 2
                ((sorted[(sorted.size - 1) / 2].toLong() + sorted[middle]) / 2).toInt()
            }
            return BoostCounts(replies.size, samples.size, samples.count { it.outcome == BoostOutcome.TIMEOUT }, median)
        }
    }
}

/** Local, bounded measurement history. Persistence failure never decides how traffic is routed. */
class BoostJournal(private val path: Path? = null, private val now: () -> Long = System::currentTimeMillis) {
    private val codec = Json { ignoreUnknownKeys = true }
    private var loadFailed = false
    private var storedCount = 0
    private val mutableObservations = MutableStateFlow(load())
    val observations = mutableObservations.asStateFlow()
    private val mutableStorageError = MutableStateFlow(loadFailed)
    val storageError = mutableStorageError.asStateFlow()

    @Synchronized
    fun record(sample: BoostObservation) {
        val at = now()
        if (sample.atMs !in (at - DAY_MS)..at) return
        val next = recent(mutableObservations.value + sample, at).takeLast(MAX_ENTRIES)
        mutableObservations.value = next
        val target = path ?: return
        mutableStorageError.value = runCatching {
            val directory = Files.createDirectories(target.toAbsolutePath().parent)
            if (storedCount >= next.size + COMPACT_AFTER || mutableStorageError.value ||
                (Files.exists(target) && Files.size(target) >= MAX_FILE_BYTES)) {
                val tmp = Files.createTempFile(directory, ".boost-", ".tmp")
                try {
                    Files.write(tmp, next.map { codec.encodeToString(it) }, Charsets.UTF_8)
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    storedCount = next.size
                } finally {
                    Files.deleteIfExists(tmp)
                }
            } else {
                // Start on a new line so an incomplete write cannot spoil the next sample.
                Files.write(target, ("\n" + codec.encodeToString(sample)).toByteArray(Charsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)
                storedCount++
            }
        }.isFailure
    }

    private fun load(): List<BoostObservation> {
        val target = path ?: return emptyList()
        return runCatching {
            if (!Files.exists(target)) emptyList()
            else if (Files.size(target) > MAX_FILE_BYTES) error("Boost history size")
            else {
                val samples = Files.readAllLines(target, Charsets.UTF_8).filter(String::isNotBlank).mapNotNull { line ->
                    storedCount++
                    runCatching { codec.decodeFromString<BoostObservation>(line) }
                        .getOrElse { loadFailed = true; null }
                }
                recent(samples, now()).takeLast(MAX_ENTRIES)
            }
        }.getOrElse { loadFailed = true; emptyList() }
    }

    companion object {
        const val DAY_MS = 86_400_000L
        private const val MAX_ENTRIES = 4_096
        private const val COMPACT_AFTER = 512
        private const val MAX_FILE_BYTES = 8_000_000L
        fun recent(samples: List<BoostObservation>, now: Long): List<BoostObservation> =
            samples.filter { it.atMs in (now - DAY_MS)..now }
    }
}
