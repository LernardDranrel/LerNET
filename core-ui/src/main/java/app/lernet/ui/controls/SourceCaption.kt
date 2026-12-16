package app.lernet.ui.controls

import app.lernet.config.model.LibraryLabels

class SourceCaption(val name: String, val folder: String?, private val owner: String?) {
    fun label(moment: String): String = when {
        folder != null -> "$moment · $folder"
        owner != null -> "$moment · кассета из «$owner»"
        else -> moment
    }
}

fun LibraryLabels.sourceCaption(profileId: String, fallback: String, folderId: String?) =
    SourceCaption(profiles[profileId] ?: fallback, folders[folderId], owner(profileId))
