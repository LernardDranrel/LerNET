package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.db.GroupEntity
import app.lernet.config.db.GroupMemberEntity
import app.lernet.config.db.RuleNodeEntity
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryPosition
import app.lernet.config.model.Profile
import app.lernet.config.parse.newId
import app.lernet.config.subscription.SubscriptionFolders

/** A local folder can be put back without keeping a second copy of any connection secrets. */
class RemovedFolder internal constructor(
    private val label: String,
    internal val local: GroupEntity? = null,
    internal val members: List<String> = emptyList(),
    internal val rules: List<RuleNodeEntity> = emptyList(),
    internal val position: LibraryPosition? = null,
) {
    val name get() = label
    val canUndo get() = local != null
}

/** Folder lifetime, membership and connection preferences. */
class LibraryFolders internal constructor(private val tables: LibraryTables) {
    suspend fun upsert(name: String, id: String = newId(), subscriptionUrl: String? = null): String {
        val next = tables.nextGroupPosition()
        tables.groups.upsertGroup(GroupEntity(id = id, name = name.trim(), sortIndex = next, subscriptionUrl = subscriptionUrl))
        return id
    }

    suspend fun rename(id: String, name: String) {
        tables.groups.rename(id, name.trim())
    }

    suspend fun setAutoFailover(id: String, enabled: Boolean) {
        tables.groups.setFailover(id, enabled)
    }

    suspend fun setConnection(id: String, autoSwap: Boolean, connection: FolderConnection) {
        tables.groups.setConnection(id, autoSwap, connection.encode())
    }

    /** Commit only to the roster and settings that were shown when the user chose this folder. */
    suspend fun setConnectionIfCurrent(group: Group, profiles: List<Profile>, autoSwap: Boolean, policy: FolderConnection): Boolean {
        suspend fun update(): Boolean {
            val current = tables.snapshot()
            val ids = group.profileIds.toSet()
            fun roster(rows: List<Profile>) = rows.filter { it.id in ids }.associateBy { it.id }
            if (group !in current.groups || roster(current.profiles) != roster(profiles)) return false
            if (group.autoFailover != autoSwap || group.connection != policy) {
                setConnection(group.id, autoSwap, policy)
            }
            return true
        }
        return tables.transactionIfAvailable(::update)
    }

    suspend fun reorder(orderedIds: List<String>) {
        val reorder: suspend () -> Unit = { orderedIds.distinct().forEachIndexed { index, id -> tables.groups.setPosition(id, index) } }
        tables.transactionIfAvailable(reorder)
    }

    suspend fun replaceAllMemberships(groups: List<Group>) {
        val profiles = tables.profiles.listProfiles().associateBy { it.id }
        val stored = tables.groups.listGroups().associateBy { it.id }
        val current = stored.keys.associateWith { id ->
            tables.members.listForGroup(id).sortedBy { it.sortIndex }.map { it.profileId }
        }
        val sanitized = groups.map { group ->
            group.copy(
                profileIds = SubscriptionFolders.acceptedMembers(
                    stored[group.id]?.subscriptionUrl,
                    current[group.id].orEmpty(),
                    group.profileIds,
                ) { id -> SubscriptionFolders.owned(profiles[id]?.subscriptionUrl) },
            )
        }
        val rows = sanitized.flatMap { group ->
            group.profileIds.mapIndexed { index, profileId ->
                GroupMemberEntity(groupId = group.id, profileId = profileId, sortIndex = index)
            }
        }
        tables.members.replaceAllGroupMembers(sanitized.map { it.id }, rows)
    }

    suspend fun delete(id: String) = requireNotNull(tables.database).withTransaction {
        val existing = tables.groups.listGroups().firstOrNull { it.id == id } ?: return@withTransaction
        eraseGroup(existing)
    }

    internal suspend fun eraseGroup(existing: GroupEntity) {
        if (SubscriptionFolders.owned(existing.subscriptionUrl)) {
            val byUrl = tables.profiles.listProfiles().filter { it.subscriptionUrl == existing.subscriptionUrl }.map { it.id }
            byUrl.forEach { tables.eraseProfile(it) }
        }
        tables.members.deleteForGroup(existing.id)
        tables.rules.deleteForProfile(RouteOwners.group(existing.id))
        tables.groups.deleteGroup(existing.id)
    }

    suspend fun remove(target: FolderRemoval): RemovedFolder? = requireNotNull(tables.database).withTransaction {
        val folders = tables.groups.listGroups()
        val group = folders.singleOrNull { it.id == target.id } ?: return@withTransaction null
        val members = tables.members.listForGroup(group.id).map { it.profileId }
        if (!target.matches(group.id, group.name, members, group.subscriptionUrl)) return@withTransaction null
        val receipt = if (target.subscription) {
            val owned = tables.profiles.listProfiles().filter { it.subscriptionUrl == group.subscriptionUrl }.map { it.id }
            if (!target.coversSubscription(owned)) return@withTransaction null
            RemovedFolder(group.name)
        } else {
            RemovedFolder(
                group.name, group, members, tables.rules.listForProfile(RouteOwners.group(group.id)),
                LibraryPosition.of(folders.map { it.id }, group.id)
            )
        }
        eraseGroup(group)
        receipt
    }

    /** Restore only if every cassette is still unassigned and no route would be overwritten. */
    suspend fun restore(receipt: RemovedFolder): Boolean = requireNotNull(tables.database).withTransaction {
        val group = receipt.local ?: return@withTransaction false
        val position = receipt.position ?: return@withTransaction false
        val order = tables.groups.listGroups().map { it.id }.toMutableList()
        if (group.id in order) return@withTransaction false
        val members = receipt.members.toHashSet()
        val available = tables.profiles.listProfiles().count { it.id in members && !SubscriptionFolders.owned(it.subscriptionUrl) }
        if (available != members.size || tables.members.listAll().any { it.profileId in members || it.groupId == group.id }) {
            return@withTransaction false
        }
        val rules = receipt.rules.mapTo(hashSetOf()) { it.id }
        val owner = RouteOwners.group(group.id)
        if (tables.rules.listAll().any { it.id in rules || it.profileId == owner }) return@withTransaction false
        order.add(position.resolve(order), group.id)
        tables.groups.upsertGroup(group)
        tables.members.upsertAll(receipt.members.mapIndexed { i, id -> GroupMemberEntity(group.id, id, i) })
        tables.rules.insertRules(receipt.rules)
        order.forEachIndexed { index, id -> tables.groups.setPosition(id, index) }
        true
    }

    suspend fun setMembers(groupId: String, profileIds: List<String>) {
        val operation: suspend () -> Unit = {
            tables.libraryGroups().firstOrNull { it.id == groupId }?.let { folder ->
                val ids = profileIds.distinct()
                ids.chunked(500).forEach { tables.members.detach(it) }
                tables.writeMembers(folder, ids)
            }
        }
        tables.transactionIfAvailable(operation)
    }
}
