package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.db.GroupDao
import app.lernet.config.db.GroupMemberDao
import app.lernet.config.db.GroupMemberEntity
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.db.OutboundDao
import app.lernet.config.db.ProfileDao
import app.lernet.config.db.ProfileEntity
import app.lernet.config.db.RuleNodeDao
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.parse.newId

/** Room primitives shared by the library operations. Callers own the transaction around a multi-table edit. */
internal class LibraryTables(
    val profiles: ProfileDao,
    val outbounds: OutboundDao,
    val rules: RuleNodeDao,
    val groups: GroupDao,
    val members: GroupMemberDao,
    val nowMs: () -> Long,
    val database: LerNetDatabase?,
) {
    /** DAO-only tests have no RoomDatabase. Operations requiring an atomic compare still require [database] explicitly. */
    suspend fun <T> transactionIfAvailable(block: suspend () -> T): T =
        if (database == null) block() else database.withTransaction { block() }

    suspend fun snapshot(): LibrarySnapshot = transactionIfAvailable {
        val byProfile = outbounds.listAll().groupBy { it.profileId }
        val cassettes = profiles.listProfiles().map { it.toModel(byProfile[it.id].orEmpty()) }
        val nodes = rules.listAll().map { it.toRecord() }
        val owners = nodes.mapTo(HashSet()) { it.profileId }
        val byGroup = members.listAll().groupBy({ it.groupId }, { it.profileId })
        val folders = groups.listGroups().map { group ->
            group.toModel(byGroup[group.id].orEmpty(), RouteOwners.group(group.id) in owners)
        }
        LibrarySnapshot(cassettes, folders, nodes)
    }

    suspend fun getProfile(id: String): Profile? {
        val entity = profiles.getProfile(id) ?: return null
        return entity.toModel(outbounds.listForProfile(id))
    }

    suspend fun libraryGroups(): List<Group> {
        val ids = members.listAll().groupBy({ it.groupId }, { it.profileId })
        return groups.listGroups().sortedBy { it.sortIndex }.map { row -> row.toModel(ids[row.id].orEmpty()) }
    }

    suspend fun writeMembers(group: Group, ids: List<String>, countries: Map<String, String> = group.connection.countries) {
        val keep = ids.toHashSet()
        val labels = countries.filterKeys { it in keep }
        if (group.connection.countries != labels) {
            groups.setConnection(group.id, group.autoFailover, group.connection.copy(countries = labels).encode())
        }
        members.replaceMembers(group.id, ids.mapIndexed { index, id -> GroupMemberEntity(group.id, id, index) })
    }

    suspend fun insertDraft(
        draft: ImportedProfileDraft,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        position: Int? = null
    ): String {
        val id = newId()
        val now = nowMs()
        val ids = draft.outbounds.associate { it.id to newId() }
        require(ids.size == draft.outbounds.size && draft.selectedOutboundId in ids) { "Не удалось определить выход конфига" }
        profiles.upsertProfile(
            ProfileEntity(
                id = id,
                name = draft.name,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
                source = draft.source.name,
                selectedOutboundId = ids.getValue(draft.selectedOutboundId),
                sortIndex = position ?: nextProfilePosition(),
                subscriptionUrl = draft.subscriptionUrl,
                lastRefreshEpochMs = if (draft.subscriptionUrl != null) now else null,
                dnsJson = draft.dnsJson, extensionsJson = draft.extensionsJson,
                dnsPolicy = defaultDnsPolicy.name,
            ),
        )
        outbounds.upsertAll(draft.outbounds.map { it.copy(id = ids.getValue(it.id)).toEntity(id) })
        rules.upsertAll(listOf(defaultCatchAll(id)))
        return id
    }

    suspend fun eraseProfile(profileId: String) {
        outbounds.deleteForProfile(profileId)
        rules.deleteForProfile(profileId)
        members.deleteForProfile(profileId)
        profiles.deleteProfile(profileId)
    }

    suspend fun nextProfilePosition(count: Int = 1): Int =
        nextPosition(false, profiles.listProfiles().maxOfOrNull { it.sortIndex }, count)

    suspend fun nextGroupPosition(): Int =
        nextPosition(false, groups.listGroups().maxOfOrNull { it.sortIndex }, 1)

    fun nextPosition(replace: Boolean, last: Int?, count: Int): Int {
        if (replace || count == 0 || last == null) return 0
        check(last.toLong() + count <= Int.MAX_VALUE) { "Слишком много записей в библиотеке." }
        return last + 1
    }
}
