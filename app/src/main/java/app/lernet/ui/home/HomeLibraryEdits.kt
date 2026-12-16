package app.lernet.ui.home

import android.content.Context
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.GroupLayout
import app.lernet.config.model.Profile
import app.lernet.config.repo.EditorConflictException
import app.lernet.config.repo.ProfileRemoval
import app.lernet.engine.ConnectionController
import app.lernet.engine.text.UserText
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.subscription.mountedProfiles
import app.lernet.ui.expert.ExpertCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LibraryUndoOffer(
    val message: String,
    internal val changingOwners: Set<String>,
    internal val restore: suspend () -> Boolean,
)

/** Owns the current undo offer. A replacement archive also retires any pending copy navigation. */
internal class HomeLibraryEdits(
    private val appContext: Context,
    private val library: HomeLibrary,
    private val controller: ConnectionController,
    private val expertCoordinator: ExpertCoordinator,
    private val subscriptions: SubscriptionAutoRefresh,
    private val state: StateFlow<HomeUiState>,
    private val notices: SendChannel<String>,
    private val scope: CoroutineScope,
) {
    private val offered = MutableStateFlow<LibraryUndoOffer?>(null)
    internal val undoOffer: StateFlow<LibraryUndoOffer?> = offered
    private val copied = MutableStateFlow<String?>(null)
    internal val copiedProfile: StateFlow<String?> = copied
    internal fun consumeCopy(id: String) = copied.compareAndSet(id, null)

    fun replaced() {
        offered.value = null
        copied.value = null
    }

    suspend fun apply(intent: HomeIntent.Library) {
        when (intent) {
            is HomeIntent.DeleteProfile -> delete(intent.target)
            is HomeIntent.DuplicateProfile -> duplicate(intent.reviewed)
            is HomeIntent.RenameProfile -> library.write {
                val name = intent.name.trim()
                if (name.isNotEmpty()) {
                    library.repository.cassettes.rename(intent.id, name)
                }
            }
            is HomeIntent.CreateGroup -> library.write {
                val name = intent.name.trim()
                if (name.isNotEmpty()) library.repository.folders.upsert(name)
            }
            is HomeIntent.RenameGroup -> if (intent.name.isNotBlank()) {
                library.write {
                    library.repository.folders.rename(intent.id, intent.name)
                }
            }
            is HomeIntent.DeleteGroup -> delete(intent.target)
            is HomeIntent.RefreshSubscription -> refresh(intent.url)
            is HomeIntent.SetGroupAutoFailover -> library.write { library.repository.folders.setAutoFailover(intent.id, intent.enabled) }
            is HomeIntent.MoveProfile -> moveProfile(intent.id, intent.groupId, intent.index)
            is HomeIntent.MoveGroup -> library.write {
                val groups = library.repository.groups.first()
                library.repository.folders.reorder(GroupLayout.moveGroup(groups, intent.id, intent.index).map { it.id })
            }
            is HomeIntent.ReorderUngrouped -> moveProfile(intent.id, null, 0, intent.beforeId)
        }
    }

    private suspend fun delete(target: ProfileRemoval) = library.write {
        if (inUse(setOf(target.id))) {
            notices.send(appContext.getString(R.string.library_cassette_active))
            return@write
        }
        val before = LibrarySource(library.settingsStore.settings.first())
        val deleted = library.repository.cassettes.deleteForUndo(target.id, target)
        if (deleted == null) {
            notices.send(appContext.getString(R.string.library_cassette_changed))
            return@write
        }
        offerUndo(appContext.getString(R.string.profile_deleted, deleted.name), before) {
            library.repository.cassettes.undoDelete(deleted)
        }
    }

    private suspend fun duplicate(expected: Profile) = library.write {
        val id = try {
            withContext(Dispatchers.IO) { library.repository.cassettes.duplicate(expected.id, expected) }
        } catch (_: EditorConflictException) {
            notices.send(appContext.getString(R.string.profile_copy_changed))
            return@write
        }
        if (id == null) {
            notices.send(appContext.getString(R.string.library_copy_failed))
        } else {
            copied.value = id
        }
    }

    private suspend fun delete(target: FolderRemoval) = library.write {
        val ids = target.profileIds.toSet()
        if (inUse(ids) || target.id in expertCoordinator.activeLibrary?.mountedFolders.orEmpty()) {
            notices.send(
                appContext.getString(
                    if (target.subscription) {
                        R.string.library_subscription_active
                    } else {
                        R.string.library_owner_active
                    }
                )
            )
            return@write
        }
        if (target.subscription) {
            val result = subscriptions.removeLocked(target)
            if (result.removed) offered.value = null
            result.message?.let { notices.send(it) }
            return@write
        }
        val before = LibrarySource(library.settingsStore.settings.first())
        val removed = library.repository.folders.remove(target)
        if (removed == null) {
            notices.send(appContext.getString(R.string.library_folder_changed))
        } else if (removed.canUndo) {
            offerUndo(appContext.getString(R.string.library_folder_deleted, removed.name), before, ids) {
                library.repository.folders.restore(removed)
            }
        }
    }

    private suspend fun refresh(url: String) {
        val result = try {
            subscriptions.refresh(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            UserText.of(failure, "Не удалось обновить подписку.")
        }
        notices.send(result)
    }

    private fun inUse(ids: Set<String>): Boolean {
        val expert = expertCoordinator.activeLibrary?.mountedProfiles.orEmpty()
        return expert.any { it in ids } || controller.mountedProfiles(state.value.settings.activeProfileId).any { it in ids }
    }

    private suspend fun moveProfile(id: String, folder: String?, index: Int, before: String? = null) = library.write {
        if (inUse(setOf(id)) && library.repository.groups.first().firstOrNull { id in it.profileIds }?.id != folder) {
            notices.send(appContext.getString(R.string.library_owner_active))
            return@write
        }
        val selection = LibrarySource(library.settingsStore.settings.first())
        val move = library.repository.cassettes.move(id, folder, index, beforeId = before) ?: return@write
        val message = when {
            move.from.folderId == move.to.folderId -> appContext.getString(R.string.library_reordered)
            folder == null -> appContext.getString(R.string.library_detached)
            else -> appContext.getString(
                R.string.library_moved,
                state.value.groups.firstOrNull { it.id == folder }?.name.orEmpty()
            )
        }
        val owners = if (move.from.folderId == move.to.folderId) emptySet() else setOf(id)
        offerUndo(message, selection, owners) { library.repository.cassettes.move(id, move.from.folderId, 0, move) != null }
    }

    private suspend fun resolved(source: LibrarySource) =
        library.repository.readLibrary().let { source.resolve(it.profiles, it.groups) }

    private suspend fun reconcile(before: LibrarySource): LibrarySource? {
        val after = resolved(before)
        return after.takeIf {
            it != before &&
                library.settingsStore.reconcileSelection(before.profile, before.folder, after.profile, after.folder)
        }
    }

    private suspend fun offerUndo(
        message: String,
        before: LibrarySource,
        changingOwners: Set<String> = emptySet(),
        restore: suspend () -> Boolean,
    ) {
        // Keep the inverse available even when a separate preferences write fails.
        var automatic: LibrarySource? = null
        copied.value = null
        offered.value = LibraryUndoOffer(message, changingOwners) {
            if (!restore()) {
                false
            } else {
                val expected = automatic
                if (expected != null && !isSessionActive(controller.snapshot.value.state)) {
                    val original = resolved(before)
                    library.settingsStore.reconcileSelection(expected.profile, expected.folder, original.profile, original.folder)
                }
                true
            }
        }
        automatic = reconcile(before)
    }

    internal fun dismissUndo(offer: LibraryUndoOffer) {
        offered.compareAndSet(offer, null)
    }

    internal fun undo(offer: LibraryUndoOffer) {
        scope.launch {
            library.write {
                if (offered.value !== offer) return@write
                if (inUse(offer.changingOwners)) {
                    notices.send(appContext.getString(R.string.library_owner_active))
                    return@write
                }
                if (!offered.compareAndSet(offer, null)) return@write
                if (!offer.restore()) notices.send(appContext.getString(R.string.library_undo_conflict))
            }
        }
    }
}
