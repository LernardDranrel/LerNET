package app.lernet.ui.controls

enum class RoutePresentation(val title: String, val tag: String) {
    LIST("Список", "branch-list-open"),
    MAP("Схема", "branch-map-open");

    companion object {
        /** The old independent layout screen resumes on the editable board. */
        val default = MAP
        fun restore(saved: String?) = if (saved == LIST.name) LIST else default
    }
}
