package app.lernet.ui.nav

import android.net.Uri

/** Shared by the routes and config editors, including SavedStateHandle restoration. */
internal const val PROFILE_ID_ARGUMENT = "profileId"

sealed class Dest(val route: String) {
    data object Home : Dest("home")

    data object Expert : Dest("expert")

    data object Import : Dest("import?folderId={folderId}") {
        const val FOLDER = "folderId"
        fun of(groupId: String? = null) = if (groupId == null) "import" else "import?folderId=${Uri.encode(groupId)}"
    }

    data object Settings : Dest("settings")

    data object Diag : Dest("diag") {
        const val MOMENT = "journal_moment"
    }

    data object Network : Dest("network")
    data object Trace : Dest("trace")
    data object SiteCheck : Dest("site-check")

    data object Apps : Dest("apps")

    data object Routes : Dest("routes/{$PROFILE_ID_ARGUMENT}") {
        fun of(profileId: String): String = "routes/${Uri.encode(profileId)}"
    }

    data object Config : Dest("config/{$PROFILE_ID_ARGUMENT}") {
        fun of(profileId: String): String = "config/${Uri.encode(profileId)}"
    }
}
