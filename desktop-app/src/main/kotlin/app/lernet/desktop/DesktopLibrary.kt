package app.lernet.desktop

import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryLayout
import app.lernet.config.model.LibraryMove
import app.lernet.config.model.LibraryPlacement
import app.lernet.config.model.LibraryPosition
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.TransferCodec
import java.util.UUID

/** An offer belongs to a single committed edit. Its inverse is evaluated against the current shelf. */
internal class DesktopLibraryUndo(val message: String, val restore: (StoredState) -> StoredState?)
internal class DesktopLibraryChange(val saved: StoredState, val offer: DesktopLibraryUndo)

/** Bind a destructive action to the reviewed cassette, its owner and its own rules, including placement. */
internal class DesktopProfileRemoval(private val row: StoredProfile, saved: StoredState) {
    val id get() = row.id
    private val personal = saved.rules.filter { it.profileId == id }
    private val positions = personal.associate { it.id to saved.rulePositions[it.id] }
    val ruleCount get() = personal.size

    fun matches(current: StoredState) =
        current.profiles.singleOrNull { it.id == id } == row &&
            current.rules.filter { it.profileId == id } == personal &&
            positions.all { (key, value) -> current.rulePositions[key] == value }
}

internal object DesktopLibrary {
    private fun StoredState.folders(): List<Group> {
        val members = profiles.groupBy({ it.groupId }, { it.id })
        return groups.map { group ->
            Group(
                group.id, group.name, members[group.id].orEmpty(), group.canvasLayout, autoFailover = group.autoSwap,
                subscriptionUrl = group.subscriptionUrl, connection = group.connection
            )
        }
    }

    private fun StoredState.place(plan: LibraryPlacement): StoredState {
        val byId = profiles.associateBy { it.id }
        return copy(
            groups = groups.zip(plan.groups) { old, next ->
                if (old.connection == next.connection) old else old.copy(connection = next.connection)
            },
            profiles = plan.order.map { id ->
                val row = byId.getValue(id)
                if (id == plan.move.profileId) row.copy(groupId = plan.move.to.folderId) else row
            },
        ).withValidSource()
    }

    private fun StoredState.placement(id: String, target: String?, index: Int, undo: LibraryMove? = null): LibraryPlacement? {
        val source = profiles.firstOrNull { it.id == id } ?: return null
        if (source.groupId != null && groups.none { it.id == source.groupId }) return null
        return LibraryLayout(folders(), profiles.map { it.id }).plan(
            id, target, index,
            SubscriptionFolders.owned(source.subscriptionUrl), undo
        )
    }

    private fun move(saved: StoredState, id: String, target: String?, index: Int): DesktopLibraryChange? {
        val plan = saved.placement(id, target, index) ?: return null
        val moved = plan.move
        val next = saved.place(plan)
        val message = when {
            moved.from.folderId == target -> "Порядок кассет изменён"
            target == null -> "Кассета перенесена из папки"
            else -> "Перенесено в «" + next.groups.first { it.id == target }.name + "»"
        }
        val selection = Selection(saved, next, id)
        return DesktopLibraryChange(
            next,
            DesktopLibraryUndo(message) { current ->
                val back = current.placement(id, moved.from.folderId, 0, moved)
                back?.let { selection.restore(current, current.place(it)) }
            }
        )
    }

    fun shift(saved: StoredState, id: String, delta: Int): DesktopLibraryChange? {
        val row = saved.profiles.firstOrNull { it.id == id } ?: return null
        val siblings = saved.profiles.filter { it.groupId == row.groupId }
        val target = siblings.indexOfFirst { it.id == id } + delta
        if (target !in siblings.indices) return null
        return move(saved, id, row.groupId, target)
    }

    fun drop(saved: StoredState, id: String, targetId: String?, groupId: String?, after: Boolean): DesktopLibraryChange? {
        val target = targetId?.let { key ->
            saved.profiles.firstOrNull { it.id == key && it.id != id && !SubscriptionFolders.owned(it.subscriptionUrl) }
                ?: return null
        }
        if (target != null && groupId != null && target.groupId != groupId) return null
        val folder = target?.groupId ?: groupId
        val index = if (target == null) {
            Int.MAX_VALUE
        } else {
            val others = saved.profiles.filter { it.id != id && it.groupId == folder }
            others.indexOfFirst { it.id == target.id } + if (after) 1 else 0
        }
        return move(saved, id, folder, index)
    }

