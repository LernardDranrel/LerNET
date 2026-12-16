package app.lernet.ui.home

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.repo.RouteOwners
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.settings.AppSettings
import app.lernet.ui.expert.ExpertExportOffer
import app.lernet.ui.expert.ExpertUiState

/** The picker can outlive an Activity. Consent remains in the ViewModel only, never in saved state. */
internal class LibraryExportOffer private constructor(
    private val groupId: String?,
    private val library: LibrarySnapshot,
    private val profile: String?,
    private val folder: String?,
    private val workspace: ExpertExportOffer?,
    val contents: ArchiveContents,
) {
    suspend fun encode(
        options: ArchiveOptions,
        repository: ConfigRepository,
        settings: AppSettings,
        readWorkspace: suspend (ExpertExportOffer, TransferBundle) -> PolicyWorkspace,
    ): String {
        check(contents.allows(options) && profile == settings.activeProfileId && folder == settings.selectedFolderId) {
            ArchiveOptions.CHANGED
        }
        val snapshot = repository.exportBundle(groupId, profile, folder, expected = library)
        val session = if (options.templates) readWorkspace(checkNotNull(workspace), snapshot) else null
        return options.encode(snapshot, session)
    }

    companion object {
        fun capture(groupId: String?, seen: HomeUiState, library: LibrarySnapshot?, visible: ExpertUiState): LibraryExportOffer? {
            if (seen.loading ||
                seen.libraryIssue != null ||
                library == null ||
                library.groups != seen.groups ||
                library.profiles != seen.profiles
            ) {
                return null
            }
            val group = if (groupId == null) null else library.groups.firstOrNull { it.id == groupId } ?: return null
            val groups = if (group == null) library.groups else listOf(group)
            val ids = group?.profileIds?.toHashSet()
            val profiles = if (ids == null) library.profiles else library.profiles.filter { it.id in ids }
            val subscriptions = (groups.mapNotNull { it.subscriptionUrl } + profiles.mapNotNull { it.subscriptionUrl })
                .filter(String::isNotBlank).distinct()
            val workspace = if (group == null &&
                visible.storageError == null &&
                visible.runtime != null &&
                visible.inventory != null
            ) {
                ExpertExportOffer(visible)
            } else {
                null
            }
            val rules = if (group == null) {
                library.rules.size
            } else {
                val owners = profiles.mapTo(hashSetOf()) { it.id }.apply { add(RouteOwners.group(group.id)) }
                library.rules.count { it.profileId in owners }
            }
            val contents = ArchiveContents(
                group?.name, groups.size, profiles.size, subscriptions.size,
                workspace?.let { visible.templates.size }, rules
            )
            return LibraryExportOffer(groupId, library, seen.settings.activeProfileId, seen.settings.selectedFolderId, workspace, contents)
        }
    }
}

/** A missing or duplicate result must never widen a selected folder to a full library export. */
internal class LibraryExportPicker {
    class Approval(val offer: LibraryExportOffer, val options: ArchiveOptions)
    private var pending: Approval? = null

    fun launch(offer: LibraryExportOffer, options: ArchiveOptions, pick: (String) -> Unit): Boolean {
        if (pending != null || !offer.contents.allows(options)) return false
        pending = Approval(offer, options)
        return try {
            pick(offer.contents.fileName(options))
            true
        } catch (_: Exception) {
            pending = null
            false
        }
    }

    fun take(): Approval? = pending.also { pending = null }
}
