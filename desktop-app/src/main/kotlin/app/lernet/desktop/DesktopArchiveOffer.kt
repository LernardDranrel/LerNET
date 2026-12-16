package app.lernet.desktop

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.expert.ExpertUiState
import java.nio.file.Path

/** Snapshot the consent, not live connections or global settings. No credentials in toString or UI state restoration. */
internal class DesktopArchiveOffer(
    source: StoredState,
    private val groupId: String? = null,
    visible: ExpertUiState? = null,
    private val readWorkspace: (suspend () -> PolicyWorkspace)? = null,
) {
    private val library = source.archiveSource()
    private val id = visible?.selectedTemplateId
    private val choices = visible?.templateChoices
    private val saved = visible?.saved
    private val draft = visible?.draft
    val contents: ArchiveContents? = run {
        val folder = groupId?.let { key -> library.groups.firstOrNull { it.id == key } ?: return@run null }
        val groups = if (folder == null) library.groups else listOf(folder)
        val profiles = if (folder == null) library.profiles else library.profiles.filter { it.groupId == folder.id }
        val subscriptions = (groups.mapNotNull { it.subscriptionUrl } + profiles.mapNotNull { it.subscriptionUrl })
            .filter(String::isNotBlank).distinct()
        val ready = folder == null && readWorkspace != null && visible?.workspaceReady == true && visible.workspaceError == null
        val rules = if (folder == null) {
            library.rules.size
        } else {
            val owners = profiles.mapTo(hashSetOf()) { it.id }.apply { add("grp_${folder.id}") }
            library.rules.count { it.profileId in owners }
        }
        ArchiveContents(folder?.name, groups.size, profiles.size, subscriptions.size, choices?.size?.takeIf { ready }, rules)
    }

    fun matchesLibrary(current: StoredState) = current.archiveSource() == library

    private fun matchesPolicy(current: PolicyWorkspace) = groupId == null &&
        current.selectedTemplateId == id &&
        current.templateChoices == choices &&
        current.saved == saved &&
        current.draft == draft

    fun matchesWorkspace(current: StoredState, visible: ExpertUiState): Boolean =
        groupId == null &&
            readWorkspace != null &&
            visible.workspaceReady &&
            visible.workspaceError == null &&
            visible.selectedTemplateId == id &&
            visible.templateChoices == choices &&
            visible.saved == saved &&
            visible.draft == draft &&
            matchesLibrary(current)

    fun acceptsReplacement(current: StoredState, visible: ExpertUiState, stored: PolicyWorkspace) =
        matchesWorkspace(current, visible) && matchesPolicy(stored)

    suspend fun write(target: Path, options: ArchiveOptions, current: () -> StoredState) {
        check(contents?.allows(options) == true && matchesLibrary(current())) { ArchiveOptions.CHANGED }
        val bundle = DesktopTransfer.bundle(library, groupId)
        val workspace = if (options.templates) {
            val snapshot = checkNotNull(readWorkspace).invoke()
            check(matchesPolicy(snapshot)) { ArchiveOptions.CHANGED }
            snapshot
        } else {
            null
        }
        val bytes = options.encode(bundle, workspace).toByteArray(Charsets.UTF_8)
        check(matchesLibrary(current())) { ArchiveOptions.CHANGED }
        writeSelectedFile(target) { it.write(bytes) }
    }

    private fun StoredState.archiveSource() = StoredState(
        profiles, groups, rules, selectedProfileId,
        rulePositions = rulePositions, selectedFolderId = selectedFolderId
    )
}
