package app.lernet.desktop

import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.parse.ImportReport
import app.lernet.config.parse.ImportResult
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.engine.text.UserText
import kotlinx.coroutines.flow.first

internal class DesktopImports(
    private val shelf: DesktopShelf,
    private val importer: ImportCoordinator,
    private val mounted: DesktopMounted,
    private val subscriptions: DesktopFeedUpdates,
) {
    private val state = shelf.state
    internal suspend fun download(plan: ImportPlan): ImportPlan {
        val url = plan.pendingAddress ?: return plan
        val (existing, origins) = synchronized(shelf) {
            DesktopSubscriptions.configs(state.value.saved, url) to subscriptions.entry(url)?.origins.orEmpty()
        }
        return plan.download(importer, existing, origins)
    }

    /** The dialog owns progress and the original draft. A failed operation must leave both editable. */
    internal fun save(plan: ImportPlan, groupId: String?, displayName: String): DesktopImportResult {
        val result = plan.ready ?: return DesktopImportResult.Refused("Сначала проверьте данные.")
        if (!shelf.readable) return DesktopImportResult.Refused("Файл конфигов повреждён. Импорт не сохранён.")
        if (plan.canName && displayName.any(Char::isISOControl)) {
            return DesktopImportResult.Refused("Уберите переносы строк и управляющие символы.")
        }
        val url = result.drafts.firstOrNull()?.subscriptionUrl?.takeIf(String::isNotBlank)
        return try {
            if (url == null) saveCassettes(result, displayName, groupId) else saveFeed(plan, result, url)
        } catch (_: SubscriptionChanged) {
            DesktopImportResult.Refused("Список изменился. Загрузите его ещё раз для просмотра.", refreshReview = true)
        } catch (error: Exception) {
            DesktopImportResult.Refused(UserText.withReason("Импорт не выполнен", error))
        }
    }

    private fun saveCassettes(result: ImportResult.Success, displayName: String, groupId: String?): DesktopImportResult {
        val named = importer.withDisplayName(result, displayName) as ImportResult.Success
        shelf.withSession {
            val saved = state.value.saved
            if (groupId != null && saved.groups.none { it.id == groupId && it.subscriptionUrl.isNullOrBlank() }) {
                return DesktopImportResult.Refused("Папка недоступна. Выберите другую папку.")
            }
            val added = named.drafts.map { draft ->
                StoredProfile.fromDraft(draft).copy(groupId = groupId, dnsPolicy = saved.defaultDnsPolicy)
            }
            val mount = saved.selectedFolderId == null && saved.profiles.none { it.id == saved.selectedProfileId }
            val next = saved.copy(
                profiles = saved.profiles + added,
                selectedProfileId = if (mount) added.first().id else saved.selectedProfileId,
                selectedFolderId = if (mount) groupId else saved.selectedFolderId,
            ).withValidSource()
            if (!mounted.allows(next) || !shelf.change { next }) return importWriteFailure()
        }
        shelf.showMessage(result.receipt())
        return DesktopImportResult.Saved
    }

    private fun saveFeed(plan: ImportPlan, result: ImportResult.Success, url: String): DesktopImportResult =
        shelf.withSession {
            val current = state.value.saved
            plan.requireCurrent(DesktopSubscriptions.configs(current, url))
            if (plan.reviewedChanges?.removes.orEmpty().intersect(mounted.profiles()).isNotEmpty()) {
                return DesktopImportResult.Refused(SubscriptionInUse.DESCRIPTION)
            }
            val installed = DesktopSubscriptions.install(
                current, result.drafts, url, emptyMap(),
                result.skipped.isNotEmpty(), plan.reviewedChanges
            )
            if (!mounted.allows(installed.state.withValidSource()) || !shelf.change { installed.state }) return importWriteFailure()
            shelf.showMessage(subscriptions.recordImport(url, result, installed))
            DesktopImportResult.Saved
        }

    private fun importWriteFailure() = DesktopImportResult.Refused(
        state.value.message.ifBlank { "Не удалось сохранить кассеты. Черновик остался на экране." }
    )
}

internal fun ImportResult.Success.receipt() = importMessage(drafts.size, unusedParts, ImportReport.skipped(skipped))

/** Import result line; unused parts of the config are named on screen, not only in the journal. */
internal fun importMessage(added: Int, unusedParts: List<String>, skipped: String? = null): String = listOfNotNull(
    "Добавлено конфигов: $added",
    unusedParts.takeIf { it.isNotEmpty() }?.let { "Эти части конфига не используются: ${it.joinToString("; ")}" },
    skipped,
).joinToString(". ")
