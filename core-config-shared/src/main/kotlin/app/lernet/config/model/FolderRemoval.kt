package app.lernet.config.model

import app.lernet.config.subscription.SubscriptionFolders

/** Consent covers the folder and the exact list shown when its confirmation was opened. */
class FolderRemoval(
    val id: String,
    val name: String,
    members: List<String>,
    private val source: String?,
) {
    val profileIds = members.toList()
    val subscription = SubscriptionFolders.owned(source)

    fun matches(folderId: String, title: String, members: List<String>, url: String?): Boolean =
        id == folderId && name == title && profileIds == members && source == url

    /** A feed owns all rows with its URL. Refuse an inconsistent legacy folder instead of erasing unseen rows. */
    fun coversSubscription(ids: Collection<String>): Boolean =
        subscription && profileIds.size == ids.size && profileIds.toSet() == ids.toSet()

    constructor(group: Group) : this(group.id, group.name, group.profileIds, group.subscriptionUrl)
}
