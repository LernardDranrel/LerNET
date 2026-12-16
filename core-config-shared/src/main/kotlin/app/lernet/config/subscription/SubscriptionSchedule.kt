package app.lernet.config.subscription

import app.lernet.config.store.replaceSyncedFile
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.ceil
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * When subscriptions are refreshed by themselves, the same on Android and Windows: every
 * `profile-update-interval` hours if the subscription names it, otherwise every [DEFAULT_HOURS] hours,
 * each time with a random shift of up to [MAX_JITTER_MS], so many devices do not ask the server at once.
 * After a failure the next try comes in [RETRY_MS] (plus the shift), not every few minutes.
 */
object SubscriptionSchedule {
    const val DEFAULT_HOURS = 12
    const val MIN_HOURS = 1
    const val MAX_HOURS = 24 * 7
    const val MAX_JITTER_MS = 30L * 60_000L
    const val RETRY_MS = 60L * 60_000L

    /** How often the platforms look whether a subscription is due. */
    const val TICK_MS = 15L * 60_000L

    /** Hours from the `profile-update-interval` header; null when absent or not a number. */
    fun headerHours(raw: String?): Int? {
        val value = raw?.trim()?.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value <= 0.0) return null
        return ceil(value).toInt().coerceIn(MIN_HOURS, MAX_HOURS)
    }

    fun intervalMs(hours: Int?): Long = (hours ?: DEFAULT_HOURS).coerceIn(MIN_HOURS, MAX_HOURS) * 3_600_000L

    fun jitter(random: Random = Random.Default): Long = random.nextLong(0, MAX_JITTER_MS + 1)

    /** When [entry] should be refreshed next. */
    fun dueAt(entry: SubscriptionEntry): Long {
        if (entry.manualOnly) return Long.MAX_VALUE
        val retry = (entry.failedSinceSuccess || entry.waitingForIdle) && entry.lastAttemptMs > 0
        val base = if (retry || entry.needsReview) entry.lastAttemptMs else maxOf(entry.lastSuccessMs, entry.scheduledSinceMs)
        val interval = if (retry) RETRY_MS else intervalMs(entry.localHours ?: entry.intervalHours)
        val offset = interval + entry.jitterMs.coerceIn(0, MAX_JITTER_MS)
        return base.coerceIn(0, Long.MAX_VALUE - offset) + offset
    }

    fun isDue(entry: SubscriptionEntry, nowMs: Long): Boolean = !entry.manualOnly && nowMs >= dueAt(entry)
}

/** A bounded receipt. No host names, links, provider messages or configuration contents. */
@Serializable
data class RefreshReceipt(
    val timeMs: Long,
    val added: Int = 0,
    val changed: Int = 0,
    val removed: Int = 0,
    val skipped: Int = 0,
    val kept: Boolean = false,
    val readFailed: Boolean = false,
    val saveFailed: Boolean = false,
    val waitingForIdle: Boolean = false,
    val needsReview: Boolean = false,
    /** Fixed reason codes only. No digests, servers, names or provider-supplied explanations. */
    val reviewCounts: Map<String, Int> = emptyMap(),
)

/**
 * What LerNET remembers about one subscription address. Kept apart from configs;
 * the address itself is secret (it carries the access key), so the file stays in app storage only.
 */
@Serializable
data class SubscriptionEntry(
    val url: String,
    val intervalHours: Int? = null,
    val lastSuccessMs: Long = 0L,
    val lastAttemptMs: Long = 0L,
    val failedSinceSuccess: Boolean = false,
    val jitterMs: Long = 0L,
    /** Last result in plain words, for the screen. */
    val lastMessage: String = "",
    /** Origin of every config this subscription wrote, by config id. */
    val origins: Map<String, SubscriptionOrigin> = emptyMap(),
    /** 0 means manual updates, null follows the provider. A restored folder has no proven fetch yet. */
    val localHours: Int? = null,
    val scheduledSinceMs: Long = 0L,
    val history: List<RefreshReceipt> = emptyList(),
    /** Local IDs only. Re-evaluate the exact conflict on a later automatic retry. */
    val blockedProfileIds: Set<String> = emptySet(),
    /** Local preference for scheduled requests only. Manual refresh remains a deliberate action. */
    val waitForLerNet: Boolean = false,
) {
    val manualOnly: Boolean get() = localHours == 0
    val waitingForIdle: Boolean get() = history.firstOrNull()?.waitingForIdle == true
    val needsReview: Boolean get() = history.firstOrNull()?.needsReview == true

    fun withReceipt(event: RefreshReceipt) = copy(
        history = listOf(event) + history.take(11),
        blockedProfileIds = if (event.waitingForIdle) blockedProfileIds else emptySet(),
    )

    override fun toString() = "SubscriptionEntry(configs=${origins.size}, history=${history.size})"
}

