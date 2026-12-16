package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileEntity
import app.lernet.config.db.RuleNodeEntity
import app.lernet.config.model.LibraryLayout
import app.lernet.config.model.LibraryMove
import app.lernet.config.model.LibraryPosition
import app.lernet.config.model.Profile
import app.lernet.config.parse.newId
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile

/** Compared inside the same Room transaction as deletion. Keep sensitive profile/route data out of logs. */
class ProfileRemoval(private val reviewed: Profile, private val folder: String?, personal: List<RuleNodeRecord>) {
    val id get() = reviewed.id
    private val rules = personal.sortedBy { it.id }

    internal fun matches(profile: Profile, owner: String?, nodes: List<RuleNodeRecord>): Boolean =
        reviewed == profile && folder == owner && rules == nodes.sortedBy { it.id }
}

class DeletedProfile internal constructor(
    internal val profile: ProfileEntity,
    internal val outbounds: List<OutboundEntity>,
    internal val rules: List<RuleNodeEntity>,
    internal val membership: LibraryPosition?,
    internal val position: LibraryPosition,
) {
    val name: String get() = profile.name
}

/** Local cassette edits, positioning and undo. Managed entries remain owned by their subscription. */
class LibraryCassettes internal constructor(private val tables: LibraryTables) {
    /** Commits one external exit atomically, retaining its stable references and rejecting stale editor data. */
    suspend fun saveExternalExit(request: ExternalExitRequest, expected: TransferProfile? = null): TransferProfile {
        val validation = ExternalExitProfiles.validate(request)
        require(validation.isEmpty()) { validation.joinToString("; ") }
        val db = requireNotNull(tables.database) { "External exits require a Room transaction" }
        return db.withTransaction {
            val current = expected?.let { item ->
                val row = tables.profiles.getProfile(item.id) ?: error("External profile was removed")
                val model = row.toModel(tables.outbounds.listForProfile(item.id))
                val snapshot = TransferProfile(
                    model.id, model.name, model.source.name,
                    model.outbounds.map { TransferOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                    model.selectedOutboundId,
                    dnsJson = model.dnsJson, extensionsJson = model.extensionsJson, dnsPolicy = model.dnsPolicy.name,
                    modeOverride = model.modeOverride, subscriptionUrl = model.subscriptionUrl, canvasLayout = model.canvasLayout,
                )
                check(snapshot == item) { "External profile changed while editing" }
                val description = ExternalExitProfiles.describe(item) ?: error("Profile is not an editable external exit")
                check(description.kind == request.kind) { "External profile transport must remain unchanged" }
                row
            }
            val prepared = if (expected == null) {
                ExternalExitProfiles.build(request)
            } else {
                ExternalExitProfiles.build(request, expected.id, expected.selectedOutboundId, expected)
            }
            val entity = current?.copy(
                name = prepared.name, source = prepared.source, selectedOutboundId = prepared.selectedOutboundId,
                subscriptionUrl = prepared.subscriptionUrl,
                dnsJson = prepared.dnsJson, extensionsJson = prepared.extensionsJson, dnsPolicy = prepared.dnsPolicy,
                updatedAtEpochMs = tables.nowMs(),
            ) ?: ProfileEntity(
                id = prepared.id, name = prepared.name, source = prepared.source,
                selectedOutboundId = prepared.selectedOutboundId, createdAtEpochMs = tables.nowMs(), updatedAtEpochMs = tables.nowMs(),
                subscriptionUrl = prepared.subscriptionUrl, lastRefreshEpochMs = null,
                dnsJson = prepared.dnsJson, extensionsJson = prepared.extensionsJson, dnsPolicy = prepared.dnsPolicy,
                sortIndex = tables.nextProfilePosition(),
            )
            tables.profiles.upsertProfile(entity)
            tables.outbounds.upsertAll(
                prepared.outbounds.map {
                    OutboundEntity(it.id, prepared.id, it.tag, it.type, it.singBoxJson)
                }
            )
            prepared
        }
    }

    private suspend fun changeLocalProfile(profileId: String, change: (ProfileEntity) -> ProfileEntity) {
        val commit: suspend () -> Unit = {
            val profile = tables.profiles.getProfile(profileId)
            if (profile != null && !SubscriptionFolders.owned(profile.subscriptionUrl)) {
                tables.profiles.updateProfile(change(profile).copy(updatedAtEpochMs = tables.nowMs()))
            }
        }
        tables.transactionIfAvailable(commit)
    }

    suspend fun rename(profileId: String, name: String) {
        if (name.isBlank() || name.any(Char::isISOControl)) return
        changeLocalProfile(profileId) { it.copy(name = name.trim()) }
    }

    suspend fun setModeOverride(profileId: String, mode: String?) {
        require(mode == null || mode == "FULL_VPN" || mode == "PROXY")
        changeLocalProfile(profileId) { it.copy(modeOverride = mode) }
    }

    private suspend fun reorderProfiles(orderedIds: List<String>) {
        val reorder: suspend () -> Unit = {
            orderedIds.distinct().forEachIndexed { index, id -> tables.profiles.setPosition(id, index + 1) }
        }
        tables.transactionIfAvailable(reorder)
    }

    suspend fun move(
        id: String,
        folderId: String?,
        index: Int,
        undo: LibraryMove? = null,
        beforeId: String? = null,
    ): LibraryMove? = requireNotNull(tables.database).withTransaction {
        val profiles = tables.profiles.listProfiles()
        val profile = profiles.firstOrNull { it.id == id } ?: return@withTransaction null
        val groups = tables.libraryGroups()
        val order = profiles.map { it.id }
        val plan = LibraryLayout(groups, order).plan(
            id, folderId, index,
            SubscriptionFolders.owned(profile.subscriptionUrl), undo, beforeId
        ) ?: return@withTransaction null
        groups.zip(plan.groups).forEach { (old, next) ->
            if (old != next) tables.writeMembers(old, next.profileIds, next.connection.countries)
        }
        if (order != plan.order) reorderProfiles(plan.order)
        plan.move
    }

    suspend fun attachToFolder(folderId: String, ids: List<String>) = requireNotNull(tables.database).withTransaction {
        val groups = tables.libraryGroups()
        val folder = groups.firstOrNull { it.id == folderId } ?: return@withTransaction
        if (SubscriptionFolders.owned(folder.subscriptionUrl)) return@withTransaction
        val reserved = groups.flatMapTo(mutableSetOf()) { it.profileIds }
        val manual = tables.profiles.listProfiles().filterNot { SubscriptionFolders.owned(it.subscriptionUrl) }.mapTo(hashSetOf()) { it.id }
        val additions = ids.filter { it in manual && reserved.add(it) }
        if (additions.isNotEmpty()) tables.writeMembers(folder, folder.profileIds + additions)
    }

    /** False when [profileId] belongs to a subscription: those configs leave only with the folder or a refresh. */
    suspend fun delete(profileId: String): Boolean {
        if (tables.database != null) return deleteForUndo(profileId) != null
        val profile = tables.profiles.getProfile(profileId) ?: return false
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return false
        tables.eraseProfile(profileId)
        return true
    }

    suspend fun deleteForUndo(
        profileId: String,
        expected: ProfileRemoval? = null
    ): DeletedProfile? = requireNotNull(tables.database).withTransaction {
        val profile = tables.profiles.getProfile(profileId) ?: return@withTransaction null
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@withTransaction null
        val groups = tables.libraryGroups().filter { profileId in it.profileIds }
        if (groups.size > 1 || SubscriptionFolders.owned(groups.firstOrNull()?.subscriptionUrl)) return@withTransaction null
        val folder = groups.singleOrNull()
        val outbounds = tables.outbounds.listForProfile(profileId)
        val rules = tables.rules.listForProfile(profileId)
        if (expected != null && !expected.matches(profile.toModel(outbounds), folder?.id, rules.map { it.toRecord() })) {
            return@withTransaction null
        }
        val order = tables.profiles.listProfiles().map { it.id }
        val deleted = DeletedProfile(
            profile, outbounds, rules,
            folder?.let { LibraryPosition.of(it.profileIds, profileId, it.id, it.connection.countries[profileId]) },
            LibraryPosition.of(order, profileId)
        )
        tables.eraseProfile(profileId)
        if (folder != null && profileId in folder.connection.countries) tables.writeMembers(folder, folder.profileIds - profileId)
        deleted
    }

    suspend fun undoDelete(deleted: DeletedProfile): Boolean = requireNotNull(tables.database).withTransaction {
        val id = deleted.profile.id
        if (tables.profiles.getProfile(id) != null) return@withTransaction false
        val outboundIds = deleted.outbounds.mapTo(hashSetOf()) { it.id }
        val ruleIds = deleted.rules.mapTo(hashSetOf()) { it.id }
        if (tables.outbounds.listAll().any { it.id in outboundIds } || tables.rules.listAll().any { it.id in ruleIds }) {
            return@withTransaction false
        }
        val order = tables.profiles.listProfiles().map { it.id }.toMutableList()
        order.add(deleted.position.resolve(order), id)
        tables.profiles.upsertProfile(deleted.profile)
        tables.outbounds.upsertAll(deleted.outbounds)
        tables.rules.upsertAll(deleted.rules)
        reorderProfiles(order)
        deleted.membership?.let { position ->
            val folder = tables.libraryGroups().firstOrNull { it.id == position.folderId && !SubscriptionFolders.owned(it.subscriptionUrl) }
                ?: return@let
            val members = folder.profileIds.toMutableList()
            members.add(position.resolve(members), id)
            val labels = folder.connection.countries.toMutableMap()
            position.country?.let { labels[id] = it }
            tables.writeMembers(folder, members, labels)
        }
        true
    }

    suspend fun duplicate(profileId: String, expected: Profile? = null): String? = requireNotNull(tables.database).withTransaction {
        val profile = tables.getProfile(profileId) ?: return@withTransaction null
        if (expected != null && profile.copy(updatedAtEpochMs = expected.updatedAtEpochMs) != expected) {
            throw EditorConflictException()
        }
        if (profile.outbounds.isEmpty()) return@withTransaction null
        val order = tables.profiles.listProfiles().map { it.id }.toMutableList()
        val nodes = tables.rules.listForProfile(profileId)
        val newProfileId = newId()
        val now = tables.nowMs()
        val outboundIdMap = profile.outbounds.associate { it.id to newId() }
        val nodeIdMap = nodes.associate { it.id to newId() }
        val selected = outboundIdMap[profile.selectedOutboundId] ?: outboundIdMap.values.first()
        tables.profiles.upsertProfile(
            ProfileEntity(
                id = newProfileId,
                name = "${profile.name} (копия)",
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
                source = profile.source.name,
                selectedOutboundId = selected,
                // The copy is the user's own config: a subscription refresh must never touch or remove it.
                subscriptionUrl = null,
                lastRefreshEpochMs = null,
                dnsJson = profile.dnsJson, extensionsJson = profile.extensionsJson,
                dnsPolicy = profile.dnsPolicy.name,
                modeOverride = profile.modeOverride,
                canvasLayout = TransferCodec.remapCanvasLayout(profile.canvasLayout, nodeIdMap),
            ),
        )
        tables.outbounds.upsertAll(
            profile.outbounds.map { outbound ->
                outbound.copy(id = outboundIdMap.getValue(outbound.id)).toEntity(newProfileId)
            },
        )
        tables.rules.upsertAll(
            nodes.map { node ->
                node.copy(
                    id = nodeIdMap.getValue(node.id),
                    profileId = newProfileId,
                    parentId = TransferCodec.remapParentId(node.parentId, nodeIdMap),
                )
            },
        )
        val folder = tables.libraryGroups().singleOrNull { profileId in it.profileIds }
        val owned = SubscriptionFolders.owned(profile.subscriptionUrl) || SubscriptionFolders.owned(folder?.subscriptionUrl)
        if (folder != null && !owned) {
            val members = folder.profileIds.toMutableList()
            members.add(members.indexOf(profileId) + 1, newProfileId)
            val labels = folder.connection.countries.toMutableMap()
            labels[profileId]?.let { labels[newProfileId] = it }
            tables.writeMembers(folder, members, labels)
        }
        order.add(if (owned) order.size else order.indexOf(profileId) + 1, newProfileId)
        reorderProfiles(order)
        newProfileId
    }
}
