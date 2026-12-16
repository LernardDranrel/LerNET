package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.db.GroupDao
import app.lernet.config.db.GroupMemberDao
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.db.OutboundDao
import app.lernet.config.db.ProfileDao
import app.lernet.config.db.RuleNodeDao
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.subscription.SubscriptionFolders
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map

class ImportFolderUnavailable : IllegalStateException("Папка больше недоступна. Выберите другую папку.")

/** All tables from one committed revision. Never log the credentials, URLs or policy selectors. */
data class LibrarySnapshot(
    val profiles: List<Profile>,
    val groups: List<Group>,
    val rules: List<RuleNodeRecord>,
) {
    override fun toString() = "LibrarySnapshot(profiles=${profiles.size}, groups=${groups.size}, rules=${rules.size})"
}

/** One Room library. Observe consistent snapshots here and edit through the corresponding store. */
class ConfigRepository(
    profileDao: ProfileDao,
    outboundDao: OutboundDao,
    ruleNodeDao: RuleNodeDao,
    groupDao: GroupDao,
    groupMemberDao: GroupMemberDao,
    nowMs: () -> Long = { System.currentTimeMillis() },
    database: LerNetDatabase? = null,
) {
    private val tables = LibraryTables(profileDao, outboundDao, ruleNodeDao, groupDao, groupMemberDao, nowMs, database)

    val folders = LibraryFolders(tables)
    val subscriptions = LibrarySubscriptions(tables, folders)
    val archives = LibraryArchives(tables, folders, subscriptions)
    val cassettes = LibraryCassettes(tables)
    val routes = LibraryRoutes(tables)

    val profiles: Flow<List<Profile>> =
        combine(tables.profiles.observeProfiles(), tables.outbounds.observeAll()) { profiles, outbounds ->
            val byProfile = outbounds.groupBy { it.profileId }
            profiles.map { it.toModel(byProfile[it.id].orEmpty()) }
        }

    val groups: Flow<List<Group>> =
        combine(
            tables.groups.observeGroups(),
            tables.members.observeMembers(),
            tables.rules.observeAll(),
        ) { groups, members, nodes ->
            val byGroup = members.groupBy { it.groupId }
            val routeOwners = nodes.map { it.profileId }.toSet()
            groups.map { group ->
                val ownerId = RouteOwners.group(group.id)
                val ids = byGroup[group.id].orEmpty().sortedBy { it.sortIndex }.map { it.profileId }
                group.toModel(ids, ownerId in routeOwners)
            }
        }

    val ruleNodes: Flow<List<RuleNodeRecord>> = tables.rules.observeAll().combine(tables.profiles.observeProfiles()) { nodes, _ ->
        nodes.map { it.toRecord() }
    }

    /**
     * Room can invalidate profiles, exits and membership together. Combining separate queries could
     * briefly show an empty cassette or apply a Boost plan made from two different library revisions.
     */
    fun observeLibrary(): Flow<LibrarySnapshot> = if (tables.database == null) {
        combine(profiles, groups, ruleNodes, ::LibrarySnapshot)
    } else {
        tables.database.invalidationTracker.createFlow("profiles", "outbounds", "rule_nodes", "groups", "group_members")
            .conflate().map { readLibrary() }
    }

    suspend fun readLibrary(): LibrarySnapshot = tables.snapshot()

    suspend fun getProfile(id: String): Profile? = tables.getProfile(id)

    /** A probe needs the selected exit and DNS, never a rule tree. Prepare a consistent read-only snapshot. */
    suspend fun candidateProfiles(outboundIds: List<String>): Map<String, Profile> =
        requireNotNull(tables.database).withTransaction {
            val candidates = mutableMapOf<String, Profile>()
            outboundIds.distinct().chunked(500).forEach { keys ->
                val outbounds = tables.outbounds.listByIds(keys).associateBy { it.id }
                for (row in tables.profiles.selectedByOutbound(keys)) {
                    val selected = outbounds[row.selectedOutboundId]?.takeIf { it.profileId == row.id } ?: continue
                    candidates[selected.id] = row.toModel(listOf(selected))
                }
            }
            candidates
        }

    /** File and folder are committed together, even if the import screen is recreated or dismissed. */
    suspend fun importDrafts(
        drafts: List<ImportedProfileDraft>,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        adoptUrl: String? = null,
        destinationId: String? = null
    ): List<String> {
        val insert: suspend () -> List<String> = {
            val destination = destinationId?.let { id ->
                if (tables.database == null || adoptUrl != null || drafts.any { SubscriptionFolders.owned(it.subscriptionUrl) }) {
                    throw ImportFolderUnavailable()
                }
                tables.libraryGroups().singleOrNull { it.id == id && !SubscriptionFolders.owned(it.subscriptionUrl) }
                    ?: throw ImportFolderUnavailable()
            }
            val first = tables.nextProfilePosition(drafts.size)
            val ids = drafts.mapIndexed { index, draft -> tables.insertDraft(draft, defaultDnsPolicy, first + index) }
            if (destination != null && ids.isNotEmpty()) tables.writeMembers(destination, destination.profileIds + ids)
            if (adoptUrl != null) subscriptions.adopt(adoptUrl)
            ids
        }
        return tables.transactionIfAvailable(insert)
    }
}