@Serializable
data class SubscriptionBookData(val entries: List<SubscriptionEntry> = emptyList())

enum class SubscriptionNotice { REVIEW, WAITING, FAILED, UNREADABLE }

/** A shelf only needs to know which folders require attention. No provider text in the UI notices. */
class SubscriptionNotices internal constructor(entries: List<SubscriptionEntry>?) {
    private val bySource = entries?.mapNotNull { entry ->
        val recent = entry.history.take(2)
        val repeatedFailure = recent.size == 2 && recent.all { it.readFailed || it.saveFailed }
        val issue = when {
            entry.needsReview -> SubscriptionNotice.REVIEW
            entry.waitingForIdle -> SubscriptionNotice.WAITING
            entry.failedSinceSuccess && (entry.manualOnly || repeatedFailure) -> SubscriptionNotice.FAILED
            else -> null
        }
        issue?.let { entry.url to it }
    }?.toMap()

    operator fun get(url: String?): SubscriptionNotice? = when {
        url.isNullOrBlank() -> null
        bySource == null -> SubscriptionNotice.UNREADABLE
        else -> bySource[url]
    }
}

/** All subscriptions in one small JSON file (Android: app files; Windows: the LerNET data folder). */
class SubscriptionBook(private val file: Path) {
    private val revision = MutableStateFlow(0L)

    /** One local read on opening a shelf and after durable writes, never once per folder. */
    val notices: Flow<SubscriptionNotices> = revision.map {
        try {
            SubscriptionNotices(read())
        } catch (_: IllegalStateException) {
            SubscriptionNotices(null)
        }
    }.flowOn(Dispatchers.IO)

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    @Synchronized
    fun read(): List<SubscriptionEntry> = try {
        if (Files.notExists(file)) {
            emptyList()
        } else {
            json.decodeFromString<SubscriptionBookData>(
                Files.newBufferedReader(file, Charsets.UTF_8).use { it.readText() },
            ).entries
                .also { entries ->
                    require(entries.map { it.url }.distinct().size == entries.size)
                    require(entries.all { it.localHours == null || it.localHours in 0..SubscriptionSchedule.MAX_HOURS })
                }
        }
    } catch (_: Exception) {
        // An unreadable manual-only schedule must never become an automatic one on the next tick.
        error("Не удалось прочитать расписание подписок. Автообновление приостановлено.")
    }

    @Synchronized
    fun entry(url: String): SubscriptionEntry? = read().firstOrNull { it.url == url }

    /** Schedule preferences stay on this device. Changing the schedule does not perform a fetch. */
    fun schedule(url: String, hours: Int?, nowMs: Long = System.currentTimeMillis()): SubscriptionEntry {
        require(hours == null || hours in 0..SubscriptionSchedule.MAX_HOURS)
        return update(url) { current ->
            current.copy(
                localHours = hours,
                scheduledSinceMs = if (current.lastSuccessMs == 0L && current.scheduledSinceMs == 0L) {
                    nowMs
                } else {
                    current.scheduledSinceMs
                }
            )
        }
    }

    fun waitForConnection(url: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()): SubscriptionEntry =
        update(url) { current ->
            current.copy(
                waitForLerNet = enabled,
                scheduledSinceMs = current.scheduledSinceMs.takeUnless { it == 0L && current.lastSuccessMs == 0L } ?: nowMs,
            )
        }

    @Synchronized
    fun update(url: String, change: (SubscriptionEntry) -> SubscriptionEntry): SubscriptionEntry {
        val all = read()
        val current = all.firstOrNull { it.url == url } ?: SubscriptionEntry(url)
        val next = change(current)
        require(next.url == url)
        write(all.filterNot { it.url == url } + next)
        return next
    }

    /** Forget subscriptions no config uses any more. */
    @Synchronized
    fun retain(urls: Set<String>) {
        val all = read()
        val kept = all.filter { it.url in urls }
        if (kept.size != all.size) write(kept)
    }

    /** Drop one subscription after its folder was deleted. */
    @Synchronized
    fun forget(url: String) {
        val all = read()
        val kept = all.filter { it.url != url }
        if (kept.size != all.size) write(kept)
    }

    private fun write(entries: List<SubscriptionEntry>) {
        val target = file.toAbsolutePath()
        val directory = requireNotNull(target.parent)
        Files.createDirectories(directory)
        val pending = Files.createTempFile(directory, ".subscriptions-", ".tmp")
        try {
            // Shared JVM sources must also link on Android 8 (API 26).
            FileOutputStream(pending.toFile()).use { stream ->
                stream.write(json.encodeToString(SubscriptionBookData(entries)).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            replaceSyncedFile(pending, target)
            revision.value++
        } finally {
            pending.toFile().delete()
        }
    }
}
