package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.db.GroupDao
import app.lernet.config.db.GroupEntity
import app.lernet.config.db.GroupMemberDao
import app.lernet.config.db.GroupMemberEntity
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.db.OutboundDao
import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileDao
import app.lernet.config.db.ProfileEntity
import app.lernet.config.db.RuleNodeDao
import app.lernet.config.db.RuleNodeEntity
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryMove
import app.lernet.config.model.LibraryPlacement
import app.lernet.config.model.LibraryPosition
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.parse.newId
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.subscription.FolderView
import app.lernet.config.subscription.RefreshPlan
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.ArchiveReview
import app.lernet.config.transfer.TransferBoard
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.detachSubscriptions
import app.lernet.config.transfer.newLibraryCopy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

class EditorConflictException : IllegalStateException("Конфиг изменился во время редактирования.")

class RouteEditConflict : IllegalStateException("Схема изменилась во время редактирования.")

class ImportFolderUnavailable : IllegalStateException("Папка больше недоступна. Выберите другую папку.")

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

/** All tables from one committed revision. Never log the credentials, URLs or policy selectors. */
data class LibrarySnapshot(
    val profiles: List<Profile>,
    val groups: List<Group>,
    val rules: List<RuleNodeRecord>,
) {
    override fun toString() = "LibrarySnapshot(profiles=${profiles.size}, groups=${groups.size}, rules=${rules.size})"
}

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

    /**
     * Room can invalidate profiles, exits and membership together. Combining separate queries could
     * briefly show an empty cassette or apply a Boost plan made from two different library revisions.
     */
    fun observeLibrary(): Flow<LibrarySnapshot> = if (database == null) {
        combine(profiles, groups, ruleNodes, ::LibrarySnapshot)
    } else {
        database.invalidationTracker.createFlow("profiles", "outbounds", "rule_nodes", "groups", "group_members")
            .conflate().map { readLibrary() }
    }

    suspend fun readLibrary(): LibrarySnapshot {
        suspend fun read(): LibrarySnapshot {
            val outbounds = outboundDao.listAll().groupBy { it.profileId }
            val profiles = profileDao.listProfiles().map { it.toModel(outbounds[it.id].orEmpty()) }
            val rules = ruleNodeDao.listAll().map { it.toRecord() }
            val owners = rules.mapTo(HashSet()) { it.profileId }
            val members = groupMemberDao.listAll().groupBy({ it.groupId }, { it.profileId })
            val groups = groupDao.listGroups().map { group ->
                Group(
                    group.id, group.name, members[group.id].orEmpty(), group.canvasLayout,
                    RouteOwners.group(group.id) in owners, group.autoFailover, group.subscriptionUrl,
                    FolderConnection.decode(group.connectionJson)
                )
            }
            return LibrarySnapshot(profiles, groups, rules)
        }
        return if (database == null) read() else database.withTransaction { read() }
    }

    suspend fun exportTransfer(groupId: String? = null, selectedProfileId: String? = null, selectedFolderId: String? = null): String =
        TransferCodec.encode(exportBundle(groupId, selectedProfileId, selectedFolderId))

    suspend fun exportBundle(
        groupId: String? = null,
        selectedProfileId: String? = null,
        selectedFolderId: String? = null,
        expected: LibrarySnapshot? = null,
    ): TransferBundle {
        val library = readLibrary()
        check(expected == null || expected == library) { ArchiveOptions.CHANGED }
        val (allProfiles, allGroups, allRules) = library
        val chosenGroups = if (groupId == null) {
            allGroups
        } else {
            listOf(
                allGroups.firstOrNull { it.id == groupId }
                    ?: error("Папка не найдена")
            )
        }
        val memberIds = if (groupId == null) null else chosenGroups.single().profileIds.toHashSet()
        val chosenProfiles = if (memberIds == null) allProfiles else allProfiles.filter { it.id in memberIds }
        val ids = chosenProfiles.mapTo(HashSet()) { it.id }
        val owners = ids + chosenGroups.map { RouteOwners.group(it.id) }.toSet()
        val chosenRules = allRules.filter { it.profileId in owners }
        val layouts = chosenProfiles.associate { it.id to it.canvasLayout } +
            chosenGroups.associate { RouteOwners.group(it.id) to it.canvasLayout }
        val positions = TransferBoard.ruleIndex(layouts)
        return TransferBundle(
            scope = if (groupId == null) "all" else "group",
            groups = chosenGroups.map {
                TransferGroup(
                    it.id, it.name, it.profileIds.filter(ids::contains), it.autoFailover, it.canvasLayout, it.subscriptionUrl,
                    it.connection.copy(countries = it.connection.countries.filterKeys(it.profileIds.toSet()::contains))
                )
            },
            profiles = chosenProfiles.map { profile ->
                TransferProfile(
                    id = profile.id, name = profile.name, source = profile.source.name,
                    outbounds = profile.outbounds.map { TransferOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                    selectedOutboundId = profile.selectedOutboundId, dnsJson = profile.dnsJson, extensionsJson = profile.extensionsJson,
                    dnsPolicy = profile.dnsPolicy.name, subscriptionUrl = profile.subscriptionUrl,
                    canvasLayout = profile.canvasLayout,
                    modeOverride = profile.modeOverride,
                )
            },
            rules = chosenRules.map { rule ->
                rule.toTransferRule(
                    position = positions[rule.profileId]?.point(rule.id),
                )
            },
        ).withSelection(selectedProfileId, selectedFolderId)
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
                updatedAtEpochMs = nowMs(),
            ) ?: ProfileEntity(
                id = prepared.id, name = prepared.name, source = prepared.source,
                selectedOutboundId = prepared.selectedOutboundId, createdAtEpochMs = nowMs(), updatedAtEpochMs = nowMs(),
                subscriptionUrl = prepared.subscriptionUrl, lastRefreshEpochMs = null,
                dnsJson = prepared.dnsJson, extensionsJson = prepared.extensionsJson, dnsPolicy = prepared.dnsPolicy,
                sortIndex = nextProfilePosition(),
            )
            profileDao.upsertProfile(entity)
            outboundDao.upsertAll(
                prepared.outbounds.map {
                    OutboundEntity(it.id, prepared.id, it.tag, it.type, it.singBoxJson)
                }
            )
            prepared
        }
    }

    /** Workspace IDs are already assigned. Appending must preserve every local Room row and timestamp. */
    suspend fun restoreTransferExact(
        bundle: TransferBundle,
        expected: TransferBundle? = null,
        replace: Boolean = true,
    ) {
        validateWorkspace(bundle)
        val db = requireNotNull(database) { "Exact workspace restoration requires a Room transaction" }
        val additions = if (replace) bundle else additionsTo(requireNotNull(expected), bundle)
        db.withTransaction {
            if (expected != null && exportBundle() != expected.withSelection(null, null)) throw ImportSourceChanged()
            installWorkspace(additions, profileDao.listProfiles(), groupDao.listGroups(), replace)
        }
    }

    private suspend fun installWorkspace(
        additions: TransferBundle,
        existing: List<ProfileEntity>,
        folders: List<GroupEntity>,
        replace: Boolean,
    ) {
        val firstProfile = nextPosition(replace, existing.maxOfOrNull { it.sortIndex }, additions.profiles.size)
        val firstFolder = nextPosition(replace, folders.maxOfOrNull { it.sortIndex }, additions.groups.size)
        if (replace) {
            folders.forEach { eraseGroup(it) }
            existing.forEach { eraseProfile(it.id) }
        }
        val previous = if (replace) existing.associateBy { it.id } else emptyMap()
        insertWorkspace(additions, previous, firstProfile, firstFolder)
        additions.profiles.mapNotNull { it.subscriptionUrl?.takeIf(String::isNotBlank) }.distinct().forEach {
            adoptSubscription(it)
        }
    }

    private suspend fun nextProfilePosition(count: Int = 1): Int =
        nextPosition(false, profileDao.listProfiles().maxOfOrNull { it.sortIndex }, count)

    private suspend fun nextGroupPosition(): Int =
        nextPosition(false, groupDao.listGroups().maxOfOrNull { it.sortIndex }, 1)

    private fun nextPosition(replace: Boolean, last: Int?, count: Int): Int {
        if (replace || count == 0 || last == null) return 0
        check(last.toLong() + count <= Int.MAX_VALUE) { "Слишком много записей в библиотеке." }
        return last + 1
    }

    private fun additionsTo(previous: TransferBundle, after: TransferBundle): TransferBundle {
        fun <T> List<T>.addedTo(existing: List<T>): List<T> {
            require(take(existing.size) == existing) { "Импорт копии не должен менять существующие записи." }
            return drop(existing.size)
        }
        return after.copy(
            groups = after.groups.addedTo(previous.groups),
            profiles = after.profiles.addedTo(previous.profiles),
            rules = after.rules.addedTo(previous.rules),
        )
    }

    private fun validateWorkspace(bundle: TransferBundle) {
        TransferCodec.validate(bundle)
        require(bundle.scope == "all") { "Exact workspace restoration requires a complete inventory" }
        val outboundIds = bundle.profiles.flatMap { profile -> profile.outbounds.map { it.id } }
        require(outboundIds.size == outboundIds.distinct().size) { "Prepared workspace has duplicate outbound identities" }
        require(bundle.profiles.all { profile -> ProfileSource.entries.any { it.name == profile.source } }) {
            "Prepared workspace has a noncanonical profile source"
        }
    }

    private suspend fun insertWorkspace(
        bundle: TransferBundle,
        previous: Map<String, ProfileEntity>,
        firstProfile: Int,
        firstFolder: Int,
    ) {
        val byOwner = bundle.rules.groupBy { it.ownerId }
        val sameIds = bundle.rules.associate { it.id to it.id }
        fun layout(owner: String, raw: String?) = if (byOwner[owner]?.any { it.position != null } == true) {
            TransferCodec.layoutWithPositions(raw, byOwner.getValue(owner), sameIds)
        } else {
            raw
        }
        bundle.profiles.forEachIndexed { index, item ->
            profileDao.upsertProfile(
                ProfileEntity(
                    id = item.id, name = item.name, source = item.source,
                    selectedOutboundId = item.selectedOutboundId,
                    createdAtEpochMs = previous[item.id]?.createdAtEpochMs ?: nowMs(), updatedAtEpochMs = nowMs(),
                    subscriptionUrl = item.subscriptionUrl, lastRefreshEpochMs = null,
                    dnsJson = item.dnsJson,
                    extensionsJson = item.extensionsJson, dnsPolicy = item.dnsPolicy, modeOverride = item.modeOverride,
                    canvasLayout = layout(item.id, item.canvasLayout), sortIndex = firstProfile + index,
                )
            )
            outboundDao.upsertAll(
                item.outbounds.map { outbound ->
                    OutboundEntity(outbound.id, item.id, outbound.tag, outbound.type, outbound.singBoxJson)
                }
            )
        }
        bundle.groups.forEachIndexed { index, item ->
            groupDao.upsertGroup(
                GroupEntity(
                    item.id, item.name, firstFolder + index, layout(RouteOwners.group(item.id), item.canvasLayout),
                    item.autoSwap, item.subscriptionUrl, item.connection.encode()
                )
            )
            groupMemberDao.upsertAll(item.profileIds.mapIndexed { position, id -> GroupMemberEntity(item.id, id, position) })
        }
        ruleNodeDao.upsertAll(
            bundle.rules.map { item ->
                RuleNodeRecord(
                    id = item.id, profileId = item.ownerId, parentId = item.parentId,
                    enabled = item.enabled, sortIndex = item.sortIndex, action = item.action,
                    apps = item.apps, domains = item.domains, domainSuffixes = item.domainSuffixes,
                    ipCidrs = item.ipCidrs, geoip = item.geoip, pipeName = item.pipeName,
                    title = item.title, processes = item.processes,
                    blocksJson = if (item.join.equals("OR", true)) item.androidConditionsJson() else item.blocksJson,
                ).toEntity()
            }
        )
    }

    /** Validates first, then imports a copy in one Room transaction. Existing data is untouched. */
    suspend fun reviewTransfer(raw: String): ArchiveReview {
        val (local, folders) = readLibrary()
        val addresses = local.mapNotNullTo(mutableSetOf()) { it.subscriptionUrl }
        folders.mapNotNullTo(addresses) { it.subscriptionUrl }
        return ArchiveReview.read(raw, local.map(Profile::selectedOutbound), addresses)
    }

    suspend fun importTransfer(
        raw: String,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        onInitialSelection: suspend (String, String?) -> Unit = { _, _ -> }
    ): TransferBundle =
        importTransfer(TransferCodec.decode(raw), defaultDnsPolicy, onInitialSelection)

    suspend fun importTransfer(
        incoming: TransferBundle,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        onInitialSelection: suspend (String, String?) -> Unit = { _, _ -> }
    ): TransferBundle {
        TransferCodec.validate(incoming)
        var initialSelection: Pair<String, String?>? = null
        val operation: suspend () -> TransferBundle = {
            val previous = profileDao.listProfiles()
            val folders = groupDao.listGroups()
            val addresses = previous.mapNotNullTo(mutableSetOf()) { it.subscriptionUrl }
            folders.mapNotNullTo(addresses) { it.subscriptionUrl }
            val accepted = incoming.detachSubscriptions(addresses)
            val copy = accepted.newLibraryCopy().forRoom(defaultDnsPolicy)
            installWorkspace(copy, previous, folders, replace = false)
            if (previous.isEmpty()) {
                initialSelection = (copy.selectedProfileId ?: copy.profiles.firstOrNull()?.id)?.let { it to copy.selectedFolderId }
            }
            accepted
        }
        val result = if (database == null) operation() else database.withTransaction { operation() }
        initialSelection?.let { (profile, folder) -> onInitialSelection(profile, folder) }
        return result
    }

    private fun TransferBundle.forRoom(defaultDnsPolicy: DnsPolicy): TransferBundle = copy(
        profiles = profiles.map { profile ->
            profile.copy(
                source = ProfileSource.entries.firstOrNull { it.name == profile.source }?.name ?: ProfileSource.JSON_PASTE.name,
                dnsPolicy = if (profile.dnsPolicy == "SYSTEM") defaultDnsPolicy.name else profile.dnsPolicy,
            )
        },
        groups = groups.map { it.copy(name = it.name.trim()) },
        rules = rules.map { it.copy(action = it.action.lowercase(), blocksJson = it.androidConditionsJson()) },
    )

    /** File and folder are committed together, even if the import screen is recreated or dismissed. */
    suspend fun importDrafts(
        drafts: List<ImportedProfileDraft>,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        adoptUrl: String? = null,
        destinationId: String? = null
    ): List<String> {
        val insert: suspend () -> List<String> = {
            val destination = destinationId?.let { id ->
                if (database == null || adoptUrl != null || drafts.any { SubscriptionFolders.owned(it.subscriptionUrl) }) {
                    throw ImportFolderUnavailable()
                }
                libraryGroups().singleOrNull { it.id == id && !SubscriptionFolders.owned(it.subscriptionUrl) }
                    ?: throw ImportFolderUnavailable()
            }
            val first = nextProfilePosition(drafts.size)
            val ids = drafts.mapIndexed { index, draft -> insertDraft(draft, defaultDnsPolicy, first + index) }
            if (destination != null && ids.isNotEmpty()) writeMembers(destination, destination.profileIds + ids)
            if (adoptUrl != null) adoptSubscription(adoptUrl)
            ids
        }
        return if (database == null) insert() else database.withTransaction { insert() }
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
        profileDao.upsertProfile(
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
        outboundDao.upsertAll(draft.outbounds.map { it.copy(id = ids.getValue(it.id)).toEntity(id) })
        ruleNodeDao.upsertAll(listOf(defaultCatchAll(id)))
        return id
    }

    /** Subscription addresses the saved configs came from. */
    suspend fun subscriptionUrls(): Set<String> =
        profileDao.listProfiles().mapNotNullTo(mutableSetOf()) { it.subscriptionUrl?.takeIf(String::isNotBlank) }

    /** Configs of one subscription as the refresh planner sees them. */
    suspend fun subscribedConfigs(url: String): List<SubscribedConfig> {
        val profiles = profileDao.listProfiles().filter { it.subscriptionUrl == url }
        if (profiles.isEmpty()) return emptyList()
        val outbounds = outboundDao.listAll().groupBy { it.profileId }
        return profiles.map { entity ->
            SubscribedConfig(
                id = entity.id,
                name = entity.name,
                outbounds = outbounds[entity.id].orEmpty().map {
                    NormalizedOutbound(id = it.id, tag = it.tag, type = it.type, singBoxJson = it.singBoxJson)
                },
                selectedOutboundId = entity.selectedOutboundId,
                extensionsJson = entity.extensionsJson,
                dnsJson = entity.dnsJson,
            )
        }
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
            plan.requireCurrent(subscribedConfigs(url))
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
                        dnsJson = update.dnsJson,
                        lastRefreshEpochMs = now,
                        updatedAtEpochMs = now,
                    ),
                )
            }
            val first = nextProfilePosition(plan.adds.size)
            plan.adds.forEachIndexed { index, draft ->
                added += insertDraft(draft.copy(subscriptionUrl = url), defaultDnsPolicy, first + index)
            }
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
        val folders = libraryGroups().map { group ->
            FolderView(group.id, group.name, group.profileIds, group.subscriptionUrl)
        }
        if (ids.isEmpty()) {
            val marked = folders.firstOrNull { it.subscriptionUrl == url } ?: return null
            setGroupMembers(marked.id, emptyList())
            return marked.id
        }
        val plan = SubscriptionFolders.adopt(url, ids, folders)
        val folderId = if (plan.create) {
            val id = newId()
            val next = nextGroupPosition()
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

    /** A probe needs the selected exit and DNS, never a rule tree. Prepare a consistent read-only snapshot. */
    suspend fun candidateProfiles(outboundIds: List<String>): Map<String, Profile> =
        requireNotNull(database).withTransaction {
            val candidates = mutableMapOf<String, Profile>()
            outboundIds.distinct().chunked(500).forEach { keys ->
                val outbounds = outboundDao.listByIds(keys).associateBy { it.id }
                for (row in profileDao.selectedByOutbound(keys)) {
                    val selected = outbounds[row.selectedOutboundId]?.takeIf { it.profileId == row.id } ?: continue
                    candidates[selected.id] = row.toModel(listOf(selected))
                }
            }
            candidates
        }

    /** Re-read the full winner in its current folder before the controller accepts the proof. */
    suspend fun failoverTarget(outboundId: String): Pair<Profile, List<RuleNodeRecord>>? =
        requireNotNull(database).withTransaction {
            val out = outboundDao.listByIds(listOf(outboundId)).singleOrNull() ?: return@withTransaction null
            val profile = getProfile(out.profileId)?.takeIf { it.selectedOutboundId == outboundId } ?: return@withTransaction null
            val group = groupDao.folderForProfile(profile.id)?.takeIf { it.autoFailover } ?: return@withTransaction null
            val owner = RouteOwners.group(group.id)
            profile to effectiveNodes(owner, listRuleNodes(owner))
        }

    private suspend fun changeLocalProfile(profileId: String, change: (ProfileEntity) -> ProfileEntity) {
        val commit: suspend () -> Unit = {
            val profile = profileDao.getProfile(profileId)
            if (profile != null && !SubscriptionFolders.owned(profile.subscriptionUrl)) {
                profileDao.updateProfile(change(profile).copy(updatedAtEpochMs = nowMs()))
            }
        }
        if (database == null) commit() else database.withTransaction { commit() }
    }

    suspend fun renameProfile(profileId: String, name: String) {
        if (name.isBlank() || name.any(Char::isISOControl)) return
        changeLocalProfile(profileId) { it.copy(name = name.trim()) }
    }

    suspend fun setModeOverride(profileId: String, mode: String?) {
        require(mode == null || mode == "FULL_VPN" || mode == "PROXY")
        changeLocalProfile(profileId) { it.copy(modeOverride = mode) }
    }

    suspend fun reorderProfiles(orderedIds: List<String>) {
        val reorder: suspend () -> Unit = {
            orderedIds.distinct().forEachIndexed { index, id -> profileDao.setPosition(id, index + 1) }
        }
        if (database == null) reorder() else database.withTransaction { reorder() }
    }

    private suspend fun libraryGroups(): List<Group> {
        val ids = groupMemberDao.listAll().groupBy({ it.groupId }, { it.profileId })
        return groupDao.listGroups().sortedBy { it.sortIndex }.map { row ->
            Group(
                row.id, row.name, ids[row.id].orEmpty(), row.canvasLayout,
                autoFailover = row.autoFailover, subscriptionUrl = row.subscriptionUrl,
                connection = FolderConnection.decode(row.connectionJson)
            )
        }
    }

    private suspend fun writeMembers(group: Group, ids: List<String>, countries: Map<String, String> = group.connection.countries) {
        val keep = ids.toHashSet()
        val labels = countries.filterKeys { it in keep }
        if (group.connection.countries != labels) {
            groupDao.setConnection(group.id, group.autoFailover, group.connection.copy(countries = labels).encode())
        }
        groupMemberDao.replaceMembers(group.id, ids.mapIndexed { index, id -> GroupMemberEntity(group.id, id, index) })
    }

    suspend fun moveInLibrary(
        id: String,
        folderId: String?,
        index: Int,
        undo: LibraryMove? = null,
        beforeId: String? = null,
    ): LibraryMove? = requireNotNull(database).withTransaction {
        val profiles = profileDao.listProfiles()
        val profile = profiles.firstOrNull { it.id == id } ?: return@withTransaction null
        val groups = libraryGroups()
        val order = profiles.map { it.id }
        val plan = LibraryPlacement.plan(
            groups, order, id, folderId, index,
            SubscriptionFolders.owned(profile.subscriptionUrl), undo, beforeId
        ) ?: return@withTransaction null
        groups.zip(plan.groups).forEach { (old, next) ->
            if (old != next) writeMembers(old, next.profileIds, next.connection.countries)
        }
        if (order != plan.order) reorderProfiles(plan.order)
        plan.move
    }

    suspend fun attachToFolder(folderId: String, ids: List<String>) = requireNotNull(database).withTransaction {
        val groups = libraryGroups()
        val folder = groups.firstOrNull { it.id == folderId } ?: return@withTransaction
        if (SubscriptionFolders.owned(folder.subscriptionUrl)) return@withTransaction
        val reserved = groups.flatMapTo(mutableSetOf()) { it.profileIds }
        val manual = profileDao.listProfiles().filterNot { SubscriptionFolders.owned(it.subscriptionUrl) }.mapTo(hashSetOf()) { it.id }
        val additions = ids.filter { it in manual && reserved.add(it) }
        if (additions.isNotEmpty()) writeMembers(folder, folder.profileIds + additions)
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
        if (database != null) return deleteForUndo(profileId) != null
        val profile = profileDao.getProfile(profileId) ?: return false
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return false
        eraseProfile(profileId)
        return true
    }

    suspend fun deleteForUndo(
        profileId: String,
        expected: ProfileRemoval? = null
    ): DeletedProfile? = requireNotNull(database).withTransaction {
        val profile = profileDao.getProfile(profileId) ?: return@withTransaction null
        if (SubscriptionFolders.owned(profile.subscriptionUrl)) return@withTransaction null
        val groups = libraryGroups().filter { profileId in it.profileIds }
        if (groups.size > 1 || SubscriptionFolders.owned(groups.firstOrNull()?.subscriptionUrl)) return@withTransaction null
        val folder = groups.singleOrNull()
        val outbounds = outboundDao.listForProfile(profileId)
        val rules = ruleNodeDao.listForProfile(profileId)
        if (expected != null && !expected.matches(profile.toModel(outbounds), folder?.id, rules.map { it.toRecord() })) {
            return@withTransaction null
        }
        val order = profileDao.listProfiles().map { it.id }
        val deleted = DeletedProfile(
            profile, outbounds, rules,
            folder?.let { LibraryPosition.of(it.profileIds, profileId, it.id, it.connection.countries[profileId]) },
            LibraryPosition.of(order, profileId)
        )
        eraseProfile(profileId)
        if (folder != null && profileId in folder.connection.countries) writeMembers(folder, folder.profileIds - profileId)
        deleted
    }

    suspend fun undoDelete(deleted: DeletedProfile): Boolean = requireNotNull(database).withTransaction {
        val id = deleted.profile.id
        if (profileDao.getProfile(id) != null) return@withTransaction false
        val outboundIds = deleted.outbounds.mapTo(hashSetOf()) { it.id }
        val ruleIds = deleted.rules.mapTo(hashSetOf()) { it.id }
        if (outboundDao.listAll().any { it.id in outboundIds } || ruleNodeDao.listAll().any { it.id in ruleIds }) {
            return@withTransaction false
        }
        val order = profileDao.listProfiles().map { it.id }.toMutableList()
        order.add(deleted.position.resolve(order), id)
        profileDao.upsertProfile(deleted.profile)
        outboundDao.upsertAll(deleted.outbounds)
        ruleNodeDao.upsertAll(deleted.rules)
        reorderProfiles(order)
        deleted.membership?.let { position ->
            val folder = libraryGroups().firstOrNull { it.id == position.folderId && !SubscriptionFolders.owned(it.subscriptionUrl) }
                ?: return@let
            val members = folder.profileIds.toMutableList()
            members.add(position.resolve(members), id)
            val labels = folder.connection.countries.toMutableMap()
            position.country?.let { labels[id] = it }
            writeMembers(folder, members, labels)
        }
        true
    }

    private suspend fun eraseProfile(profileId: String) {
        outboundDao.deleteForProfile(profileId)
        ruleNodeDao.deleteForProfile(profileId)
        groupMemberDao.deleteForProfile(profileId)
        profileDao.deleteProfile(profileId)
    }

    suspend fun duplicateProfile(profileId: String, expected: Profile? = null): String? = requireNotNull(database).withTransaction {
        val profile = getProfile(profileId) ?: return@withTransaction null
        if (expected != null && profile.copy(updatedAtEpochMs = expected.updatedAtEpochMs) != expected) {
            throw EditorConflictException()
        }
        if (profile.outbounds.isEmpty()) return@withTransaction null
        val order = profileDao.listProfiles().map { it.id }.toMutableList()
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
        val folder = libraryGroups().singleOrNull { profileId in it.profileIds }
        val owned = SubscriptionFolders.owned(profile.subscriptionUrl) || SubscriptionFolders.owned(folder?.subscriptionUrl)
        if (folder != null && !owned) {
            val members = folder.profileIds.toMutableList()
            members.add(members.indexOf(profileId) + 1, newProfileId)
            val labels = folder.connection.countries.toMutableMap()
            labels[profileId]?.let { labels[newProfileId] = it }
            writeMembers(folder, members, labels)
        }
        order.add(if (owned) order.size else order.indexOf(profileId) + 1, newProfileId)
        reorderProfiles(order)
        newProfileId
    }

    suspend fun listRuleNodes(ownerId: String): List<RuleNodeRecord> =
        ruleNodeDao.listForProfile(ownerId).map { it.toRecord() }

    private suspend fun readEditedRoutes(ownerId: String): EditedRoutes =
        EditedRoutes(ownerId, listRuleNodes(ownerId), readCanvasLayout(ownerId))

    /** Copy exactly the selected owner. Reading another scheme must not seed or otherwise write it. */
    suspend fun readSchemeSource(ownerId: String): Pair<String, EditedRoutes> = requireNotNull(database).withTransaction {
        checkEditableOwner(ownerId)
        ownerDisplayName(ownerId) to readEditedRoutes(ownerId)
    }

    suspend fun openEditedRoutes(ownerId: String): EditedRoutes = requireNotNull(database).withTransaction {
        checkEditableOwner(ownerId)
        readEditedRoutes(ownerId)
    }

    private suspend fun checkEditableOwner(ownerId: String) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId == null) {
            val profile = profileDao.getProfile(ownerId) ?: throw RouteEditConflict()
            if (SubscriptionFolders.owned(profile.subscriptionUrl) || routeOwner(ownerId) != ownerId) {
                throw RouteEditConflict()
            }
        } else if (groupDao.listGroups().none { it.id == groupId }) {
            throw RouteEditConflict()
        }
    }

    suspend fun saveEditedRoutes(expected: EditedRoutes, nodes: List<RuleNodeRecord>, layout: String): EditedRoutes =
        requireNotNull(database).withTransaction {
            val ownerId = expected.owner
            checkEditableOwner(ownerId)
            if (readEditedRoutes(ownerId) != expected) throw RouteEditConflict()
            replaceRuleNodes(ownerId, nodes)
            writeCanvasLayout(ownerId, layout)
            readEditedRoutes(ownerId)
        }

    /** The user may leave the apply question open while changing folders or restoring a library. */
    suspend fun currentRouteTarget(profileId: String, revision: EditedRoutes): Profile? =
        requireNotNull(database).withTransaction {
            if (routeOwner(profileId) != revision.owner ||
                readEditedRoutes(revision.owner) != revision
            ) {
                null
            } else {
                getProfile(profileId)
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

    private suspend fun replaceRuleNodes(ownerId: String, nodes: List<RuleNodeRecord>) {
        val groupId = RouteOwners.groupIdOf(ownerId)
        if (groupId == null) {
            val profile = profileDao.getProfile(ownerId) ?: return
            if (SubscriptionFolders.owned(profile.subscriptionUrl)) return
        }
        ruleNodeDao.deleteForProfile(ownerId)
        val stamped = nodes.map { it.copy(profileId = ownerId) }
        ruleNodeDao.insertRules(stamped.map { it.toEntity() })
        if (groupId != null) return
        val profile = profileDao.getProfile(ownerId) ?: return
        profileDao.updateProfile(profile.copy(updatedAtEpochMs = nowMs()))
    }

    private suspend fun routeOwner(profileId: String): String =
        groupDao.folderForProfile(profileId)?.let { RouteOwners.group(it.id) } ?: profileId

    /** A folder owns routing even before its first custom rule is saved. */
    suspend fun routingOwnerForProfile(profileId: String): Pair<String, Group?> = requireNotNull(database).withTransaction {
        val group = groupDao.folderForProfile(profileId) ?: return@withTransaction profileId to null
        val ownerId = RouteOwners.group(group.id)
        ownerId to Group(
            id = group.id,
            name = group.name,
            profileIds = groupMemberDao.listForGroup(group.id).map { it.profileId },
            canvasLayout = group.canvasLayout,
            hasRoutes = ruleNodeDao.hasRules(ownerId),
            autoFailover = group.autoFailover,
            subscriptionUrl = group.subscriptionUrl,
            connection = FolderConnection.decode(group.connectionJson),
        )
    }

    /** Read membership, active exit and rules together, including on the way to a preview. */
    suspend fun profileRoutes(profileId: String): ProfileRoutes? {
        suspend fun read(): ProfileRoutes? {
            val profile = getProfile(profileId) ?: return null
            val owner = routeOwner(profileId)
            val saved = listRuleNodes(owner)
            return ProfileRoutes(profile, owner, saved, effectiveNodes(owner, saved))
        }
        return if (database == null) read() else database.withTransaction { read() }
    }

    private fun effectiveNodes(owner: String, saved: List<RuleNodeRecord>): List<RuleNodeRecord> =
        saved.ifEmpty { listOf(defaultCatchAll(owner).toRecord()) }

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
        val next = nextGroupPosition()
        groupDao.upsertGroup(GroupEntity(id = id, name = name.trim(), sortIndex = next, subscriptionUrl = subscriptionUrl))
        return id
    }

    suspend fun renameGroup(id: String, name: String) {
        groupDao.rename(id, name.trim())
    }

    suspend fun setGroupAutoFailover(id: String, enabled: Boolean) {
        groupDao.setFailover(id, enabled)
    }

    suspend fun setFolderConnection(id: String, autoSwap: Boolean, connection: FolderConnection) {
        groupDao.setConnection(id, autoSwap, connection.encode())
    }

    /** Commit only to the roster and settings that were shown when the user chose this folder. */
    suspend fun setFolderConnectionIfCurrent(group: Group, profiles: List<Profile>, autoSwap: Boolean, policy: FolderConnection): Boolean {
        suspend fun update(): Boolean {
            val current = readLibrary()
            val ids = group.profileIds.toSet()
            fun roster(rows: List<Profile>) = rows.filter { it.id in ids }.associateBy { it.id }
            if (group !in current.groups || roster(current.profiles) != roster(profiles)) return false
            if (group.autoFailover != autoSwap || group.connection != policy) {
                setFolderConnection(group.id, autoSwap, policy)
            }
            return true
        }
        return if (database == null) update() else database.withTransaction { update() }
    }

    suspend fun reorderGroups(orderedIds: List<String>) {
        val reorder: suspend () -> Unit = { orderedIds.distinct().forEachIndexed { index, id -> groupDao.setPosition(id, index) } }
        if (database == null) reorder() else database.withTransaction { reorder() }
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

    suspend fun deleteGroup(id: String) = requireNotNull(database).withTransaction {
        val existing = groupDao.listGroups().firstOrNull { it.id == id } ?: return@withTransaction
        eraseGroup(existing)
    }

    private suspend fun eraseGroup(existing: GroupEntity) {
        if (SubscriptionFolders.owned(existing.subscriptionUrl)) {
            val byUrl = profileDao.listProfiles().filter { it.subscriptionUrl == existing.subscriptionUrl }.map { it.id }
            byUrl.forEach { eraseProfile(it) }
        }
        groupMemberDao.deleteForGroup(existing.id)
        ruleNodeDao.deleteForProfile(RouteOwners.group(existing.id))
        groupDao.deleteGroup(existing.id)
    }

    suspend fun removeFolder(target: FolderRemoval): RemovedFolder? = requireNotNull(database).withTransaction {
        val folders = groupDao.listGroups()
        val group = folders.singleOrNull { it.id == target.id } ?: return@withTransaction null
        val members = groupMemberDao.listForGroup(group.id).map { it.profileId }
        if (!target.matches(group.id, group.name, members, group.subscriptionUrl)) return@withTransaction null
        val receipt = if (target.subscription) {
            val owned = profileDao.listProfiles().filter { it.subscriptionUrl == group.subscriptionUrl }.map { it.id }
            if (!target.coversSubscription(owned)) return@withTransaction null
            RemovedFolder(group.name)
        } else {
            RemovedFolder(
                group.name, group, members, ruleNodeDao.listForProfile(RouteOwners.group(group.id)),
                LibraryPosition.of(folders.map { it.id }, group.id)
            )
        }
        eraseGroup(group)
        receipt
    }

    /** Restore only if every cassette is still unassigned and no route would be overwritten. */
    suspend fun restoreFolder(receipt: RemovedFolder): Boolean = requireNotNull(database).withTransaction {
        val group = receipt.local ?: return@withTransaction false
        val position = receipt.position ?: return@withTransaction false
        val order = groupDao.listGroups().map { it.id }.toMutableList()
        if (group.id in order) return@withTransaction false
        val members = receipt.members.toHashSet()
        val available = profileDao.listProfiles().count { it.id in members && !SubscriptionFolders.owned(it.subscriptionUrl) }
        if (available != members.size || groupMemberDao.listAll().any { it.profileId in members || it.groupId == group.id }) {
            return@withTransaction false
        }
        val rules = receipt.rules.mapTo(hashSetOf()) { it.id }
        val owner = RouteOwners.group(group.id)
        if (ruleNodeDao.listAll().any { it.id in rules || it.profileId == owner }) return@withTransaction false
        order.add(position.resolve(order), group.id)
        groupDao.upsertGroup(group)
        groupMemberDao.upsertAll(receipt.members.mapIndexed { i, id -> GroupMemberEntity(group.id, id, i) })
        ruleNodeDao.insertRules(receipt.rules)
        order.forEachIndexed { index, id -> groupDao.setPosition(id, index) }
        true
    }

    suspend fun setGroupMembers(groupId: String, profileIds: List<String>) {
        val operation: suspend () -> Unit = {
            libraryGroups().firstOrNull { it.id == groupId }?.let { folder ->
                val ids = profileIds.distinct()
                ids.chunked(500).forEach { groupMemberDao.detach(it) }
                writeMembers(folder, ids)
            }
        }
        if (database == null) operation() else database.withTransaction { operation() }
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

    /** Verify the reviewed profile, exit list, routing owner and rules in the very transaction that writes them. */
    suspend fun saveEditor(expected: ProfileRoutes, update: EditorUpdate): ProfileRoutes =
        requireNotNull(database).withTransaction {
            val id = expected.profile.id
            val row = profileDao.getProfile(id) ?: throw EditorConflictException()
            val exits = outboundDao.listForProfile(id)
            val owner = routeOwner(id)
            if (row.toModel(exits) != expected.profile || !expected.matchesRules(owner, listRuleNodes(owner))) {
                throw EditorConflictException()
            }
            val ready = update.prepare(row, exits, nowMs())
            if (ready.changes.isNotEmpty() && outboundDao.updateContent(ready.changes) != ready.changes.size) {
                throw EditorConflictException()
            }
            profileDao.updateProfile(ready.profile)
            expected.afterWrite(ready.profile.toModel(ready.exits))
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
