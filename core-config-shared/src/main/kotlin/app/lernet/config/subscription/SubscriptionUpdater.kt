package app.lernet.config.subscription

import app.lernet.config.net.AppTraffic
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportReport
import app.lernet.config.parse.ImportResult
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/** Fetch, read and plan one subscription refresh; the platform applies the plan to its own storage. */
class SubscriptionUpdater(
    private val coordinator: ImportCoordinator,
    private val book: SubscriptionBook,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
) {
    val approval = SubscriptionApproval()

    sealed interface Prepared {
        class NeedsReview internal constructor(changes: List<CertificateChange>) : Prepared {
            val counts = changes.groupingBy { it.reason.name }.eachCount()
            val message get() = SubscriptionApproval.postponed(counts)
        }
        data class Ready(val url: String, val plan: RefreshPlan, val fetched: ImportResult.Success) : Prepared {
            /** One line for the screen; [skipped] mentions lines that were not added. */
            val message: String get() = plan.summary(ImportReport.skipped(fetched.skipped))
            override fun toString() = "Prepared.Ready($plan)"
        }
        data class Failed(val url: String, val message: String) : Prepared {
            override fun toString() = "Prepared.Failed"
        }
    }

    /** Subscriptions that are due now, from the addresses the configs carry. */
    fun due(urls: Set<String>): List<String> {
        val at = now()
        val known = book.read().associateBy { it.url }
        return urls.filter { url ->
            val entry = known[url] ?: return@filter false.also {
                // A subscription imported before refreshes existed: start its schedule from now, do not fetch at once.
                book.update(url) { e -> e.copy(scheduledSinceMs = at, jitterMs = SubscriptionSchedule.jitter(random)) }
            }
            SubscriptionSchedule.isDue(entry, at)
        }
    }

    private val pending = ConcurrentHashMap.newKeySet<String>()

    /**
     * Open and validate under the platform's library lock. Neither DNS nor HTTP holds that lock.
     * Even failure receipts require validation: recording an obsolete URL would recreate a secret.
     */
    inner class Attempt internal constructor(
        val url: String,
        val existing: List<SubscribedConfig>,
        private val before: SubscriptionEntry?,
        private val scheduled: Boolean,
        private val path: AppTraffic.Binding,
    ) : AutoCloseable {
        private val closed = AtomicBoolean()
        val blocked: Set<String> get() = if (scheduled) before?.blockedProfileIds.orEmpty() else emptySet()

        fun canCommit(current: List<SubscribedConfig>): Boolean {
            check(!closed.get())
            val latest = book.entry(url)
            if (scheduled && (latest != before || !eligible(latest, path))) return false
            if (existing.size != current.size ||
                existing.associateBy { it.id } != current.associateBy { it.id } ||
                latest?.origins != before?.origins
            ) {
                throw SubscriptionChanged()
            }
            return true
        }

        suspend fun prepare(stillCurrent: suspend () -> Boolean = { true }): Prepared {
            val result = fetch()
            if (result !is Prepared.Ready || result.plan.certificates.isEmpty()) return result
            if (scheduled || !stillCurrent() || !approval.ask(url, result.plan, result.fetched.skipped.size)) {
                return Prepared.NeedsReview(result.plan.certificates)
            }
            return result
        }

        private suspend fun fetch(): Prepared {
            check(!closed.get())
            val result = try {
                path.requireCurrent()
                coordinator.importSubscription(url, path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (interrupted: InterruptedException) {
                throw interrupted
            } catch (_: Exception) {
                return Prepared.Failed(url, "Не удалось получить подписку. Повторите попытку позже.")
            } catch (_: StackOverflowError) {
                return Prepared.Failed(url, "В подписке слишком много вложенных разделов.")
            }
            return when (result) {
                is ImportResult.Failure -> Prepared.Failed(
                    url,
                    "Подписку не удалось обновить. " +
                        result.errors.joinToString(". ") { it.message }
                )
                is ImportResult.Success -> Prepared.Ready(
                    url,
                    SubscriptionRefresh.plan(
                        existing, result.drafts, before?.origins.orEmpty(), result.skipped.isNotEmpty()
                    ),
                    result
                )
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) pending.remove(url)
        }
    }

    private fun eligible(entry: SubscriptionEntry?, path: AppTraffic.Binding): Boolean {
        if (entry == null || !SubscriptionSchedule.isDue(entry, now())) return false
        if (!path.current || path.route == AppTraffic.Route.Closed) return false
        return !entry.waitForLerNet || path.route is AppTraffic.Route.Through
    }

    fun begin(
        url: String,
        existing: List<SubscribedConfig>,
        scheduled: Boolean = false,
        path: AppTraffic.Binding = AppTraffic.bind(),
    ): Attempt? {
        val before = book.entry(url)
        if (scheduled && !eligible(before, path)) return null
        if (!pending.add(url)) {
            if (scheduled) return null
            throw RefreshInProgress()
        }
        return Attempt(url, existing, before, scheduled, path)
    }

    fun failedToRead(url: String) {
        val at = now()
        book.update(url) {
            it.copy(
                lastAttemptMs = at, failedSinceSuccess = true,
                lastMessage = "Не удалось получить список", jitterMs = SubscriptionSchedule.jitter(random)
            )
                .withReceipt(RefreshReceipt(at, readFailed = true))
        }
    }

    fun waitForReview(url: String, review: Prepared.NeedsReview) {
        val at = now()
        book.update(url) {
            it.copy(
                lastAttemptMs = at, failedSinceSuccess = false,
                lastMessage = review.message, jitterMs = SubscriptionSchedule.jitter(random)
            )
                .withReceipt(RefreshReceipt(at, needsReview = true, reviewCounts = review.counts))
        }
    }

    fun deferred(url: String, blocked: Set<String>) {
        require(blocked.isNotEmpty())
        val at = now()
        book.update(url) {
            it.copy(
                lastAttemptMs = at, failedSinceSuccess = false, blockedProfileIds = blocked,
                lastMessage = "Обновление отложено", jitterMs = SubscriptionSchedule.jitter(random)
            )
                .withReceipt(RefreshReceipt(at, waitingForIdle = true))
        }
    }

    /** After the platform saved [ready]; [addedIds] maps every added draft (by position in plan.adds) to its new config id. */
    fun applied(ready: Prepared.Ready, addedIds: List<String>) {
        val origins = ready.plan.origins.toMutableMap()
        ready.plan.adds.zip(addedIds).forEach { (draft, id) -> origins[id] = SubscriptionRefresh.originOf(draft) }
        val at = now()
        book.update(ready.url) {
            it.copy(
                intervalHours = ready.fetched.updateIntervalHours ?: it.intervalHours,
                lastSuccessMs = at,
                lastAttemptMs = at,
                scheduledSinceMs = 0,
                failedSinceSuccess = false,
                jitterMs = SubscriptionSchedule.jitter(random),
                lastMessage = ready.plan.summary(null),
                origins = origins,
            ).withReceipt(
                RefreshReceipt(
                    at, addedIds.size, ready.plan.changed, ready.plan.removes.size,
                    ready.fetched.skipped.size, ready.plan.removalHeld
                )
            )
        }
    }

    /** First import of a subscription: remember its interval and the origin of each new config. */
    fun imported(url: String, result: ImportResult.Success, ids: List<String>) {
        val at = now()
        book.update(url) {
            it.copy(
                intervalHours = result.updateIntervalHours ?: it.intervalHours,
                lastSuccessMs = at,
                lastAttemptMs = at,
                scheduledSinceMs = 0,
                failedSinceSuccess = false,
                jitterMs = SubscriptionSchedule.jitter(random),
                origins = result.drafts.zip(ids).associate { (draft, id) -> id to SubscriptionRefresh.originOf(draft) },
            ).withReceipt(RefreshReceipt(at, added = ids.size, skipped = result.skipped.size))
        }
    }

    fun failedToSave(url: String, message: String) {
        val at = now()
        book.update(url) {
            it.copy(lastAttemptMs = at, failedSinceSuccess = true, lastMessage = message)
                .withReceipt(RefreshReceipt(at, saveFailed = true))
        }
    }
}