    fun duplicate(saved: StoredState, id: String, copyId: String = UUID.randomUUID().toString()): StoredState {
        val source = saved.profiles.firstOrNull { it.id == id } ?: return saved
        fun fresh() = UUID.randomUUID().toString()
        require(copyId.isNotBlank() && saved.profiles.none { it.id == copyId })
        val rules = saved.rules.filter { it.profileId == id }
        val ids = rules.associate { it.id to fresh() }
        val copied = rules.map { rule ->
            rule.copy(id = ids.getValue(rule.id), profileId = copyId, parentId = TransferCodec.remapParentId(rule.parentId, ids))
        }
        val folder = saved.groups.firstOrNull { it.id == source.groupId }
        val detached = SubscriptionFolders.owned(source.subscriptionUrl) || SubscriptionFolders.owned(folder?.subscriptionUrl)
        val outbounds = source.outbounds.map { it.copy(id = fresh()) }
        val selected = source.outbounds.indexOfFirst { it.id == source.selectedOutboundId }
        val clone = source.copy(
            id = copyId, name = source.name + " (копия)", subscriptionUrl = null,
            groupId = if (detached) null else folder?.id, outbounds = outbounds,
            selectedOutboundId = outbounds.getOrNull(selected)?.id ?: outbounds.firstOrNull()?.id.orEmpty(),
            canvasLayout = TransferCodec.remapCanvasLayout(source.canvasLayout, ids)
        )
        val next = saved.profiles.toMutableList()
        next.add(if (detached) next.size else next.indexOfFirst { it.id == id } + 1, clone)
        return saved.copy(
            profiles = next, groups = saved.groups.withCountry(clone.groupId, copyId, folder?.connection?.countries?.get(id)),
            rules = saved.rules + copied,
            rulePositions = saved.rulePositions + ids.mapNotNull { (old, key) -> saved.rulePositions[old]?.let { key to it } }.toMap(),
        )
    }

    fun removal(saved: StoredState, group: StoredGroup) = FolderRemoval(
        group.id, group.name,
        saved.profiles.filter { it.groupId == group.id }.map { it.id }, group.subscriptionUrl
    )

    fun current(saved: StoredState, target: FolderRemoval): Boolean {
        val group = saved.groups.singleOrNull { it.id == target.id } ?: return false
        val ids = saved.profiles.filter { it.groupId == group.id }.map { it.id }
        if (!target.matches(group.id, group.name, ids, group.subscriptionUrl)) return false
        return !target.subscription ||
            target.coversSubscription(saved.profiles.filter { it.subscriptionUrl == group.subscriptionUrl }.map { it.id })
    }

    /** Unfile the cassettes. Only restore their folder if that cannot take them out of a newer one. */
    fun removeFolder(saved: StoredState, target: FolderRemoval): DesktopLibraryChange? {
        if (target.subscription || !current(saved, target)) return null
        val folder = saved.groups.single { it.id == target.id }
        val position = LibraryPosition.of(saved.groups.map { it.id }, folder.id)
        val members = target.profileIds.toHashSet()
        val owner = "grp_" + folder.id
        val rules = saved.rules.filter { it.profileId == owner }
        val ids = rules.mapTo(hashSetOf()) { it.id }
        val positions = saved.rulePositions.filterKeys { it in ids }
        val mounted = saved.selectedFolderId == target.id
        val selected = saved.selectedProfileId
        val next = saved.copy(
            groups = saved.groups.filterNot { it.id == folder.id },
            profiles = saved.profiles.map { if (it.groupId == folder.id) it.copy(groupId = null) else it },
            rules = saved.rules.filterNot { it.profileId == owner }, rulePositions = saved.rulePositions.filterKeys { it !in ids },
        ).withValidSource()
        val receipt = DesktopLibraryUndo("Папка «" + target.name + "» удалена") undo@{ now ->
            if (!now.canReturnFolder(folder.id, members, owner, ids)) return@undo null
            val order = now.groups.toMutableList()
            order.add(position.resolve(order.map { it.id }), folder)
            // Individual profile edits survive. Restore the original order within the new folder
            // while leaving rows added elsewhere at their current positions.
            val indexed = now.profiles.associateBy { it.id }
            val original = target.profileIds.iterator()
            val profiles = now.profiles.map { row ->
                if (row.id in members) indexed.getValue(original.next()).copy(groupId = folder.id) else row
            }
            val restoreSelection = mounted && now.selectedFolderId == null && now.selectedProfileId == selected
            now.copy(
                groups = order, profiles = profiles, rules = now.rules + rules, rulePositions = now.rulePositions + positions,
                selectedFolderId = if (restoreSelection) folder.id else now.selectedFolderId
            ).withValidSource()
        }
        return DesktopLibraryChange(next, receipt)
    }

