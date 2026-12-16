package app.lernet.desktop

import app.lernet.config.model.LibraryLabels

internal fun StoredState.libraryLabels() = LibraryLabels(
    folderNames = groups.associate { it.id to it.name },
    profileNames = profiles.associate { it.id to it.name },
    members = profiles.filter { it.groupId != null }.groupBy({ requireNotNull(it.groupId) }, StoredProfile::id),
)
