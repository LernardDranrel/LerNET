package app.lernet.subscription

import android.content.Context
import app.lernet.LerNetApp
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderRemoval
import app.lernet.config.net.AppTraffic
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.subscription.RefreshInProgress
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.config.subscription.SubscriptionUpdater
import app.lernet.config.subscription.SubscriptionWatch
import app.lernet.engine.ConnectionController
import app.lernet.engine.EngineCleanup
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.SettingsStore
import app.lernet.ui.home.LibrarySource
import app.lernet.ui.home.isSessionActive
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun ConnectionController.mountedProfiles(selected: String?): Set<String> {
    val live = snapshot.value
    if (!isSessionActive(live.state) && live.cleanup == EngineCleanup.NONE) return emptySet()
    return buildSet {
        (live.activeProfileId ?: selected)?.let(::add)
        boostRuntime?.activity?.value?.services?.values?.mapNotNullTo(this) { it.profileId }
    }
}

/**
 * Refreshes subscriptions by button and on their schedule (header Profile-Update-Interval or 12 h, with a random shift).
 * Requests go through the VPN when it is on: [ImportCoordinator] fetches through AppTraffic.
 * A refreshed config takes effect at the next connect; the running VPN is never restarted from here.
 */
@Singleton
class SubscriptionAutoRefresh internal constructor(
    private val coordinator: ImportCoordinator,
    private val repository: ConfigRepository,
    private val settings: SettingsStore,
    bookFile: File,
    private val writes: Mutex = Mutex(),
    private val mounted: suspend () -> Set<String> = { emptySet() },
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        coordinator: ImportCoordinator,
        repository: ConfigRepository,
        settings: SettingsStore,
        controller: ConnectionController,
    ) : this(
        coordinator, repository, settings, File(context.noBackupFilesDir, "subscriptions.json"),
        (context as LerNetApp).libraryWrites, {
            controller.mountedProfiles(settings.settings.first().activeProfileId) +
                context.expertCoordinator.activeLibrary?.mountedProfiles.orEmpty()
        }
    )

    // The address of a subscription is a secret: the book lives outside backups.
    private val book = SubscriptionBook(bookFile.toPath())
    private val updater = SubscriptionUpdater(coordinator, book)
    val approval get() = updater.approval
    val notices get() = book.notices
    private var loop: Job? = null

    @Synchronized fun start(scope: CoroutineScope, restoringAtLaunch: () -> Boolean = { false }) {
        if (loop != null) return
        loop = scope.launch(Dispatchers.IO) {
            runCatching { writes.withLock { repository.subscriptions.adoptAll() } }.onFailure {
                if (it is CancellationException) throw it
                LerNetLog.w(TAG, "subscription folder adoption failed: ${it.javaClass.simpleName}")
            }
            val restoring = runCatching { restoringAtLaunch() }.getOrDefault(true)
            SubscriptionWatch.run(restoring, {
                LerNetLog.w(TAG, "scheduled refresh failed: ${it.javaClass.simpleName}")
            }, ::refreshDue)
        }
    }

    suspend fun refreshDue(path: AppTraffic.Binding = AppTraffic.bind()) {
        val pending = writes.withLock {
            val urls = repository.subscriptions.urls()
            book.retain(urls)
            updater.due(urls)
        }
        for (url in pending) {
            if (!path.current) return
            refresh(url, scheduled = true, path = path)
        }
    }

    /** Fetch outside the shelf lock; compare membership and schedule inside it before any write. */
    suspend fun refresh(
        url: String,
        scheduled: Boolean = false,
        path: AppTraffic.Binding = AppTraffic.bind(),
    ): String = withContext(Dispatchers.IO) {
        try {
            val attempt = writes.withLock {
                val existing = repository.subscriptions.configs(url)
                if (existing.isEmpty()) return@withContext if (scheduled) "" else "Подписка уже удалена."
                updater.begin(url, existing, scheduled, path)
            } ?: return@withContext ""
            attempt.use {
                if (attempt.blocked.isNotEmpty() && mounted().any { it in attempt.blocked }) return@withContext ""
                val response = attempt.prepare {
                    writes.withLock { attempt.canCommit(repository.subscriptions.configs(url)) }
                }
                currentCoroutineContext().ensureActive()
                writes.withLock {
                    if (!attempt.canCommit(repository.subscriptions.configs(url))) return@withLock ""
                    commitRefresh(url, response, attempt.existing)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: SubscriptionChanged) {
            if (scheduled) "" else changed.message.orEmpty()
        } catch (again: RefreshInProgress) {
            again.message.orEmpty()
        } catch (_: Exception) {
            "Не удалось проверить подписку. Проверьте расписание и повторите попытку."
        }
    }

    /** Called under writes after the attempt revalidated the source and schedule. */
    private suspend fun commitRefresh(
        url: String,
        response: SubscriptionUpdater.Prepared,
        existing: List<SubscribedConfig>,
    ): String = when (response) {
        is SubscriptionUpdater.Prepared.NeedsReview -> {
            runCatching { updater.waitForReview(url, response) }
            response.message
        }
        is SubscriptionUpdater.Prepared.Failed -> {
            runCatching { updater.failedToRead(url) }
            report(false)
            response.message
        }
        is SubscriptionUpdater.Prepared.Ready -> installReady(response, existing)
    }

    private suspend fun installReady(
        response: SubscriptionUpdater.Prepared.Ready,
        existing: List<SubscribedConfig>,
    ): String {
        val url = response.url
        val blocked = response.plan.removes.intersect(mounted())
        if (blocked.isNotEmpty()) {
            runCatching { updater.deferred(url, blocked) }
            return SubscriptionInUse.DESCRIPTION
        }
        return try {
            val installation = applyRefresh(response, existing, settings.settings.first().defaultDnsPolicy)
            report(true, response.plan.adds.size)
            installation.notice ?: response.message
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: SubscriptionChanged) {
            throw changed
        } catch (_: Exception) {
            val message = "Не удалось сохранить обновление подписки."
            runCatching { updater.failedToSave(url, message) }
            report(false)
            message
        }
    }

    private fun report(success: Boolean, count: Int = 0) {
        val event = DiagnosticJournal.wire(
            DiagEvent.SUB_REFRESH,
            DiagKind.EDGE,
            "outcome" to if (success) "ok" else "fail", "code" to count.toString(),
        )
        if (success) LerNetLog.i(TAG, event) else LerNetLog.w(TAG, event)
    }

    suspend fun download(plan: ImportPlan): ImportPlan = withContext(Dispatchers.IO) {
        val url = plan.pendingAddress ?: return@withContext plan
        val (existing, origins) = writes.withLock {
            repository.subscriptions.configs(url) to book.entry(url)?.origins.orEmpty()
        }
        plan.download(coordinator, existing, origins)
    }

    class Installed(val ids: List<String>, val notice: String? = null)

    /** No second request or re-planning at confirmation. A changed baseline needs another preview. */
    suspend fun install(review: ImportPlan, policy: DnsPolicy): Installed = withContext(Dispatchers.IO) {
        val result = requireNotNull(review.ready)
        val url = requireNotNull(result.drafts.firstOrNull()?.subscriptionUrl?.takeIf(String::isNotBlank))
        writes.withLock {
            val existing = repository.subscriptions.configs(url)
            review.requireCurrent(existing)
            val plan = review.reviewedChanges
            if (plan == null) {
                val ids = repository.importDrafts(result.drafts, policy, adoptUrl = url)
                val tracked = runCatching { updater.imported(url, result, ids) }.isSuccess
                Installed(ids, if (tracked) null else TRACKING_FAILED)
            } else {
                if (plan.removes.intersect(mounted()).isNotEmpty()) throw SubscriptionInUse()
                applyRefresh(SubscriptionUpdater.Prepared.Ready(url, plan, result), existing, policy)
            }
        }
    }

    /** A settings write cannot turn a committed Room transaction into a failed import. */
    private suspend fun applyRefresh(
        ready: SubscriptionUpdater.Prepared.Ready,
        existing: List<SubscribedConfig>,
        policy: DnsPolicy,
    ): Installed {
        val added = repository.subscriptions.applyPlan(ready.url, ready.plan, policy)
        val tracked = runCatching { updater.applied(ready, added) }.isSuccess
        val removed = ready.plan.removes.toSet()
        val ids = existing.map { it.id }.filterNot(removed::contains) + added
        val selected = withContext(NonCancellable) {
            runCatching { settings.resolveRemovedProfiles(removed, ids.firstOrNull()) }.isSuccess
        }
        return Installed(
            ids,
            listOfNotNull(
                TRACKING_FAILED.takeUnless { tracked },
                "Кассеты сохранены. Выберите источник на пульте.".takeUnless { selected },
            ).joinToString(" ").ifBlank { null }
        )
    }

    /**
     * Both the console and Expert call this with the app's library mutex held. A dated confirmation
     * is rejected inside the same Room transaction that would erase the folder.
     */
    internal suspend fun removeLocked(target: FolderRemoval): Removal {
        if (!target.subscription) return Removal(false, CHANGED)
        val before = LibrarySource(settings.settings.first())
        val source = repository.readLibrary().groups.singleOrNull { it.id == target.id }?.subscriptionUrl
            ?: return Removal(false, CHANGED)
        if (target.profileIds.intersect(mounted()).isNotEmpty()) return Removal(false, ACTIVE)
        return if (repository.folders.remove(target) == null) Removal(false, CHANGED) else finishRemoval(source, before)
    }

    private suspend fun finishRemoval(source: String, before: LibrarySource): Removal {
        val cleared = runCatching { book.forget(source) }.isSuccess
        val selected = withContext(NonCancellable) {
            runCatching {
                val after = repository.readLibrary().let { before.resolve(it.profiles, it.groups) }
                if (before != after) settings.reconcileSelection(before.profile, before.folder, after.profile, after.folder)
            }.isSuccess
        }
        val notice = when {
            !cleared -> "Подписка удалена. Очистить её расписание не удалось."
            !selected -> "Подписка удалена. Выберите источник на пульте."
            else -> null
        }
        return Removal(true, notice)
    }

    class Removal(val removed: Boolean, val message: String?)

    fun entry(url: String): SubscriptionEntry? = book.entry(url)
    suspend fun schedule(url: String, hours: Int?): SubscriptionEntry = writes.withLock {
        if (url !in repository.subscriptions.urls()) throw SubscriptionChanged()
        book.schedule(url, hours)
    }

    suspend fun waitForConnection(url: String, enabled: Boolean): SubscriptionEntry = writes.withLock {
        if (url !in repository.subscriptions.urls()) throw SubscriptionChanged()
        book.waitForConnection(url, enabled)
    }

    private companion object {
        const val TAG = "LerNet.Subscription"
        const val CHANGED = "Состав папки изменился. Откройте её заново и проверьте список."
        const val ACTIVE = "Подписка используется. Сначала выберите другую кассету или отключите соединение."
        const val TRACKING_FAILED = "Кассеты сохранены. Расписание сохранить не удалось."
    }
}
