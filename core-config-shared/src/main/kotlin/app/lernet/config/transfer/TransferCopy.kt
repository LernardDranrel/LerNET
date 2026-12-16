package app.lernet.config.transfer

import app.lernet.config.parse.newId
import app.lernet.routing.policy.PolicyIdRemap

/**
 * Call on the accepted archive after detaching subscriptions already present at commit time.
 * An ordinary copy gets fresh identities just like a named workspace. Neither restores consent
 * to make extra service checks. Exit IDs are local to each source profile.
 */
fun TransferBundle.newLibraryCopy(): TransferBundle {
    val mapping = PolicyIdRemap(
        profiles = profiles.associate { it.id to newId() },
        folders = groups.associate { it.id to newId() },
        nodes = rules.associate { it.id to newId() },
        channels = emptyMap(),
    )
    return remapLibrary(mapping, ::newId)
}

/** A policy import has already allocated IDs shared between its library and every template. */
internal fun TransferBundle.remapLibrary(mapping: PolicyIdRemap, newId: () -> String): TransferBundle {
    val owners = TransferCodec.remapOwnerIds(mapping.profiles, mapping.folders)
    val remapped = rules.map { rule ->
        rule.copy(
            id = mapping.nodes.getValue(rule.id), ownerId = owners.getValue(rule.ownerId),
            parentId = TransferCodec.remapParentId(rule.parentId, mapping.nodes),
        )
    }
    return copy(
        groups = groups.map { group ->
            group.copy(
                id = mapping.folders.getValue(group.id), profileIds = group.profileIds.map(mapping.profiles::getValue),
                connection = group.connection.remap(mapping.profiles).withoutBoostConsent(),
                canvasLayout = TransferCodec.remapCanvasLayout(group.canvasLayout, mapping.nodes),
            )
        },
        profiles = profiles.map { profile ->
            val outboundIds = profile.outbounds.associate { it.id to newId() }
            profile.copy(
                id = mapping.profiles.getValue(profile.id),
                outbounds = profile.outbounds.map { it.copy(id = outboundIds.getValue(it.id)) },
                selectedOutboundId = outboundIds.getValue(profile.selectedOutboundId),
                canvasLayout = TransferCodec.remapCanvasLayout(profile.canvasLayout, mapping.nodes),
            )
        },
        rules = remapped,
        selectedProfileId = selectedProfileId?.let(mapping.profiles::getValue),
        selectedFolderId = selectedFolderId?.let(mapping.folders::getValue),
    )
}