    private fun StoredState.canReturnFolder(
        folderId: String,
        members: Set<String>,
        ruleOwner: String,
        ruleIds: Set<String>,
    ): Boolean {
        if (groups.any { it.id == folderId } || profiles.any { it.groupId == folderId }) return false
        val available = profiles.count {
            it.id in members && it.groupId == null && !SubscriptionFolders.owned(it.subscriptionUrl)
        }
        if (available != members.size || rules.any { it.id in ruleIds || it.profileId == ruleOwner }) return false
        return rulePositions.keys.none { it in ruleIds }
    }

    fun delete(saved: StoredState, id: String): DesktopLibraryChange? {
        val row = saved.profiles.firstOrNull { it.id == id } ?: return null
        val folder = saved.groups.firstOrNull { it.id == row.groupId }
        if (SubscriptionFolders.owned(row.subscriptionUrl) || SubscriptionFolders.owned(folder?.subscriptionUrl)) return null
        val rules = saved.rules.filter { it.profileId == id }
        val ids = rules.mapTo(hashSetOf()) { it.id }
        val outboundIds = row.outbounds.mapTo(hashSetOf()) { it.id }
        val positions = saved.rulePositions.filterKeys { it in ids }
        val place = LibraryPosition.of(saved.profiles.map { it.id }, id, folder?.id, folder?.connection?.countries?.get(id))
        val remaining = saved.profiles.filterNot { it.id == id }
        val next = saved.copy(
            profiles = remaining,
            groups = saved.groups.withCountry(row.groupId, id, null),
            rules = saved.rules.filterNot { it.profileId == id },
            rulePositions = saved.rulePositions.filterKeys { it !in ids },
            selectedProfileId = if (saved.selectedProfileId == id) remaining.firstOrNull()?.id else saved.selectedProfileId,
        ).withValidSource()
        val selection = Selection(saved, next, id)
        val undo = DesktopLibraryUndo("«" + row.name + "» удалён") restore@{ current ->
            if (current.profiles.any { it.id == id || it.outbounds.any { out -> out.id in outboundIds } } ||
                current.rules.any { it.id in ids } ||
                current.rulePositions.keys.any { it in ids }
            ) {
                return@restore null
            }
            val destination = current.groups.firstOrNull {
                it.id == place.folderId && !SubscriptionFolders.owned(it.subscriptionUrl)
            }?.id
            val order = current.profiles.toMutableList()
            order.add(place.resolve(order.map { it.id }), row.copy(groupId = destination))
            selection.restore(
                current,
                current.copy(
                    profiles = order, groups = current.groups.withCountry(destination, id, place.country),
                    rules = current.rules + rules, rulePositions = current.rulePositions + positions,
                )
            )
        }
        return DesktopLibraryChange(next, undo)
    }

    private fun List<StoredGroup>.withCountry(folderId: String?, id: String, code: String?): List<StoredGroup> =
        if (folderId == null) {
            this
        } else {
            map { group ->
                if (group.id != folderId) {
                    group
                } else {
                    val labels = group.connection.countries
                    group.copy(connection = group.connection.copy(countries = if (code == null) labels - id else labels + (id to code)))
                }
            }
        }

    /** Respect a selection made after the operation, including choosing a different folder. */
    private class Selection(before: StoredState, after: StoredState, affected: String) {
        private val old = affected.takeIf { it == before.selectedProfileId }
        private val folder = after.selectedFolderId
        private val automatic = after.selectedProfileId
        fun restore(current: StoredState, restored: StoredState): StoredState =
            if (old != null && current.selectedFolderId == folder && current.selectedProfileId == automatic) {
                restored.copy(selectedProfileId = old).withValidSource()
            } else {
                restored.withValidSource()
            }
    }
}
