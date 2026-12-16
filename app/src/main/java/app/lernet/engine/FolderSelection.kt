package app.lernet.engine

import app.lernet.config.model.Group
import app.lernet.config.model.LibraryLabels
import app.lernet.config.model.Profile
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.settings.AppSettings

/** Policy follows the actual cassette, including a background restore without an Activity. */
internal fun failoverGroup(
    activeId: String?,
    groups: List<Group>,
    profiles: List<Profile>,
    labels: LibraryLabels = LibraryLabels(profiles, groups),
    selectedFolderId: String? = null,
): ManualFailoverGroup? {
    val group = groups.firstOrNull { it.autoFailover && activeId in it.profileIds } ?: return null
    val byId = profiles.associateBy { it.id }
    val members = group.profileIds.mapNotNull(byId::get).filter { it.selectedOutbound() != null }
    return ManualFailoverGroup(
        id = group.id, name = labels.folders.getValue(group.id),
        outboundIds = members.map { it.selectedOutboundId }.distinct(),
        labels = members.associate { it.selectedOutboundId to labels.profiles.getValue(it.id) },
        connection = group.connection.remap(members.associate { it.id to it.selectedOutboundId }),
        selectedAsFolder = group.id == selectedFolderId,
    )
}

internal fun ConnectionController.applyFolderSelection(
    settings: AppSettings,
    groups: List<Group>,
    profiles: List<Profile>,
    runningId: String?,
    labels: LibraryLabels = LibraryLabels(profiles, groups),
) {
    val member = runningId ?: settings.activeProfileId ?: profiles.firstOrNull()?.id
    val group = failoverGroup(member, groups, profiles, labels, settings.selectedFolderId)
    updateSettings(settings.reconnect, group != null, group, labels.profiles)
}
