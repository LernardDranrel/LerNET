package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.subscription.SubscriptionFolders

class EditorConflictException : IllegalStateException("Конфиг изменился во время редактирования.")

class RouteEditConflict : IllegalStateException("Схема изменилась во время редактирования.")

/** One consistent editor read. The visual positions belong to the same revision as the rules. */
@ConsistentCopyVisibility
data class EditedRoutes internal constructor(
    val owner: String,
    val nodes: List<RuleNodeRecord>,
    val layout: String?,
)

data class RuleNodeRecord(
    val id: String,
    val profileId: String,
    val parentId: String?,
    val enabled: Boolean,
    val sortIndex: Int,
    val action: String,
    val apps: List<String>,
    val domains: List<String>,
    val domainSuffixes: List<String>,
    val ipCidrs: List<String>,
    val geoip: List<String>,
    val pipeName: String = "",
    val blocksJson: String = "",
    val title: String = "",
    val processes: List<String> = emptyList(),
)

/** An implicit catch-all makes an empty tree usable. Reading or trying the path never saves it. */
class ProfileRoutes internal constructor(
    val profile: Profile,
    val owner: String,
    private val saved: List<RuleNodeRecord>,
    val effective: List<RuleNodeRecord>,
) {
    internal fun matchesRules(ownerId: String, rules: List<RuleNodeRecord>) = ownerId == owner && rules == saved

    fun sameRules(other: ProfileRoutes) = matchesRules(other.owner, other.saved)

    internal fun afterWrite(current: Profile) = ProfileRoutes(current, owner, saved, effective)

    fun matches(library: LibrarySnapshot): Boolean {
        val group = library.groups.firstOrNull { profile.id in it.profileIds }
        val currentOwner = group?.let { RouteOwners.group(it.id) } ?: profile.id
        val rules = library.rules.filter { it.profileId == owner }.sortedBy { it.sortIndex }
        return profile in library.profiles && matchesRules(currentOwner, rules)
    }
}

/** Resolves route owners and commits edits only against the revision the user saw. */
class LibraryRoutes internal constructor(private val tables: LibraryTables) {
    /** Re-read the full winner in its current folder before the controller accepts the proof. */
    suspend fun failoverTarget(outboundId: String): Pair<Profile, List<RuleNodeRecord>>? =
        requireNotNull(tables.database).withTransaction {
            val out = tables.outbounds.listByIds(listOf(outboundId)).singleOrNull() ?: return@withTransaction null
            val profile = tables.getProfile(out.profileId)?.takeIf { it.selectedOutboundId == outboundId } ?: return@withTransaction null
            val group = tables.groups.folderForProfile(profile.id)?.takeIf { it.autoFailover } ?: return@withTransaction null
            val owner = RouteOwners.group(group.id)
            profile to effectiveNodes(owner, nodes(owner))
        }

    suspend fun nodes(ownerId: String): List<RuleNodeRecord> =
        tables.rules.listForProfile(ownerId).map { it.toRecord() }

    private suspend fun readEditedRoutes(ownerId: String): EditedRoutes =
        EditedRoutes(ownerId, nodes(ownerId), readCanvasLayout(ownerId))

    /** Copy exactly the selected owner. Reading another scheme must not seed or otherwise write it. */
    suspend fun readSchemeSource(ownerId: String): Pair<String, EditedRoutes> = requireNotNull(tables.database).withTransaction {
        checkEditableOwner(ownerId)
        ownerDisplayName(ownerId) to readEditedRoutes(ownerId)
    }

    suspend fun open(ownerId: String): EditedRoutes = requireNotNull(tables.database).withTransaction {
        checkEditableOwner(ownerId)
        readEditedRoutes(ownerId)
    }

