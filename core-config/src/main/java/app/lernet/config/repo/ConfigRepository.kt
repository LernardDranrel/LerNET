package app.lernet.config.repo

import app.lernet.config.model.FolderConnection

import app.lernet.config.db.GroupDao
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.db.GroupEntity
import app.lernet.config.db.GroupMemberDao
import app.lernet.config.db.GroupMemberEntity
import app.lernet.config.db.OutboundDao
import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileDao
import app.lernet.config.db.ProfileEntity
import app.lernet.config.db.RuleNodeDao
import app.lernet.config.db.RuleNodeEntity
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.parse.newId
import app.lernet.config.subscription.FolderView
import app.lernet.config.subscription.RefreshPlan
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionFolders
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import androidx.room.withTransaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class EditorRevision(val outboundJson: String, val dnsJson: String?, val dnsPolicy: DnsPolicy, val extensionsJson: String?)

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

class DeletedProfile internal constructor(
    internal val profile: ProfileEntity,
    internal val outbounds: List<OutboundEntity>,
    internal val rules: List<RuleNodeEntity>,
    internal val memberships: List<GroupMemberEntity>,
) {
    val name: String get() = profile.name
}

class ConfigRepository(
    private val profileDao: ProfileDao,
    private val outboundDao: OutboundDao,
    private val ruleNodeDao: RuleNodeDao,
    private val groupDao: GroupDao,
    private val groupMemberDao: GroupMemberDao,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val database: LerNetDatabase? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val profiles: Flow<List<Profile>> =
        combine(profileDao.observeProfiles(), outboundDao.observeAll()) { profiles, outbounds ->
            val byProfile = outbounds.groupBy { it.profileId }
            profiles.map { it.toModel(byProfile[it.id].orEmpty()) }
        }

    val groups: Flow<List<Group>> =
        combine(
            groupDao.observeGroups(),
            groupMemberDao.observeMembers(),
            ruleNodeDao.observeAll(),
        ) { groups, members, nodes ->
            val byGroup = members.groupBy { it.groupId }
            val routeOwners = nodes.map { it.profileId }.toSet()
            groups.map { group ->
                val ownerId = RouteOwners.group(group.id)
                Group(
                    id = group.id,
                    name = group.name,
                    profileIds = byGroup[group.id].orEmpty().sortedBy { it.sortIndex }.map { it.profileId },
                    canvasLayout = group.canvasLayout,
                    hasRoutes = ownerId in routeOwners,
                    autoFailover = group.autoFailover,
                    subscriptionUrl = group.subscriptionUrl,
                    connection = FolderConnection.decode(group.connectionJson),
                )
            }
        }

    val ruleNodes: Flow<List<RuleNodeRecord>> = ruleNodeDao.observeAll().combine(profileDao.observeProfiles()) { nodes, _ ->
        nodes.map { it.toRecord() }
    }

    suspend fun exportTransfer(groupId: String? = null, selectedProfileId: String? = null, selectedFolderId: String? = null): String {
        return if (database != null) database.withTransaction { exportTransferSnapshot(groupId, selectedProfileId, selectedFolderId) }
        else exportTransferSnapshot(groupId, selectedProfileId, selectedFolderId)
    }

    private suspend fun exportTransferSnapshot(groupId: String?, selectedProfileId: String?, selectedFolderId: String?): String {
        val allProfiles = profileDao.listProfiles().map { profile -> profile.toModel(outboundDao.listForProfile(profile.id)) }
        val allRules = ruleNodeDao.listAll().map { it.toRecord() }
        val allGroups = groupDao.listGroups().sortedWith(compareBy<GroupEntity> { it.sortIndex }.thenBy { it.name }).map { group ->
            Group(group.id, group.name, groupMemberDao.listForGroup(group.id).map { it.profileId },
                group.canvasLayout, allRules.any { it.profileId == RouteOwners.group(group.id) }, group.autoFailover,
                group.subscriptionUrl, FolderConnection.decode(group.connectionJson))
        }
        val chosenGroups = if (groupId == null) allGroups else listOf(allGroups.firstOrNull { it.id == groupId }
            ?: error("Папка не найдена"))
        val chosenProfiles = if (groupId == null) allProfiles else allProfiles.filter { it.id in chosenGroups.single().profileIds }
        val ids = chosenProfiles.mapTo(HashSet()) { it.id }
        val owners = ids + chosenGroups.map { RouteOwners.group(it.id) }.toSet()
        val chosenRules = allRules.filter { it.profileId in owners }
        val layouts = chosenProfiles.associate { it.id to it.canvasLayout } +
            chosenGroups.associate { RouteOwners.group(it.id) to it.canvasLayout }
        return TransferCodec.encode(TransferBundle(
            scope = if (groupId == null) "all" else "group",
            groups = chosenGroups.map {
                TransferGroup(it.id, it.name, it.profileIds.filter(ids::contains), it.autoFailover, it.canvasLayout, it.subscriptionUrl,
                    it.connection.copy(countries = it.connection.countries.filterKeys(it.profileIds.toSet()::contains)))
            },
            profiles = chosenProfiles.map { profile -> TransferProfile(
                id = profile.id, name = profile.name, source = profile.source.name,
                outbounds = profile.outbounds.map { TransferOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                selectedOutboundId = profile.selectedOutboundId, dnsJson = profile.dnsJson, extensionsJson = profile.extensionsJson,
                dnsPolicy = profile.dnsPolicy.name, subscriptionUrl = profile.subscriptionUrl,
                canvasLayout = profile.canvasLayout,
                modeOverride = profile.modeOverride,
            ) },
            rules = chosenRules.map { rule -> rule.toTransferRule(
                position = TransferCodec.pointInLayout(layouts[rule.profileId], rule.id),
            ) },
        ).withSelection(selectedProfileId, selectedFolderId))
    }

    /** Commits one external exit atomically, retaining its stable references and rejecting stale editor data. */
    suspend fun saveExternalExit(request: ExternalExitRequest, expected: TransferProfile? = null): TransferProfile {
        val validation = ExternalExitProfiles.validate(request)
        require(validation.isEmpty()) { validation.joinToString("; ") }
        val db = requireNotNull(database) { "External exits require a Room transaction" }
        return db.withTransaction {
            val current = expected?.let { item ->
                val row = profileDao.getProfile(item.id) ?: error("External profile was removed")
                val model = row.toModel(outboundDao.listForProfile(item.id))
                val snapshot = TransferProfile(
                    model.id, model.name, model.source.name,
                    model.outbounds.map { TransferOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                    model.selectedOutboundId, dnsJson = model.dnsJson, extensionsJson = model.extensionsJson, dnsPolicy = model.dnsPolicy.name,
                    modeOverride = model.modeOverride, subscriptionUrl = model.subscriptionUrl, canvasLayout = model.canvasLayout,
                )
                check(snapshot == item) { "External profile changed while editing" }
                val description = ExternalExitProfiles.describe(item) ?: error("Profile is not an editable external exit")
                check(description.kind == request.kind) { "External profile transport must remain unchanged" }
                row
            }
            val prepared = if (expected == null) ExternalExitProfiles.build(request)
            else ExternalExitProfiles.build(request, expected.id, expected.selectedOutboundId, expected)
            val entity = current?.copy(
                name = prepared.name, source = prepared.source, selectedOutboundId = prepared.selectedOutboundId,
                subscriptionUrl = prepared.subscriptionUrl, dnsJson = prepared.dnsJson, extensionsJson = prepared.extensionsJson, dnsPolicy = prepared.dnsPolicy,
                updatedAtEpochMs = nowMs(),
            ) ?: ProfileEntity(
                id = prepared.id, name = prepared.name, source = prepared.source,
                selectedOutboundId = prepared.selectedOutboundId, createdAtEpochMs = nowMs(), updatedAtEpochMs = nowMs(),
                subscriptionUrl = prepared.subscriptionUrl, lastRefreshEpochMs = null,
                dnsJson = prepared.dnsJson, extensionsJson = prepared.extensionsJson, dnsPolicy = prepared.dnsPolicy,
                sortIndex = (profileDao.listProfiles().maxOfOrNull { it.sortIndex } ?: -1) + 1,
            )
            profileDao.upsertProfile(entity)
            outboundDao.upsertAll(prepared.outbounds.map {
                OutboundEntity(it.id, prepared.id, it.tag, it.type, it.singBoxJson)
            })
            prepared
        }
    }

    /** A prepared shared workspace already owns IDs. Replace it atomically without remapping or inventing rules. */
    suspend fun restoreTransferExact(bundle: TransferBundle) {
        TransferCodec.validate(bundle)
        require(bundle.scope == "all") { "Exact workspace restoration requires a complete inventory" }
        val outboundIds = bundle.profiles.flatMap { profile -> profile.outbounds.map { it.id } }
        require(outboundIds.size == outboundIds.distinct().size) { "Prepared workspace has duplicate outbound identities" }
        require(bundle.profiles.all { profile -> ProfileSource.entries.any { it.name == profile.source } }) {
            "Prepared workspace has a noncanonical profile source"
        }
        val db = requireNotNull(database) { "Exact workspace restoration requires a Room transaction" }
        db.withTransaction {
            val previous = profileDao.listProfiles().associateBy { it.id }
            groupDao.listGroups().forEach { deleteGroup(it.id) }
            previous.keys.forEach { deleteProfile(it) }
            bundle.profiles.forEachIndexed { index, item ->
                profileDao.upsertProfile(ProfileEntity(
                    id = item.id, name = item.name, source = item.source,
                    selectedOutboundId = item.selectedOutboundId,
                    createdAtEpochMs = previous[item.id]?.createdAtEpochMs ?: nowMs(), updatedAtEpochMs = nowMs(),
                    subscriptionUrl = item.subscriptionUrl, lastRefreshEpochMs = null,
                    dnsJson = item.dnsJson, extensionsJson = item.extensionsJson, dnsPolicy = item.dnsPolicy, modeOverride = item.modeOverride,
                    canvasLayout = item.canvasLayout, sortIndex = index,
                ))
                outboundDao.upsertAll(item.outbounds.map { outbound ->
                    OutboundEntity(outbound.id, item.id, outbound.tag, outbound.type, outbound.singBoxJson)
                })
            }
            bundle.groups.forEachIndexed { index, item ->
                groupDao.upsertGroup(GroupEntity(item.id, item.name, index, item.canvasLayout, item.autoSwap, item.subscriptionUrl, item.connection.encode()))
                groupMemberDao.upsertAll(item.profileIds.mapIndexed { position, id -> GroupMemberEntity(item.id, id, position) })
            }
            ruleNodeDao.upsertAll(bundle.rules.map { item ->
                RuleNodeRecord(
                    id = item.id, profileId = item.ownerId, parentId = item.parentId,
                    enabled = item.enabled, sortIndex = item.sortIndex, action = item.action,
                    apps = item.apps, domains = item.domains, domainSuffixes = item.domainSuffixes,
                    ipCidrs = item.ipCidrs, geoip = item.geoip, pipeName = item.pipeName,
                    title = item.title, processes = item.processes, blocksJson = item.blocksJson,
                ).toEntity()
            })
            adoptAllSubscriptions()
        }
    }

    /** Validates first, then imports a copy in one Room transaction. Existing data is untouched. */
    suspend fun importTransfer(raw: String, defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        onInitialSelection: suspend (String, String?) -> Unit = { _, _ -> }): TransferBundle {
        val bundle = TransferCodec.decode(raw)
        var initialSelection: Pair<String, String?>? = null
        val operation: suspend () -> Unit = {
            val previousOrder = profileDao.listProfiles().map { it.id }
            val groupIds = bundle.groups.associate { it.id to newId() }
            val profileIds = bundle.profiles.associate { it.id to newId() }
            if (previousOrder.isEmpty()) bundle.selectedProfileId?.let {
                initialSelection = profileIds.getValue(it) to bundle.selectedFolderId?.let(groupIds::getValue)
            }
            val ruleIds = bundle.rules.associate { it.id to newId() }
            val ownerIds = TransferCodec.remapOwnerIds(profileIds, groupIds)
            bundle.profiles.forEach { item ->
                val outboundIds = item.outbounds.associate { it.id to newId() }
                restoreProfile(Profile(
                    id = profileIds.getValue(item.id), name = item.name,
                    createdAtEpochMs = nowMs(), updatedAtEpochMs = nowMs(),
                    source = ProfileSource.entries.firstOrNull { it.name == item.source } ?: ProfileSource.JSON_PASTE,
                    selectedOutboundId = outboundIds.getValue(item.selectedOutboundId),
                    outbounds = item.outbounds.map { NormalizedOutbound(outboundIds.getValue(it.id), it.tag, it.type, it.singBoxJson) },
                    subscriptionUrl = item.subscriptionUrl, lastRefreshEpochMs = null,
                    dnsJson = item.dnsJson, extensionsJson = item.extensionsJson,
                    dnsPolicy = if (item.dnsPolicy == "SYSTEM") defaultDnsPolicy else DnsPolicy.fromStorage(item.dnsPolicy),
                    canvasLayout = TransferCodec.remapCanvasLayout(item.canvasLayout, ruleIds)
                        ?: TransferCodec.layoutFromPositions(bundle.rules.filter { it.ownerId == item.id }, ruleIds),
                    modeOverride = item.modeOverride,
                ), emptyList())
            }
            bundle.groups.forEach { item ->
                val id = groupIds.getValue(item.id)
                upsertGroup(item.name, id, item.subscriptionUrl)
                setFolderConnection(id, item.autoSwap, item.connection.remap(profileIds).withoutBoostConsent())
                setGroupMembers(id, item.profileIds.map(profileIds::getValue))
                (TransferCodec.remapCanvasLayout(item.canvasLayout, ruleIds)
                    ?: TransferCodec.layoutFromPositions(bundle.rules.filter { it.ownerId == RouteOwners.group(item.id) }, ruleIds))
                    ?.let { writeCanvasLayout(RouteOwners.group(id), it) }
            }
            val remappedRules = bundle.rules.map { rule ->
                RuleNodeRecord(
                    id = ruleIds.getValue(rule.id),
                    profileId = ownerIds.getValue(rule.ownerId),
                    parentId = TransferCodec.remapParentId(rule.parentId, ruleIds), enabled = rule.enabled,
                    sortIndex = rule.sortIndex, action = rule.action.lowercase(),
                    apps = rule.apps, domains = rule.domains, domainSuffixes = rule.domainSuffixes,
                    processes = rule.processes,
                    ipCidrs = rule.ipCidrs, geoip = rule.geoip, pipeName = rule.pipeName,
                    blocksJson = rule.androidConditionsJson(), title = rule.title,
                )
            }
            remappedRules.groupBy { it.profileId }.forEach { (owner, nodes) -> replaceRuleNodes(owner, nodes) }
            bundle.profiles.forEach { item ->
                val id = profileIds.getValue(item.id)
                if (remappedRules.none { it.profileId == id }) ensureDefaultElse(id)
            }
            reorderProfiles(previousOrder + bundle.profiles.map { profileIds.getValue(it.id) })
            adoptAllSubscriptions()
        }
        if (database != null) database.withTransaction { operation() } else operation()
        initialSelection?.let { (profile, folder) -> onInitialSelection(profile, folder) }
        return bundle
    }

    suspend fun importDrafts(drafts: List<ImportedProfileDraft>, defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT): List<String> {
        val ids = mutableListOf<String>()
        drafts.forEach { draft ->
            ids += insertDraft(draft, defaultDnsPolicy)
        }
        return ids
    }

    suspend fun insertDraft(draft: ImportedProfileDraft, defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT): String {
        val id = newId()
        val now = nowMs()
        profileDao.upsertProfile(
            ProfileEntity(
                id = id,
                name = draft.name,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
                source = draft.source.name,
                selectedOutboundId = draft.selectedOutboundId,
                subscriptionUrl = draft.subscriptionUrl,
                lastRefreshEpochMs = if (draft.subscriptionUrl != null) now else null,
                dnsJson = draft.dnsJson, extensionsJson = draft.extensionsJson,
                dnsPolicy = defaultDnsPolicy.name,
            ),
        )
        outboundDao.upsertAll(draft.outbounds.map { it.toEntity(id) })
        ruleNodeDao.upsertAll(listOf(defaultCatchAll(id)))
        return id
    }

    /** Subscription addresses the saved configs came from. */
    suspend fun subscriptionUrls(): Set<String> =
        profileDao.listProfiles().mapNotNullTo(mutableSetOf()) { it.subscriptionUrl?.takeIf(String::isNotBlank) }

    /** Configs of one subscription as the refresh planner sees them. */
    suspend fun subscribedConfigs(url: String): List<SubscribedConfig> =
        profileDao.listProfiles().filter { it.subscriptionUrl == url }.map { entity ->
            SubscribedConfig(
                id = entity.id,
                name = entity.name,
                outbounds = outboundDao.listForProfile(entity.id).map {
                    NormalizedOutbound(id = it.id, tag = it.tag, type = it.type, singBoxJson = it.singBoxJson)
                },
                selectedOutboundId = entity.selectedOutboundId,
                extensionsJson = entity.extensionsJson,
            )
        }

    /**
     * Save a subscription refresh. Matched configs keep their id and take the remote name and server data.
     * The subscription folder then holds exactly the configs that still carry [url].
     * Returns the ids of added configs, in plan order.
     */
    suspend fun applySubscriptionPlan(
        url: String,
        plan: RefreshPlan,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
    ): List<String> {
        val added = mutableListOf<String>()
        val operation: suspend () -> Unit = {
            val now = nowMs()
            plan.updates.forEach { update ->
                val entity = profileDao.getProfile(update.id) ?: return@forEach
                outboundDao.deleteForProfile(update.id)
                outboundDao.upsertAll(update.outbounds.map { it.toEntity(update.id) })
                profileDao.updateProfile(
                    entity.copy(
                        name = update.name ?: entity.name,
                        selectedOutboundId = update.selectedOutboundId,
                        extensionsJson = update.extensionsJson,
                        lastRefreshEpochMs = now,
                        updatedAtEpochMs = now,
                    ),
                )
            }
            plan.adds.forEach { draft -> added += insertDraft(draft.copy(subscriptionUrl = url), defaultDnsPolicy) }
            plan.removes.forEach { eraseProfile(it) }
            adoptSubscription(url)
        }
        if (database != null) database.withTransaction { operation() } else operation()
        return added
    }

    /** Gather every subscription that still has configs into its own folder. Safe to call more than once. */
    suspend fun adoptAllSubscriptions() {
        subscriptionUrls().forEach { adoptSubscription(it) }
    }

    /**
     * Make sure [url] has one folder and that folder's members are exactly the profiles that carry [url].
     * Returns the folder id, or null when the subscription has no configs and no folder yet.
     */
    suspend fun adoptSubscription(url: String): String? {
        val ids = profileDao.listProfiles().filter { it.subscriptionUrl == url }.map { it.id }
        val folders = groupDao.listGroups().map { group ->
            FolderView(
                group.id,
                group.name,
                groupMemberDao.listForGroup(group.id).sortedBy { it.sortIndex }.map { it.profileId },
                group.subscriptionUrl,
            )
        }
        if (ids.isEmpty()) {
            val marked = folders.firstOrNull { it.subscriptionUrl == url } ?: return null
            setGroupMembers(marked.id, emptyList())
            return marked.id
        }
        val plan = SubscriptionFolders.adopt(url, ids, folders)
        val folderId = if (plan.create) {
            val id = newId()
            val next = (groupDao.listGroups().maxOfOrNull { it.sortIndex } ?: -1) + 1
            groupDao.upsertGroup(GroupEntity(id = id, name = plan.name, sortIndex = next, subscriptionUrl = url))
            id
        } else {
            val id = requireNotNull(plan.folderId)
            val existing = groupDao.listGroups().first { it.id == id }
            groupDao.upsertGroup(existing.copy(subscriptionUrl = url))
            id
        }
        setGroupMembers(folderId, plan.memberIds)
        return folderId
    }

    suspend fun getProfile(id: String): Profile? {
        val entity = profileDao.getProfile(id) ?: return null
        return entity.toModel(outboundDao.listForProfile(id))
    }

    suspend fun renameProfile(profileId: String, name: String) {
        val profile = profileDao.getProfile(profileId) ?: return
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        profileDao.updateProfile(profile.copy(name = name, updatedAtEpochMs = nowMs()))
    }

    suspend fun setModeOverride(profileId: String, mode: String?) {
        require(mode == null || mode == "FULL_VPN" || mode == "PROXY")
        val profile = profileDao.getProfile(profileId) ?: return
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        profileDao.updateProfile(profile.copy(modeOverride = mode, updatedAtEpochMs = nowMs()))
    }

    suspend fun reorderProfiles(orderedIds: List<String>) {
        val rows = profileDao.listProfiles().associateBy { it.id }
        profileDao.updateProfileOrder(orderedIds.mapIndexedNotNull { index, id ->
            rows[id]?.copy(sortIndex = index + 1)
        })
    }

    suspend fun restoreProfile(profile: Profile, nodes: List<RuleNodeRecord>) {
        profileDao.upsertProfile(
            ProfileEntity(
                id = profile.id,
                name = profile.name,
                createdAtEpochMs = profile.createdAtEpochMs,
                updatedAtEpochMs = nowMs(),
                source = profile.source.name,
                selectedOutboundId = profile.selectedOutboundId,
                subscriptionUrl = profile.subscriptionUrl,
                lastRefreshEpochMs = profile.lastRefreshEpochMs,
                dnsJson = profile.dnsJson, extensionsJson = profile.extensionsJson,
                dnsPolicy = profile.dnsPolicy.name,
                canvasLayout = profile.canvasLayout,
                modeOverride = profile.modeOverride,
            ),
        )
        outboundDao.upsertAll(profile.outbounds.map { it.toEntity(profile.id) })
        if (nodes.isNotEmpty()) {
            ruleNodeDao.upsertAll(nodes.map { it.toEntity() })
        }
    }

    /** False when [profileId] belongs to a subscription: those configs leave only with the folder or a refresh. */
    suspend fun deleteProfile(profileId: String): Boolean {
        val profile = profileDao.getProfile(profileId) ?: return false
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return false
        eraseProfile(profileId)
        return true
    }

    suspend fun deleteForUndo(profileId: String): DeletedProfile? = requireNotNull(database).withTransaction {
        val profile = profileDao.getProfile(profileId) ?: return@withTransaction null
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@withTransaction null
        val deleted = DeletedProfile(profile, outboundDao.listForProfile(profileId),
            ruleNodeDao.listForProfile(profileId), groupMemberDao.listForProfile(profileId))
        eraseProfile(profileId)
        deleted
    }

    suspend fun undoDelete(deleted: DeletedProfile) = requireNotNull(database).withTransaction {
        val id = deleted.profile.id
        if (profileDao.getProfile(id) != null) return@withTransaction
        profileDao.upsertProfile(deleted.profile)
        outboundDao.upsertAll(deleted.outbounds)
        ruleNodeDao.upsertAll(deleted.rules)
        val editableFolders = groupDao.listGroups().filterNot { SubscriptionFolders.owned(it.subscriptionUrl) }.map { it.id }.toSet()
        for (membership in deleted.memberships.filter { it.groupId in editableFolders }) {
            val current = groupMemberDao.listForGroup(membership.groupId).toMutableList()
            val position = current.indexOfFirst { it.sortIndex >= membership.sortIndex }
            current.add(if (position < 0) current.size else position, membership)
            groupMemberDao.replaceMembers(membership.groupId, current.mapIndexed { index, member -> member.copy(sortIndex = index) })
        }
    }

    private suspend fun eraseProfile(profileId: String) {
        outboundDao.deleteForProfile(profileId)
        ruleNodeDao.deleteForProfile(profileId)
        groupMemberDao.deleteForProfile(profileId)
        profileDao.deleteProfile(profileId)
    }

    suspend fun duplicateProfile(profileId: String): String? {
        val profile = getProfile(profileId) ?: return null
        val nodes = ruleNodeDao.listForProfile(profileId)
        val newProfileId = newId()
        val now = nowMs()
        val outboundIdMap = profile.outbounds.associate { it.id to newId() }
        val nodeIdMap = nodes.associate { it.id to newId() }
        val selected = outboundIdMap[profile.selectedOutboundId] ?: outboundIdMap.values.first()
        profileDao.upsertProfile(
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
        outboundDao.upsertAll(
            profile.outbounds.map { outbound ->
                outbound.copy(id = outboundIdMap.getValue(outbound.id)).toEntity(newProfileId)
            },
        )
        ruleNodeDao.upsertAll(
            nodes.map { node ->
                node.copy(
                    id = nodeIdMap.getValue(node.id),
                    profileId = newProfileId,
                    parentId = TransferCodec.remapParentId(node.parentId, nodeIdMap),
                )
            },
        )
        return newProfileId
    }

    suspend fun listRuleNodes(ownerId: String): List<RuleNodeRecord> =
        ruleNodeDao.listForProfile(ownerId).map { it.toRecord() }

    /** Rules and their canvas layout belong to the same saved editor revision. */
    suspend fun saveEditedRoutes(ownerId: String, nodes: List<RuleNodeRecord>, layout: String) {
        requireNotNull(database).withTransaction {
            val groupId = RouteOwners.groupIdOf(ownerId)
            if (groupId == null) {
                val profile = checkNotNull(profileDao.getProfile(ownerId))
                check(!SubscriptionFolders.owned(profile.subscriptionUrl))
            } else {
                check(groupDao.listGroups().any { it.id == groupId })
            }
            replaceRuleNodes(ownerId, nodes)
            writeCanvasLayout(ownerId, layout)
        }
    }

    suspend fun writeCanvasLayout(ownerId: String, json: String) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId != null) {
            val group = groupDao.listGroups().firstOrNull { it.id == groupId } ?: return
            groupDao.upsertGroup(group.copy(canvasLayout = json))
            return
        }
        val profile = profileDao.getProfile(ownerId) ?: return
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        profileDao.updateProfile(profile.copy(canvasLayout = json))
    }

    suspend fun replaceRuleNodes(ownerId: String, nodes: List<RuleNodeRecord>) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId == null) {
            val profile = profileDao.getProfile(ownerId) ?: return
            if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        }
        ruleNodeDao.deleteForProfile(ownerId)
        val stamped = nodes.map { it.copy(profileId = ownerId) }
        ruleNodeDao.upsertAll(stamped.map { it.toEntity() })
        if (groupId != null) return
        val profile = profileDao.getProfile(ownerId) ?: return
        profileDao.updateProfile(profile.copy(updatedAtEpochMs = nowMs()))
    }

    /** A folder owns routing for all its profiles, including before custom rules are added. */
    suspend fun routingOwnerForProfile(profileId: String): Pair<String, Group?> {
        val groups = groupDao.listGroups()
        for (group in groups.sortedBy { it.sortIndex }) {
            val profileIds = groupMemberDao.listForGroup(group.id).sortedBy { it.sortIndex }.map { it.profileId }
            if (profileId !in profileIds) continue
            val ownerId = RouteOwners.group(group.id)
            return ownerId to Group(
                id = group.id,
                name = group.name,
                profileIds = profileIds,
                canvasLayout = group.canvasLayout,
                hasRoutes = true,
                autoFailover = group.autoFailover,
                subscriptionUrl = group.subscriptionUrl,
            )
        }
        return profileId to null
    }

    /** New tree: one root «Иначе» on the auto pipe. Existing trees are left alone. */
    suspend fun ensureDefaultElse(ownerId: String): List<RuleNodeRecord> {
        val existing = listRuleNodes(ownerId)
        if (existing.isNotEmpty()) return existing
        val seed = defaultCatchAll(ownerId)
        ruleNodeDao.upsertAll(listOf(seed))
        return listOf(seed.toRecord())
    }

    suspend fun readCanvasLayout(ownerId: String): String? {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId != null) {
            return groupDao.listGroups().firstOrNull { it.id == groupId }?.canvasLayout
        }
        return profileDao.getProfile(ownerId)?.canvasLayout
    }

    suspend fun ownerDisplayName(ownerId: String): String {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId != null) {
            return groupDao.listGroups().firstOrNull { it.id == groupId }?.name.orEmpty()
        }
        return profileDao.getProfile(ownerId)?.name.orEmpty()
    }

    suspend fun upsertGroup(name: String, id: String = newId(), subscriptionUrl: String? = null): String {
        val next = (groupDao.listGroups().maxOfOrNull { it.sortIndex } ?: -1) + 1
        groupDao.upsertGroup(GroupEntity(id = id, name = name.trim(), sortIndex = next, subscriptionUrl = subscriptionUrl))
        return id
    }

    suspend fun renameGroup(id: String, name: String) {
        val existing = groupDao.listGroups().firstOrNull { it.id == id } ?: return
        groupDao.upsertGroup(existing.copy(name = name.trim()))
    }

    suspend fun setGroupAutoFailover(id: String, enabled: Boolean) {
        val existing = groupDao.listGroups().firstOrNull { it.id == id } ?: return
        groupDao.upsertGroup(existing.copy(autoFailover = enabled))
    }

    suspend fun setFolderConnection(id: String, autoSwap: Boolean, connection: FolderConnection) {
        val existing = groupDao.listGroups().firstOrNull { it.id == id } ?: return
        groupDao.upsertGroup(existing.copy(autoFailover = autoSwap, connectionJson = connection.encode()))
    }

    suspend fun reorderGroups(orderedIds: List<String>) {
        val existing = groupDao.listGroups().associateBy { it.id }
        orderedIds.forEachIndexed { index, id ->
            val row = existing[id] ?: return@forEachIndexed
            groupDao.upsertGroup(row.copy(sortIndex = index))
        }
    }

    suspend fun replaceAllMemberships(groups: List<Group>) {
        val profiles = profileDao.listProfiles().associateBy { it.id }
        val stored = groupDao.listGroups().associateBy { it.id }
        val current = stored.keys.associateWith { id ->
            groupMemberDao.listForGroup(id).sortedBy { it.sortIndex }.map { it.profileId }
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
        groupMemberDao.replaceAllGroupMembers(sanitized.map { it.id }, rows)
    }

    suspend fun deleteGroup(id: String) {
        val existing = groupDao.listGroups().firstOrNull { it.id == id } ?: return
        if (SubscriptionFolders.owned(existing.subscriptionUrl)) {
            val members = groupMemberDao.listForGroup(id).map { it.profileId }
            val byUrl = profileDao.listProfiles().filter { it.subscriptionUrl == existing.subscriptionUrl }.map { it.id }
            (members + byUrl).distinct().forEach { eraseProfile(it) }
        } else {
            groupMemberDao.deleteForGroup(id)
        }
        ruleNodeDao.deleteForProfile(RouteOwners.group(id))
        groupDao.deleteGroup(id)
    }

    suspend fun setGroupMembers(groupId: String, profileIds: List<String>) {
        profileIds.forEach { profileId -> groupMemberDao.deleteForProfile(profileId) }
        groupMemberDao.replaceMembers(
            groupId,
            profileIds.mapIndexed { index, profileId ->
                GroupMemberEntity(groupId = groupId, profileId = profileId, sortIndex = index)
            },
        )
    }

    private fun defaultCatchAll(profileId: String): RuleNodeEntity =
        RuleNodeEntity(
            id = newId(),
            profileId = profileId,
            parentId = null,
            enabled = true,
            sortIndex = 0,
            action = "proxy",
            appsJson = "[]",
            domainsJson = "[]",
            suffixesJson = "[]",
            cidrsJson = "[]",
            geoipJson = "[]",
        )

    private fun ProfileEntity.toModel(outbounds: List<OutboundEntity>): Profile =
        Profile(
            id = id,
            name = name,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
            source = ProfileSource.fromStorage(source),
            selectedOutboundId = selectedOutboundId,
            outbounds = outbounds.map {
                NormalizedOutbound(id = it.id, tag = it.tag, type = it.type, singBoxJson = it.singBoxJson)
            },
            subscriptionUrl = subscriptionUrl,
            lastRefreshEpochMs = lastRefreshEpochMs,
            dnsJson = dnsJson, extensionsJson = extensionsJson,
            dnsPolicy = DnsPolicy.fromStorage(dnsPolicy),
            canvasLayout = canvasLayout,
            modeOverride = modeOverride,
        )

    suspend fun saveEditor(
        profileId: String, outboundId: String, singBoxJson: String, dnsJson: String?, dnsPolicy: DnsPolicy,
        extensions: String? = null, expected: EditorRevision? = null,
    ) {
        val commit: suspend () -> Unit = {
            val profile = checkNotNull(profileDao.getProfile(profileId)) { "Конфиг уже удалён." }
            check(!SubscriptionFolders.owned(profile.subscriptionUrl)) { "Конфиг подписки доступен для чтения." }
            val outbound = checkNotNull(outboundDao.listForProfile(profileId).firstOrNull { it.id == outboundId }) { "Выход профиля изменился." }
            val revision = EditorRevision(outbound.singBoxJson, profile.dnsJson, DnsPolicy.fromStorage(profile.dnsPolicy), profile.extensionsJson)
            check(expected == null || profile.selectedOutboundId == outboundId && expected == revision) { "Конфиг изменился во время редактирования." }
            val metadata = if (extensions == null) profile.extensionsJson else app.lernet.config.model.ProfileExtensions.stored(extensions)
            outboundDao.upsertAll(listOf(outbound.copy(singBoxJson = singBoxJson)))
            profileDao.updateProfile(profile.copy(dnsJson = dnsJson, dnsPolicy = dnsPolicy.name,
                extensionsJson = metadata, updatedAtEpochMs = nowMs()))
        }
        if (database == null) commit() else database.withTransaction { commit() }
    }

    private fun NormalizedOutbound.toEntity(profileId: String): OutboundEntity =
        OutboundEntity(id = id, profileId = profileId, tag = tag, type = type, singBoxJson = singBoxJson)

    private fun RuleNodeEntity.toRecord(): RuleNodeRecord =
        RuleNodeRecord(
            id = id,
            profileId = profileId,
            parentId = parentId,
            enabled = enabled,
            sortIndex = sortIndex,
            action = action,
            apps = decodeList(appsJson),
            domains = decodeList(domainsJson),
            domainSuffixes = decodeList(suffixesJson),
            ipCidrs = decodeList(cidrsJson),
            geoip = decodeList(geoipJson),
            pipeName = pipeName,
            blocksJson = blocksJson,
            title = title,
            processes = decodeList(processesJson),
        )

    private fun RuleNodeRecord.toEntity(): RuleNodeEntity =
        RuleNodeEntity(
            id = id,
            profileId = profileId,
            parentId = parentId,
            enabled = enabled,
            sortIndex = sortIndex,
            action = action,
            appsJson = encodeList(apps),
            domainsJson = encodeList(domains),
            suffixesJson = encodeList(domainSuffixes),
            cidrsJson = encodeList(ipCidrs),
            geoipJson = encodeList(geoip),
            pipeName = pipeName,
            blocksJson = blocksJson,
            title = title,
            processesJson = encodeList(processes),
        )

    private fun decodeList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return emptyList()
        return element.mapNotNull { it.jsonPrimitive.contentOrNull }
    }

    private fun encodeList(values: List<String>): String =
        JsonArray(values.map { JsonPrimitive(it) }).toString()
}
