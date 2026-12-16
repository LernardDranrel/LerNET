package app.lernet.ui.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.getValue
import app.lernet.ui.components.applicationEntries

internal data class DeviceApp(val label: String, val packageName: String, val system: Boolean, val listed: Boolean = true)

internal fun loadDeviceApps(context: Context): List<DeviceApp> =
    context.applicationEntries(includeSelf = false) { info, label ->
        val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
            runCatching { context.packageManager.getLaunchIntentForPackage(info.packageName) }.getOrNull() == null
        DeviceApp(label, info.packageName, system)
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })

/** Pure filter for the list (tested): search by name or package, system apps only on request. */
internal fun visibleApps(apps: List<DeviceApp>, query: String, showSystem: Boolean, bypass: Set<String>): List<DeviceApp> =
    apps.filter { app ->
        (showSystem || !app.system || app.packageName in bypass) &&
            (query.isBlank() || app.label.contains(query.trim(), true) || app.packageName.contains(query.trim(), true))
    }

internal fun orderedExceptions(
    known: List<DeviceApp>,
    review: Set<String>,
    priority: Set<String>,
    query: String,
    showSystem: Boolean,
    onlyExceptions: Boolean,
): List<DeviceApp> {
    val visibleIds = known.mapTo(mutableSetOf()) { it.packageName }
    val preserved = (review - visibleIds).sorted().map { DeviceApp(it, it, false, listed = false) }
    return visibleApps(known + preserved, query, showSystem, review + priority)
        .filter { !onlyExceptions || it.packageName in review }
        .sortedBy { it.packageName !in priority }
}
