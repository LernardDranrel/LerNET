package app.lernet.config.repo

import app.lernet.config.db.GroupEntity
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.parse.newId
import app.lernet.config.subscription.FolderView
import app.lernet.config.subscription.RefreshPlan
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionFolders

/** Applies one reviewed subscription revision and maintains its managed folder. */
class LibrarySubscriptions internal constructor(
    private val tables: LibraryTables,
    private val folderStore: LibraryFolders,
) {
    /** Subscription addresses the saved configs came from. */
    suspend fun urls(): Set<String> =
        tables.profiles.listProfiles().mapNotNullTo(mutableSetOf()) { it.subscriptionUrl?.takeIf(String::isNotBlank) }

    /** Configs of one subscription as the refresh planner sees them. */
    suspend fun configs(url: String): List<SubscribedConfig> {
        val profiles = tables.profiles.listProfiles().filter { it.subscriptionUrl == url }
        if (profiles.isEmpty()) return emptyList()
        val outbounds = tables.outbounds.listAll().groupBy { it.profileId }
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
    suspend fun applyPlan(
        url: String,
        plan: RefreshPlan,
        defaultDnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
    ): List<String> {
        val added = mutableListOf<String>()
        val operation: suspend () -> Unit = {
            plan.requireCurrent(configs(url))
            val now = tables.nowMs()
            plan.updates.forEach { update ->
                val entity = tables.profiles.getProfile(update.id) ?: return@forEach
                tables.outbounds.deleteForProfile(update.id)
                tables.outbounds.upsertAll(update.outbounds.map { it.toEntity(update.id) })
                tables.profiles.updateProfile(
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
            val first = tables.nextProfilePosition(plan.adds.size)
            plan.adds.forEachIndexed { index, draft ->
                added += tables.insertDraft(draft.copy(subscriptionUrl = url), defaultDnsPolicy, first + index)
            }
            plan.removes.forEach { tables.eraseProfile(it) }
            adopt(url)
        }
        tables.transactionIfAvailable(operation)
        return added
    }

    /** Gather every subscription that still has configs into its own folder. Safe to call more than once. */
    suspend fun adoptAll() {
        urls().forEach { adopt(it) }
    }

    /**
     * Make sure [url] has one folder and that folder's members are exactly the profiles that carry [url].
     * Returns the folder id, or null when the subscription has no configs and no folder yet.
     */
    suspend fun adopt(url: String): String? {
        val ids = tables.profiles.listProfiles().filter { it.subscriptionUrl == url }.map { it.id }
        val folders = tables.libraryGroups().map { group ->
            FolderView(group.id, group.name, group.profileIds, group.subscriptionUrl)
        }
        if (ids.isEmpty()) {
            val marked = folders.firstOrNull { it.subscriptionUrl == url } ?: return null
            folderStore.setMembers(marked.id, emptyList())
            return marked.id
        }
        val plan = SubscriptionFolders.adopt(url, ids, folders)
        val folderId = if (plan.create) {
            val id = newId()
            val next = tables.nextGroupPosition()
            tables.groups.upsertGroup(GroupEntity(id = id, name = plan.name, sortIndex = next, subscriptionUrl = url))
            id
        } else {
            val id = requireNotNull(plan.folderId)
            val existing = tables.groups.listGroups().first { it.id == id }
            tables.groups.upsertGroup(existing.copy(subscriptionUrl = url))
            id
        }
        folderStore.setMembers(folderId, plan.memberIds)
        return folderId
    }
}
