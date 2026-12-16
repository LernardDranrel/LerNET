package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportResult
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.subscription.RefreshInProgress
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.config.subscription.SubscriptionUpdater
import app.lernet.config.subscription.SubscriptionWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A single subscription book serves both windows. The address never leaves private storage or the request. */
internal class DesktopFeedUpdates(
    private val shelf: DesktopShelf,
    store: DesktopStore,
    importer: ImportCoordinator,
    private val mounted: DesktopMounted,
    private val tunnel: WindowsBoxProcess,
) {
    private val state = shelf.state
    private val book by lazy {
        SubscriptionBook(store.subscriptionFile)
    }
    internal val approval get() = updater.approval
    internal val notices get() = book.notices
    internal fun entry(url: String) = book.entry(url)
    internal suspend fun schedule(url: String, hours: Int?) = synchronized(shelf) {
        if (state.value.saved.profiles.none { it.subscriptionUrl == url }) throw SubscriptionChanged()
        book.schedule(url, hours)
    }
    internal suspend fun waitForConnection(url: String, enabled: Boolean) = synchronized(shelf) {
        if (state.value.saved.profiles.none { it.subscriptionUrl == url }) throw SubscriptionChanged()
        book.waitForConnection(url, enabled)
    }
    private val updater by lazy {
        SubscriptionUpdater(importer, book)
    }
    private val requests = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var subscriptionSchedule: Job? = null
    fun forget(url: String) = book.forget(url)

    fun recordImport(url: String, result: ImportResult.Success, installed: DesktopSubscriptions.Installed): String {
        val prepared = installed.plan?.let { SubscriptionUpdater.Prepared.Ready(url, it, result) }
        val tracked = runCatching {
            if (prepared != null) {
                updater.applied(prepared, installed.addedIds)
            } else {
                updater.imported(url, result, installed.addedIds)
            }
        }.isSuccess
        if (!tracked) return "Кассеты добавлены. Расписание сохранить не удалось."
        return prepared?.message ?: result.receipt()
    }

    /** Sign-in must have a chance to restore its listener before the first scheduled request. */
    fun start(restoringAtLaunch: Boolean = false): Unit = synchronized(shelf) {
        if (subscriptionSchedule != null || !shelf.readable || !requests.isActive) return
        subscriptionSchedule = requests.launch {
            SubscriptionWatch.run(restoringAtLaunch, {
                runCatching { tunnel.logDiagnostic("Автообновление подписок приостановлено до следующей проверки") }
            }) { path ->
                val pending = synchronized(shelf) {
                    val urls = savedSubscriptionUrls()
                    book.retain(urls)
                    updater.due(urls)
                }
                for (url in pending) {
                    if (!path.current || !isActive) break
                    val message = updateSubscription(url, scheduled = true, path)
                    if (isActive && message.isNotEmpty()) shelf.showMessage(message)
                }
            }
        }
    }

    internal fun stop() = requests.cancel()

    private fun savedSubscriptionUrls() = state.value.saved.profiles
        .mapNotNullTo(mutableSetOf()) { it.subscriptionUrl?.takeIf(String::isNotBlank) }

    /** Fetching one feed does not own the connection's progress indicator. */
    fun refresh(url: String) {
        if (url.isBlank() || !requests.isActive) return
        val path = AppTraffic.bind()
        shelf.showMessage("Обновляем подписку")
        requests.launch {
            val message = updateSubscription(url, scheduled = false, path)
            if (isActive && message.isNotEmpty()) shelf.showMessage(message)
        }
    }

    /** Expert can also own the foreground request. Either window or controller closing cancels it. */
    internal suspend fun refreshNow(url: String, scheduled: Boolean = false): String {
        if (!requests.isActive) return "Библиотека недоступна."
        val path = AppTraffic.bind()
        currentCoroutineContext().ensureActive()
        val task = requests.async { updateSubscription(url, scheduled, path) }
        return try {
            task.await()
        } finally {
            task.cancel()
        }
    }

    private suspend fun updateSubscription(url: String, scheduled: Boolean, path: AppTraffic.Binding): String {
        if (!shelf.readable || !requests.isActive) return "Библиотека недоступна."
        return try {
            val attempt = synchronized(shelf) {
                val existing = DesktopSubscriptions.configs(state.value.saved, url)
                if (existing.isEmpty()) return if (scheduled) "" else "Подписка уже удалена."
                updater.begin(url, existing, scheduled, path)
            } ?: return ""
            attempt.use { refreshAttempt(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: SubscriptionChanged) {
            if (scheduled) "" else changed.message.orEmpty()
        } catch (again: RefreshInProgress) {
            again.message.orEmpty()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ""
        } catch (_: Exception) {
            "Не удалось проверить подписку. Проверьте расписание и повторите попытку."
        }
    }

    private suspend fun refreshAttempt(attempt: SubscriptionUpdater.Attempt): String {
        if (attempt.blocked.isNotEmpty() && shelf.withSession { mounted.profiles().any { it in attempt.blocked } }) return ""
        val response = attempt.prepare { shelf.withSession { attempt.current() } }
        currentCoroutineContext().ensureActive()
        return shelf.withSession {
            if (!attempt.current()) return ""
            recordResponse(attempt.url, response)
        }
    }

    private fun SubscriptionUpdater.Attempt.current() =
        requests.isActive && canCommit(DesktopSubscriptions.configs(state.value.saved, url))

    private fun recordResponse(url: String, response: SubscriptionUpdater.Prepared): String =
        when (response) {
            is SubscriptionUpdater.Prepared.NeedsReview -> {
                runCatching { updater.waitForReview(url, response) }
                response.message
            }
            is SubscriptionUpdater.Prepared.Failed -> {
                runCatching { updater.failedToRead(url) }
                reportSubscription(false)
                response.message
            }
            is SubscriptionUpdater.Prepared.Ready -> apply(response)
        }

    private fun apply(response: SubscriptionUpdater.Prepared.Ready): String {
        val url = response.url
        val current = state.value.saved
        val blocked = response.plan.removes.intersect(mounted.profiles())
        if (blocked.isNotEmpty()) {
            runCatching { updater.deferred(url, blocked) }
            return SubscriptionInUse.DESCRIPTION
        }
        val (next, added) = DesktopSubscriptions.apply(current, url, response.plan)
        if (!mounted.allows(next.withValidSource())) return state.value.message
        return if (shelf.change { next }) {
            val tracked = runCatching { updater.applied(response, added) }.isSuccess
            reportSubscription(true)
            if (tracked) response.message else "Кассеты обновлены. Расписание сохранить не удалось."
        } else {
            reportSubscription(false)
            "Подписку не удалось сохранить".also { runCatching { updater.failedToSave(url, it) } }
        }
    }

    private fun reportSubscription(ok: Boolean) {
        runCatching {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.SUB_REFRESH, DiagKind.EDGE,
                    "outcome" to if (ok) "ok" else "fail"
                )
            )
        }
    }
}
