package app.lernet.desktop

import app.lernet.config.transfer.ArchiveReview
import app.lernet.config.transfer.TransferBoard
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferPoint
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.config.transfer.detachSubscriptions
import app.lernet.config.transfer.newLibraryCopy

/** Copies are imported with new IDs, so an archive never overwrites existing data. */
object DesktopTransfer {
    private fun groupOwner(id: String) = "grp_$id"

    /** Room stores folder priority independently. Replace just the occupied slots in our flat store. */
    private fun inLibraryOrder(bundle: TransferBundle, folders: Map<String, String>): List<TransferProfile> {
        val byId = bundle.profiles.associateBy { it.id }
        val queues = bundle.groups.associate { it.id to it.profileIds.iterator() }
        return bundle.profiles.map { profile ->
            val folder = folders[profile.id] ?: return@map profile
            byId.getValue(queues.getValue(folder).next())
        }
    }

    /** The shared workspace import has already remapped IDs exactly once. */
    fun materializeWorkspace(saved: StoredState, bundle: TransferBundle): StoredState {
        TransferCodec.validate(bundle)
        val profileGroups = bundle.groups.flatMap { group -> group.profileIds.map { it to group.id } }.toMap()
        val layouts = bundle.profiles.associate { it.id to it.canvasLayout } +
            bundle.groups.associate { groupOwner(it.id) to it.canvasLayout }
        val coordinates = TransferBoard.ruleIndex(layouts)
        return saved.copy(
            groups = bundle.groups.map { StoredGroup(it.id, it.name, it.autoSwap, it.canvasLayout, it.subscriptionUrl, it.connection) },
            profiles = inLibraryOrder(bundle, profileGroups).map { profile ->
                StoredProfile(
                    id = profile.id, name = profile.name, source = profile.source,
                    outbounds = profile.outbounds.map { StoredOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                    selectedOutboundId = profile.selectedOutboundId, dnsJson = profile.dnsJson, extensionsJson = profile.extensionsJson,
                    dnsPolicy = profile.dnsPolicy, modeOverride = profile.modeOverride,
                    groupId = profileGroups[profile.id], subscriptionUrl = profile.subscriptionUrl,
                    canvasLayout = profile.canvasLayout,
                )
            },
            rules = bundle.rules.map { rule ->
                rule.toStoredRule()
            },
            rulePositions = bundle.rules.mapNotNull { rule ->
                coordinates[rule.ownerId]?.point(rule.id, rule.position)
                    ?.let { rule.id to RulePosition(it.x, it.y, it.shift) }
            }.toMap(),
            selectedProfileId = bundle.selectedProfileId ?: saved.selectedProfileId?.takeIf { id -> bundle.profiles.any { it.id == id } }
                ?: bundle.profiles.firstOrNull()?.id,
            selectedFolderId = bundle.selectedFolderId ?: saved.selectedFolderId?.takeIf { id ->
                bundle.selectedProfileId == null && bundle.groups.any { it.id == id && saved.selectedProfileId in it.profileIds }
            },
        ).let(DesktopSubscriptions::adoptAll)
    }

    fun export(saved: StoredState, groupId: String? = null): String = TransferCodec.encode(bundle(saved, groupId))

    internal fun bundle(saved: StoredState, groupId: String? = null): TransferBundle {
        val groups = if (groupId == null) {
            saved.groups
        } else {
            listOf(
                saved.groups.firstOrNull { it.id == groupId }
                    ?: error("Папка не найдена")
            )
        }
        val profiles = if (groupId == null) saved.profiles else saved.profiles.filter { it.groupId == groupId }
        val profileIds = profiles.mapTo(HashSet()) { it.id }
        val members = profiles.groupBy({ it.groupId }, { it.id })
        val owners = profileIds + groups.map { groupOwner(it.id) }.toSet()
        val rules = saved.rules.filter { it.profileId in owners }
        val layouts = profiles.associate { it.id to it.canvasLayout } + groups.associate { groupOwner(it.id) to it.canvasLayout }
        val coordinates = TransferBoard.ruleIndex(layouts)
        return TransferBundle(
            scope = if (groupId == null) "all" else "group",
            groups = groups.map { group ->
                val children = members[group.id].orEmpty()
                TransferGroup(
                    group.id, group.name, children, group.autoSwap, group.canvasLayout,
                    group.subscriptionUrl,
                    group.connection.copy(countries = group.connection.countries.filterKeys(children.toSet()::contains))
                )
            },
            profiles = profiles.map { profile ->
                TransferProfile(
                    id = profile.id, name = profile.name, source = profile.source,
                    outbounds = profile.outbounds.map { TransferOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                    selectedOutboundId = profile.selectedOutboundId, dnsJson = profile.dnsJson, extensionsJson = profile.extensionsJson,
                    dnsPolicy = profile.dnsPolicy, modeOverride = profile.modeOverride,
                    subscriptionUrl = profile.subscriptionUrl, canvasLayout = profile.canvasLayout,
                )
            },
            rules = rules.map { rule ->
                rule.toTransferRule(
                    position = coordinates[rule.profileId]?.point(
                        rule.id,
                        saved.rulePositions[rule.id]?.let { TransferPoint(it.x, it.y, it.shift) }
                    ),
                )
            },
            selectedProfileId = saved.selectedProfileId?.takeIf { it in profileIds },
            selectedFolderId = groups.firstOrNull {
                it.id == saved.selectedFolderId &&
                    profiles.any { p -> p.id == saved.selectedProfileId && p.groupId == it.id }
            }?.id,
        )
    }

    private fun subscriptions(saved: StoredState): Set<String> =
        (saved.profiles.mapNotNull { it.subscriptionUrl } + saved.groups.mapNotNull { it.subscriptionUrl }).toSet()

    fun review(saved: StoredState, raw: String) =
        ArchiveReview.read(raw, saved.profiles.map { it.selectedOutbound }, subscriptions(saved))

    fun merge(saved: StoredState, raw: String): StoredState = merge(saved, TransferCodec.decode(raw))

    internal fun merge(saved: StoredState, incoming: TransferBundle): StoredState {
        val bundle = incoming.detachSubscriptions(subscriptions(saved)).newLibraryCopy()
        // Place only the imported subscriptions. Appending a folder must not migrate old local rows.
        val imported = materializeWorkspace(StoredState(), bundle)
        val initial = saved.profiles.isEmpty()
        return saved.copy(
            groups = saved.groups + imported.groups,
            profiles = saved.profiles + imported.profiles,
            rules = saved.rules + imported.rules,
            rulePositions = saved.rulePositions + imported.rulePositions,
            selectedProfileId = if (initial) imported.selectedProfileId else saved.selectedProfileId,
            selectedFolderId = if (initial) imported.selectedFolderId else saved.selectedFolderId,
        )
    }
}

internal fun StoredRule.toTransferRule(position: TransferPoint? = null) = TransferRule(
    id = this.id, ownerId = this.profileId, parentId = this.parentId,
    enabled = this.enabled, sortIndex = this.sortIndex, action = this.action,
    pipeName = this.pipeName, title = this.title, join = this.join,
    apps = this.apps, processes = this.processes, domains = this.domains,
    domainSuffixes = this.domainSuffixes, ipCidrs = this.cidrs, geoip = this.countries,
    blocksJson = this.blocksJson,
    position = position,
)

internal fun TransferRule.toStoredRule() = StoredRule(
    id = this.id, profileId = this.ownerId, parentId = this.parentId, enabled = this.enabled,
    sortIndex = this.sortIndex, action = this.action.uppercase(), pipeName = this.pipeName,
    title = this.title, join = this.join, apps = this.apps, processes = this.processes,
    domains = this.domains, domainSuffixes = this.domainSuffixes, cidrs = this.ipCidrs,
    countries = this.geoip, blocksJson = this.blocksJson,
)
