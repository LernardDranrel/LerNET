package app.lernet.desktop

import app.lernet.engine.policy.ExpertRuntimeState

/** Inspect the installed sources while DesktopShelf.withSession holds both locks. */
internal class DesktopMounted(
    private val shelf: DesktopShelf,
    private val holdingSimpleSource: () -> Boolean,
    private val simpleProfiles: () -> Set<String>,
    private val expert: () -> ExpertRuntimeState?,
) {
    fun profiles(): Set<String> = buildSet {
        addAll(expert()?.mountedProfiles.orEmpty())
        if (holdingSimpleSource()) addAll(simpleProfiles())
    }

    fun folders() = expert()?.mountedFolders.orEmpty()

    fun allows(next: StoredState): Boolean {
        val current = shelf.state.value.saved
        val selectionChanged = holdingSimpleSource() &&
            (next.selectedFolderId != current.selectedFolderId || next.selectedProfileId != current.selectedProfileId)
        val protected = profiles()
        val folders = folders()
        val changedOwner = if (protected.isEmpty()) {
            false
        } else {
            val after = next.profiles.associateBy { it.id }
            current.profiles.any { row ->
                row.id in protected && (after[row.id]?.let { it.groupId == row.groupId } != true)
            }
        }
        if (!selectionChanged &&
            !changedOwner &&
            current.groups.none { folder ->
                folder.id in folders && next.groups.none { it.id == folder.id }
            }
        ) {
            return true
        }
        shelf.showMessage("Папка задаёт правила текущего подключения. Сначала выберите другую кассету или отключитесь.")
        return false
    }
}
