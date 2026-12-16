package app.lernet.ui.controls

class SiteCheckNavigation(
    val onBack: () -> Unit,
    val onOpenJournal: (() -> Unit)? = null,
    val onOpenRules: (() -> Unit)? = null,
)
