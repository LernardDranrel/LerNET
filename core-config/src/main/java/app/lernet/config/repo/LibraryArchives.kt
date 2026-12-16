package app.lernet.config.repo

import androidx.room.withTransaction
import app.lernet.config.db.GroupEntity
import app.lernet.config.db.GroupMemberEntity
import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileEntity
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.policy.ImportSourceChanged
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

/** Validates and installs library archives with stable IDs for workspace restores and fresh IDs for copies. */
class LibraryArchives internal constructor(
    private val tables: LibraryTables,
    private val folderStore: LibraryFolders,
    private val subscriptions: LibrarySubscriptions,
) {
    suspend fun export(groupId: String? = null, selectedProfileId: String? = null, selectedFolderId: String? = null): String =
        TransferCodec.encode(exportBundle(groupId, selectedProfileId, selectedFolderId))

    suspend fun exportBundle(
        groupId: String? = null,
        selectedProfileId: String? = null,
        selectedFolderId: String? = null,
        expected: LibrarySnapshot? = null,
    ): TransferBundle {
        val library = tables.snapshot()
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

    /** Workspace IDs are already assigned. Appending must preserve every local Room row and timestamp. */
    suspend fun restoreExact(
        bundle: TransferBundle,
        expected: TransferBundle? = null,
        replace: Boolean = true,
    ) {
        validateWorkspace(bundle)
        val db = requireNotNull(tables.database) { "Exact workspace restoration requires a Room transaction" }
        val additions = if (replace) bundle else additionsTo(requireNotNull(expected), bundle)
        db.withTransaction {
            if (expected != null && exportBundle() != expected.withSelection(null, null)) throw ImportSourceChanged()
            installWorkspace(additions, tables.profiles.listProfiles(), tables.groups.listGroups(), replace)
        }
    }

    private suspend fun installWorkspace(
        additions: TransferBundle,
        existing: List<ProfileEntity>,
        folders: List<GroupEntity>,
        replace: Boolean,
    ) {
        val firstProfile = tables.nextPosition(replace, existing.maxOfOrNull { it.sortIndex }, additions.profiles.size)
        val firstFolder = tables.nextPosition(replace, folders.maxOfOrNull { it.sortIndex }, additions.groups.size)
        if (replace) {
            folders.forEach { folderStore.eraseGroup(it) }
            existing.forEach { tables.eraseProfile(it.id) }
        }
        val previous = if (replace) existing.associateBy { it.id } else emptyMap()
        insertWorkspace(additions, previous, firstProfile, firstFolder)
        additions.profiles.mapNotNull { it.subscriptionUrl?.takeIf(String::isNotBlank) }.distinct().forEach {
            subscriptions.adopt(it)
        }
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
            tables.profiles.upsertProfile(
                ProfileEntity(
                    id = item.id, name = item.name, source = item.source,
                    selectedOutboundId = item.selectedOutboundId,
                    createdAtEpochMs = previous[item.id]?.createdAtEpochMs ?: tables.nowMs(), updatedAtEpochMs = tables.nowMs(),
                    subscriptionUrl = item.subscriptionUrl, lastRefreshEpochMs = null,
                    dnsJson = item.dnsJson,
                    extensionsJson = item.extensionsJson, dnsPolicy = item.dnsPolicy, modeOverride = item.modeOverride,
                    canvasLayout = layout(item.id, item.canvasLayout), sortIndex = firstProfile + index,
                )
            )
            tables.outbounds.upsertAll(
                item.outbounds.map { outbound ->
                    OutboundEntity(outbound.id, item.id, outbound.tag, outbound.type, outbound.singBoxJson)
                }
            )
        }
        bundle.groups.forEachIndexed { index, item ->
            tables.groups.upsertGroup(
                GroupEntity(
                    item.id, item.name, firstFolder + index, layout(RouteOwners.group(item.id), item.canvasLayout),
                    item.autoSwap, item.subscriptionUrl, item.connection.encode()
                )
            )
            tables.members.upsertAll(item.profileIds.mapIndexed { position, id -> GroupMemberEntity(item.id, id, position) })
        }
        tables.rules.upsertAll(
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
    suspend fun review(raw: String): ArchiveReview {
        val (local, folders) = tables.snapshot()
        val addresses = local.mapNotNullTo(mutableSetOf()) { it.subscriptionUrl }
        folders.mapNotNullTo(addresses) { it.subscriptionUrl }
        return ArchiveReview.read(raw, local.map(Profile::selectedOutbound), addresses)
    }

    suspend fun importCopy(
        raw: String,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        onInitialSelection: suspend (String, String?) -> Unit = { _, _ -> }
    ): TransferBundle =
        importCopy(TransferCodec.decode(raw), defaultDnsPolicy, onInitialSelection)

    suspend fun importCopy(
        incoming: TransferBundle,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        onInitialSelection: suspend (String, String?) -> Unit = { _, _ -> }
    ): TransferBundle {
        TransferCodec.validate(incoming)
        var initialSelection: Pair<String, String?>? = null
        val operation: suspend () -> TransferBundle = {
            val previous = tables.profiles.listProfiles()
            val folders = tables.groups.listGroups()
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
        val result = tables.transactionIfAvailable(operation)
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
}
