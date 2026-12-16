package app.lernet.engine.boost

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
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

/** Stable diagnostic categories only. No raw native exception or request URL in a result. */
@Serializable
enum class BoostIssue { CERTIFICATE, TLS, DNS, CONNECTION, INTERRUPTED, UNREACHABLE }

data class BoostProbe(val outcome: BoostOutcome, val delayMs: Int? = null, val issue: BoostIssue? = null) {
    companion object {
        fun reply(delayMs: Int) = BoostProbe(BoostOutcome.REPLY, delayMs.coerceAtLeast(1))

        /** The native control surface exposes the same fixed messages on both platforms. */
        fun failure(message: String): BoostProbe {
            val issue = when (message.trim().lowercase(Locale.ROOT)) {
                "i/o timeout", "context deadline exceeded", "timeout", "timed out" ->
                    return BoostProbe(BoostOutcome.TIMEOUT)
                "certificate verification failed", "tls certificate verification failed" -> BoostIssue.CERTIFICATE
                "tls handshake failed" -> BoostIssue.TLS
                "dns lookup failed" -> BoostIssue.DNS
                "dial failed", "connection refused" -> BoostIssue.CONNECTION
                "connection interrupted" -> BoostIssue.INTERRUPTED
                "network is unreachable" -> BoostIssue.UNREACHABLE
                else -> null
            }
            return BoostProbe(BoostOutcome.ERROR, issue = issue)
        }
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
    private val probeDigest: String = "",
    val issue: BoostIssue? = null,
) {
    // The full probe path can itself be a bearer capability. Only the chosen configuration
    // needs it. In this journal the origin and a one-way comparison key are enough.
    @Transient
    internal val addressKey: String = probeDigest.takeIf { it.length == 64 } ?: boostFingerprint(probeUrl)

    internal fun forHistory(): BoostObservation {
        val root = runCatching { URI(probeUrl).host }.getOrNull()?.let { "https://$it/" }.orEmpty()
        if (probeUrl == root) return this
        return copy(probeUrl = root, probeDigest = addressKey)
    }

    override fun toString() = "BoostObservation(atMs=$atMs, outcome=$outcome, delayMs=$delayMs)"
}

data class BoostCounts(val replies: Int, val attempts: Int, val timeouts: Int, val medianMs: Int?) {
    companion object {
        fun of(samples: List<BoostObservation>): BoostCounts {
            val replies = samples.filter { it.outcome == BoostOutcome.REPLY }
            val sorted = replies.mapNotNull { it.delayMs }.sorted()
            val median = if (sorted.isEmpty()) {
                null
            } else {
                val middle = sorted.size / 2
                ((sorted[(sorted.size - 1) / 2].toLong() + sorted[middle]) / 2).toInt()
            }
            return BoostCounts(replies.size, samples.size, samples.count { it.outcome == BoostOutcome.TIMEOUT }, median)
        }
    }
}

/** Local, bounded measurement history. Persistence failure never decides how traffic is routed. */
class BoostJournal private constructor(
    private val path: Path?,
    private val now: () -> Long,
    immediate: Boolean,
) {
    constructor(path: Path? = null, now: () -> Long = System::currentTimeMillis) : this(path, now, true)

    private val codec = Json { ignoreUnknownKeys = true }
    private var loadFailed = false

    // A torn final JSON line can be repaired from the other lines. A failed file read has no such baseline.
    private var unreadable = false
    private var storedCount = 0
    private val mutableObservations = MutableStateFlow<List<BoostObservation>>(emptyList())
    val observations = mutableObservations.asStateFlow()
    private val mutableStorageError = MutableStateFlow(loadFailed)
    val storageError = mutableStorageError.asStateFlow()
    private val mutableLoading = MutableStateFlow(path != null)
    val loading = mutableLoading.asStateFlow()
    private val pending = mutableSetOf<PendingMeasurement>()

    /** Only the right to write history expires. The live route still receives the actual probe result. */
    internal inner class PendingMeasurement(val folderId: String) : AutoCloseable {
        fun commit(result: BoostObservation) {
            require(result.folderId == folderId)
            synchronized(this@BoostJournal) {
                if (pending.remove(this)) record(result)
            }
        }

        override fun close() {
            synchronized(this@BoostJournal) { pending.remove(this) }
        }
    }

    @Synchronized internal fun beginMeasurement(folderId: String): PendingMeasurement =
        PendingMeasurement(folderId).also { pending.add(it) }

    init {
        if (immediate) ensureLoaded()
    }

    /** Serialize the first write / reset with loading so disk history cannot replace a newer decision. */
    @Synchronized internal fun ensureLoaded() {
        if (!mutableLoading.value) return
        mutableObservations.value = load()
        mutableStorageError.value = loadFailed
        mutableLoading.value = false
    }

    /** Until a complete read succeeds we can keep collecting, but cannot overwrite another folder's history. */
    private fun recoverRead(at: Long): Boolean {
        if (!unreadable) return true
        val recovered = load()
        if (unreadable) return false
        mutableObservations.value = recent(recovered + mutableObservations.value, at).takeLast(MAX_ENTRIES)
        // The next successful commit writes the combined history, including in-memory observations.
        return true
    }

    /** A folder may be forgotten without deleting another folder's history or changing live routes. */
    @Synchronized fun clear(folderId: String): Boolean {
        ensureLoaded()
        if (!recoverRead(now())) return false
        val kept = mutableObservations.value.filterNot { it.folderId == folderId }
        val target = path
        if (target != null) {
            if (loadFailed) return false
            if (runCatching { rewrite(target, kept) }.isFailure) return false
            mutableStorageError.value = false
        }
        pending.removeAll { it.folderId == folderId }
        mutableObservations.value = kept
        return true
    }

    private fun rewrite(target: Path, entries: List<BoostObservation>) {
        val tmp = Files.createTempFile(Files.createDirectories(target.toAbsolutePath().parent), ".boost-", ".tmp")
        try {
            Files.write(tmp, entries.map { codec.encodeToString(it) }, Charsets.UTF_8)
            BoostFiles.publish(tmp, target)
            storedCount = entries.size
            loadFailed = false
        } finally {
            BoostFiles.discard(tmp)
        }
    }

    @Synchronized
    fun record(sample: BoostObservation) {
        ensureLoaded()
        val at = now()
        if (sample.atMs !in (at - DAY_MS)..at) return
        val canWrite = recoverRead(at)
        val observation = sample.forHistory()
        val next = recent(mutableObservations.value + observation, at).takeLast(MAX_ENTRIES)
        mutableObservations.value = next
        if (!canWrite) return
        val target = path ?: return
        mutableStorageError.value = runCatching {
            Files.createDirectories(target.toAbsolutePath().parent)
            val encoded = ("\n" + codec.encodeToString(observation)).toByteArray(Charsets.UTF_8)
            if (storedCount >= next.size + COMPACT_AFTER ||
                mutableStorageError.value ||
                (Files.exists(target) && Files.size(target) + encoded.size > MAX_FILE_BYTES)
            ) {
                rewrite(target, next)
            } else {
                // Start on a new line so an incomplete write cannot spoil the next sample.
                Files.write(
                    target, encoded,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND
                )
                storedCount++
            }
        }.isFailure
    }

    private fun load(): List<BoostObservation> {
        val target = path ?: return emptyList()
        storedCount = 0
        loadFailed = false
        unreadable = false
        return runCatching {
            if (Files.notExists(target)) {
                emptyList()
            } else if (!Files.isRegularFile(target)) {
                error("Boost history unavailable")
            } else if (Files.size(target) > MAX_FILE_BYTES) {
                error("Boost history size")
            } else {
                val samples = Files.readAllLines(target, Charsets.UTF_8).filter(String::isNotBlank).mapNotNull { line ->
                    storedCount++
                    runCatching { codec.decodeFromString<BoostObservation>(line) }
                        .getOrElse {
                            loadFailed = true
                            null
                        }
                }
                val kept = recent(samples, now()).takeLast(MAX_ENTRIES).map(BoostObservation::forHistory)
                if (!loadFailed && (kept.size < storedCount || kept != samples)) {
                    runCatching { rewrite(target, kept) }.onFailure { loadFailed = true }
                }
                kept
            }
        }.getOrElse {
            unreadable = true
            loadFailed = true
            emptyList()
        }
    }

    companion object {
        /** Process startup and the UI thread never wait on the local HTTPS archive. */
        fun openAsync(
            scope: CoroutineScope,
            path: Path,
            now: () -> Long = System::currentTimeMillis,
            io: CoroutineDispatcher = Dispatchers.IO,
        ): BoostJournal = BoostJournal(path, now, false).also { journal ->
            scope.launch(io) { journal.ensureLoaded() }
        }

        const val DAY_MS = 86_400_000L
        const val MAX_ENTRIES = 4_096
        private const val COMPACT_AFTER = 512
        private const val MAX_FILE_BYTES = 8_000_000L
        fun recent(samples: List<BoostObservation>, now: Long): List<BoostObservation> =
            samples.filter { it.atMs in (now - DAY_MS)..now }
    }
}
