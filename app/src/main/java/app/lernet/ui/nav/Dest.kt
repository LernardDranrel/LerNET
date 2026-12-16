package app.lernet.ui.nav

import android.net.Uri

sealed class Dest(val route: String) {
    data object Home : Dest("home")

    data object Expert : Dest("expert")

    data object Import : Dest("import?folderId={folderId}") {
        const val FOLDER = "folderId"
        fun of(groupId: String? = null) = if (groupId == null) "import" else "import?folderId=${Uri.encode(groupId)}"
    }

    data object Settings : Dest("settings")

    data object Diag : Dest("diag")

    data object Network : Dest("network")
    data object Trace : Dest("trace")
    data object SiteCheck : Dest("site-check")

    /** Audit R3: «Приложения через VPN». */
    data object Apps : Dest("apps")

    data object Routes : Dest("routes/{profileId}") {
        fun of(profileId: String): String = "routes/${Uri.encode(profileId)}"
    }

    data object Config : Dest("config/{profileId}") {
        fun of(profileId: String): String = "config/${Uri.encode(profileId)}"
    }
}