    private suspend fun checkEditableOwner(ownerId: String) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId == null) {
            val profile = tables.profiles.getProfile(ownerId) ?: throw RouteEditConflict()
            if (SubscriptionFolders.owned(profile.subscriptionUrl) || routeOwner(ownerId) != ownerId) {
                throw RouteEditConflict()
            }
        } else if (tables.groups.listGroups().none { it.id == groupId }) {
            throw RouteEditConflict()
        }
    }

    suspend fun save(expected: EditedRoutes, nodes: List<RuleNodeRecord>, layout: String): EditedRoutes =
        requireNotNull(tables.database).withTransaction {
            val ownerId = expected.owner
            checkEditableOwner(ownerId)
            if (readEditedRoutes(ownerId) != expected) throw RouteEditConflict()
            replaceRuleNodes(ownerId, nodes)
            writeCanvasLayout(ownerId, layout)
            readEditedRoutes(ownerId)
        }

    /** The user may leave the apply question open while changing folders or restoring a library. */
    suspend fun currentTarget(profileId: String, revision: EditedRoutes): Profile? =
        requireNotNull(tables.database).withTransaction {
            if (routeOwner(profileId) != revision.owner ||
                readEditedRoutes(revision.owner) != revision
            ) {
                null
            } else {
                tables.getProfile(profileId)
            }
        }

    private suspend fun writeCanvasLayout(ownerId: String, json: String) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId != null) {
            val group = tables.groups.listGroups().firstOrNull { it.id == groupId } ?: return
            tables.groups.upsertGroup(group.copy(canvasLayout = json))
            return
        }
        val profile = tables.profiles.getProfile(ownerId) ?: return
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        tables.profiles.updateProfile(profile.copy(canvasLayout = json))
    }

    private suspend fun replaceRuleNodes(ownerId: String, nodes: List<RuleNodeRecord>) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId == null) {
            val profile = tables.profiles.getProfile(ownerId) ?: return
            if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        }
        tables.rules.deleteForProfile(ownerId)
        val stamped = nodes.map { it.copy(profileId = ownerId) }
        tables.rules.insertRules(stamped.map { it.toEntity() })
        if (groupId != null) return
        val profile = tables.profiles.getProfile(ownerId) ?: return
        tables.profiles.updateProfile(profile.copy(updatedAtEpochMs = tables.nowMs()))
    }

    private suspend fun routeOwner(profileId: String): String =
        tables.groups.folderForProfile(profileId)?.let { RouteOwners.group(it.id) } ?: profileId

    /** A folder owns routing even before its first custom rule is saved. */
    suspend fun ownerForProfile(profileId: String): Pair<String, Group?> = requireNotNull(tables.database).withTransaction {
        val group = tables.groups.folderForProfile(profileId) ?: return@withTransaction profileId to null
        val ownerId = RouteOwners.group(group.id)
        val members = tables.members.listForGroup(group.id).map { it.profileId }
        ownerId to group.toModel(members, tables.rules.hasRules(ownerId))
    }

    /** Read membership, active exit and rules together, including on the way to a preview. */
    suspend fun profileRoutes(profileId: String): ProfileRoutes? {
        suspend fun read(): ProfileRoutes? {
            val profile = tables.getProfile(profileId) ?: return null
            val owner = routeOwner(profileId)
            val saved = nodes(owner)
            return ProfileRoutes(profile, owner, saved, effectiveNodes(owner, saved))
        }
        return tables.transactionIfAvailable(::read)
    }

    private fun effectiveNodes(owner: String, saved: List<RuleNodeRecord>): List<RuleNodeRecord> =
        saved.ifEmpty { listOf(defaultCatchAll(owner).toRecord()) }

    private suspend fun readCanvasLayout(ownerId: String): String? {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId != null) {
            return tables.groups.listGroups().firstOrNull { it.id == groupId }?.canvasLayout
        }
        return tables.profiles.getProfile(ownerId)?.canvasLayout
    }

    suspend fun ownerDisplayName(ownerId: String): String {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId != null) {
            return tables.groups.listGroups().firstOrNull { it.id == groupId }?.name.orEmpty()
        }
        return tables.profiles.getProfile(ownerId)?.name.orEmpty()
    }

    /** Verify the reviewed profile, exit list, routing owner and rules in the very transaction that writes them. */
    suspend fun saveEditor(expected: ProfileRoutes, update: EditorUpdate): ProfileRoutes =
        requireNotNull(tables.database).withTransaction {
            val id = expected.profile.id
            val row = tables.profiles.getProfile(id) ?: throw EditorConflictException()
            val exits = tables.outbounds.listForProfile(id)
            val owner = routeOwner(id)
            if (row.toModel(exits) != expected.profile || !expected.matchesRules(owner, nodes(owner))) {
                throw EditorConflictException()
            }
            val ready = update.prepare(row, exits, tables.nowMs())
            if (ready.changes.isNotEmpty() && tables.outbounds.updateContent(ready.changes) != ready.changes.size) {
                throw EditorConflictException()
            }
            tables.profiles.updateProfile(ready.profile)
            expected.afterWrite(ready.profile.toModel(ready.exits))
        }
}
