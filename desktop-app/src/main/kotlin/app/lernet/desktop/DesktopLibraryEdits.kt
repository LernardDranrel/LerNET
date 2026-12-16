package app.lernet.desktop

import app.lernet.config.model.FolderRemoval
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.compile.AssembledConfig
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal fun StoredState.hasSameShelf(other: StoredState) = profiles == other.profiles && groups == other.groups

internal class DesktopLibraryEdits(
    private val shelf: DesktopShelf,
    private val mounted: DesktopMounted,
    private val assembly: DesktopAssembly,
    private val subscriptions: DesktopFeedUpdates,
) {
    private val state = shelf.state
    private val lastLibraryChange = MutableStateFlow<DesktopLibraryUndo?>(null)
    internal val undoOffer: StateFlow<DesktopLibraryUndo?> = lastLibraryChange

    fun invalidateUndo() {
        lastLibraryChange.value = null
    }

    fun rename(profileId: String, name: String) = shelf.change { saved ->
        val profile = saved.profiles.firstOrNull { it.id == profileId } ?: return@change saved
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@change saved
        saved.copy(profiles = saved.profiles.map { if (it.id == profileId) it.copy(name = name.trim()) else it })
    }

    private fun editLibrary(edit: (StoredState) -> DesktopLibraryChange?): Boolean = shelf.withSession {
        val editResult = edit(state.value.saved) ?: return false
        if (!mounted.allows(editResult.saved) || !shelf.change { editResult.saved }) return false
        lastLibraryChange.value = editResult.offer
        true
    }

    fun moveProfile(profileId: String, delta: Int) = editLibrary { DesktopLibrary.shift(it, profileId, delta) }

    fun dropProfile(
        profileId: String,
        targetProfileId: String?,
        targetGroupId: String?,
        afterTarget: Boolean,
        expected: StoredState? = null,
    ) = editLibrary { current ->
        if (expected != null && !current.hasSameShelf(expected)) return@editLibrary null
        DesktopLibrary.drop(current, profileId, targetProfileId, targetGroupId, afterTarget)
    }

    fun duplicateProfile(profileId: String) = shelf.change { DesktopLibrary.duplicate(it, profileId) }

    internal fun duplicateReviewedProfile(expected: StoredProfile): String? = synchronized(shelf) {
        if (state.value.saved.profiles.singleOrNull { it.id == expected.id } != expected) {
            shelf.showMessage("Кассета изменилась. Откройте её заново перед копированием.")
            return null
        }
        val copyId = UUID.randomUUID().toString()
        if (shelf.change { DesktopLibrary.duplicate(it, expected.id, copyId) }) copyId else null
    }

    internal fun dismissUndo(offer: DesktopLibraryUndo) {
        lastLibraryChange.compareAndSet(offer, null)
    }

    internal fun undo(offer: DesktopLibraryUndo) = shelf.withSession {
        if (!lastLibraryChange.compareAndSet(offer, null)) return@withSession
        val restored = offer.restore(state.value.saved)
        if (restored == null) {
            shelf.showMessage("Библиотека изменилась. Отменить действие уже нельзя.")
        } else if (!mounted.allows(restored) || !shelf.change { restored }) {
            lastLibraryChange.compareAndSet(null, offer)
        }
        Unit
    }

    internal fun delete(target: DesktopProfileRemoval): Boolean = editLibrary { current ->
        when {
            !target.matches(current) -> {
                shelf.showMessage("Кассета изменилась. Откройте её заново перед удалением.")
                null
            }
            target.id in mounted.profiles() -> {
                shelf.showMessage("Кассета используется. Сначала выберите другую или отключите соединение.")
                null
            }
            else -> DesktopLibrary.delete(current, target.id)
        }
    }

    /** Accept only the assembly reviewed in the editor, including mode, routes and defaults. */
    internal fun saveEditedProfile(
        expected: StoredProfile,
        candidate: StoredProfile,
        reviewed: AssembledConfig,
    ): ProfileWrite = synchronized(shelf) {
        val saved = state.value.saved
        val current = saved.profiles.singleOrNull { it.id == expected.id }
        val next = current?.editorTarget(expected, candidate) ?: return ProfileWrite.PROFILE_CHANGED
        // Preview-only proxy credentials are random. Reuse this preview's pair for the comparison only.
        val actual = runCatching {
            assembly.review(saved, next, reviewed.userProxy)
        }.getOrNull()
        if (!reviewed.isValid || actual?.isValid != true || actual.json != reviewed.json || next.groupId != candidate.groupId) {
            return ProfileWrite.PATH_CHANGED
        }
        val written = shelf.change { state -> state.copy(profiles = state.profiles.map { if (it.id == next.id) next else it }) }
        return if (written) ProfileWrite.SAVED else ProfileWrite.FAILED
    }

    private fun StoredProfile.editorTarget(expected: StoredProfile, candidate: StoredProfile): StoredProfile? {
        if (id != candidate.id || source != expected.source || subscriptionUrl != expected.subscriptionUrl) return null
        if (outbounds.none { it.id == candidate.selectedOutboundId }) return null
        if (SubscriptionFolders.owned(subscriptionUrl)) {
            return copy(selectedOutboundId = candidate.selectedOutboundId).takeIf { this == expected }
        }
        val unchanged = withEditorFields(expected) == this
        val sameExits = outbounds.size == candidate.outbounds.size &&
            outbounds.indices.all { i ->
                val row = candidate.outbounds[i]
                outbounds[i].copy(singBoxJson = row.singBoxJson) == row
            }
        return if (unchanged && sameExits) withEditorFields(candidate) else null
    }

    private fun StoredProfile.withEditorFields(other: StoredProfile) = copy(
        name = other.name, outbounds = other.outbounds, selectedOutboundId = other.selectedOutboundId,
        dnsJson = other.dnsJson, extensionsJson = other.extensionsJson, dnsPolicy = other.dnsPolicy,
        modeOverride = other.modeOverride,
    )

    fun addGroup(name: String) = shelf.change {
        it.copy(groups = it.groups + StoredGroup(UUID.randomUUID().toString(), name.trim()))
    }
    fun setGroup(profileId: String, groupId: String?) = dropProfile(profileId, null, groupId, false)

    fun reorderGroup(groupId: String, targetId: String, after: Boolean, expected: StoredState? = null) = synchronized(shelf) {
        if (expected != null && !state.value.saved.hasSameShelf(expected)) return@synchronized false
        shelf.change { saved ->
            val source = saved.groups.firstOrNull { it.id == groupId } ?: return@change saved
            val target = saved.groups.firstOrNull { it.id == targetId && it.id != groupId } ?: return@change saved
            val reordered = saved.groups.filterNot { it.id == source.id }.toMutableList()
            val index = reordered.indexOfFirst { it.id == target.id }
            reordered.add((index + if (after) 1 else 0).coerceIn(0, reordered.size), source)
            saved.copy(groups = reordered)
        }
    }

    fun setGroupSwap(groupId: String, enabled: Boolean) = shelf.change { saved ->
        saved.copy(groups = saved.groups.map { if (it.id == groupId) it.copy(autoSwap = enabled) else it })
    }

    fun renameGroup(groupId: String, name: String) = shelf.change { saved ->
        saved.copy(groups = saved.groups.map { if (it.id == groupId) it.copy(name = name.trim()) else it })
    }
    fun deleteGroup(groupId: String) {
        val saved = state.value.saved
        val group = saved.groups.singleOrNull { it.id == groupId } ?: return
        deleteGroup(DesktopLibrary.removal(saved, group))
    }

    internal fun deleteGroup(target: FolderRemoval): String? = shelf.withSession {
        val current = state.value.saved
        when {
            !DesktopLibrary.current(current, target) ->
                "Состав папки изменился. Откройте её заново и проверьте список.".also(shelf::showMessage)
            !target.subscription -> if (editLibrary { DesktopLibrary.removeFolder(it, target) }) null else state.value.message
            else -> deleteFeed(current, target)
        }
    }

    private fun deleteFeed(current: StoredState, target: FolderRemoval): String? {
        val group = current.groups.single { it.id == target.id }
        val memberIds = target.profileIds.toHashSet()
        if (mounted.profiles().any { it in memberIds } || target.id in mounted.folders()) {
            return "Подписка используется. Сначала выберите другую кассету или отключите соединение.".also(shelf::showMessage)
        }
        val removed = current.rules.filter { it.profileId in memberIds || it.profileId == "grp_${target.id}" }
            .mapTo(hashSetOf()) { it.id }
        val remaining = current.profiles.filterNot { it.id in memberIds }
        val next = current.copy(
            groups = current.groups.filterNot { it.id == target.id }, profiles = remaining,
            rules = current.rules.filterNot { it.id in removed },
            rulePositions = current.rulePositions.filterKeys { it !in removed },
            selectedProfileId = if (current.selectedProfileId in memberIds) remaining.firstOrNull()?.id else current.selectedProfileId,
        ).withValidSource()
        if (!mounted.allows(next) || !shelf.change { next }) return state.value.message
        lastLibraryChange.value = null
        group.subscriptionUrl?.let { source ->
            runCatching { subscriptions.forget(source) }.onFailure {
                shelf.showMessage("Подписка удалена. Очистить её расписание не удалось.")
            }
        }
        return null
    }
}
