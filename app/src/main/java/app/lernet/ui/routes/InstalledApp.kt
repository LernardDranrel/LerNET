package app.lernet.ui.routes

import android.content.Context
import app.lernet.routing.PatternSign
import app.lernet.ui.components.applicationEntries

internal data class InstalledApp(val label: String?, val packageName: String)

internal fun installedApplications(context: Context): List<InstalledApp> =
    context.applicationEntries(includeSelf = true) { info, label -> InstalledApp(label, info.packageName) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { app: InstalledApp -> app.label.orEmpty() }.thenBy { it.packageName })

/** Only an actual package-manager entry can be used to look up an icon. */
internal fun orderedApps(installed: List<InstalledApp>, original: List<String>): List<InstalledApp> {
    val ids = original.map(PatternSign::body).filter(String::isNotBlank).toCollection(linkedSetOf())
    val byId = installed.associateBy { it.packageName }
    return ids.map { id -> byId[id] ?: InstalledApp(null, id) } + byId.values.filter { it.packageName !in ids }
}
