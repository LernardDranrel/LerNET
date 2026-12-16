package app.lernet.ui.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.components.rememberApplicationCatalogue
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.routes.InstalledApplicationIcon

internal data class DeviceApp(val label: String, val packageName: String, val system: Boolean, val listed: Boolean = true)

@Suppress("DEPRECATION")
private fun loadDeviceApps(context: Context): List<DeviceApp> {
    val pm = context.packageManager
    return pm.getInstalledApplications(0)
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .map { info ->
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                ?.takeIf(String::isNotBlank) ?: info.packageName
            val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                runCatching { pm.getLaunchIntentForPackage(info.packageName) }.getOrNull() == null
            DeviceApp(label, info.packageName, system)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

/** Pending and confirmed labels share the same height, even at 150% on a narrow phone. */
@Composable
private fun AppWriteStatus(saving: Boolean, failed: Boolean, changed: Boolean) {
    val style = MaterialTheme.typography.bodySmall
    val ready = stringResource(R.string.apps_reconnect)
    val pending = stringResource(R.string.settings_saving_apps)
    val measurer = rememberTextMeasurer()
    val stable = Modifier.fillMaxWidth().layout { measurable, constraints ->
        val other = if (saving) ready else pending
        val minimum = measurer.measure(other, style = style, constraints = constraints).size.height
        val label = measurable.measure(constraints)
        layout(label.width, maxOf(label.height, minimum)) { label.placeRelative(0, 0) }
    }
    Text(
        when {
            saving -> pending
            failed -> stringResource(R.string.settings_save_failed)
            else -> ready
        },
        stable.semantics { liveRegion = LiveRegionMode.Polite },
        color = when {
            saving -> MaterialTheme.colorScheme.tertiary
            failed -> MaterialTheme.colorScheme.error
            changed -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        style = style,
    )
}

/** Pure filter for the list (tested): search by name or package, system apps only on request. */
internal fun visibleApps(apps: List<DeviceApp>, query: String, showSystem: Boolean, bypass: Set<String>): List<DeviceApp> =
    apps.filter { app ->
        (showSystem || !app.system || app.packageName in bypass) &&
            (query.isBlank() || app.label.contains(query.trim(), true) || app.packageName.contains(query.trim(), true))
    }

/**
 * Audit R3: «Приложения через VPN» in three taps instead of building a rule. A checked app goes through
 * the VPN; an unchecked one is taken out of the VPN by Android itself (`exclude_package`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppsThroughVpnScreen(
    bypass: Set<String>,
    onChange: (Set<String>) -> Unit,
    onBack: () -> Unit,
    failure: SettingIssue? = null,
    saving: Boolean = false,
    catalogue: (Context) -> List<DeviceApp> = ::loadDeviceApps,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var beforeEdit by remember { mutableStateOf<Set<String>?>(null) }
    var onlyExceptions by rememberSaveable { mutableStateOf(false) }
    // A row may be the only way to undo a removal, even when Android no longer lists its package.
    var retained by remember(onlyExceptions) { mutableStateOf(emptySet<String>()) }
    var reset by remember(bypass) { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val snapshot = rememberApplicationCatalogue(reload, R.string.apps_failed, catalogue)
    val apps = snapshot.items
    val loadError = snapshot.issue
    LaunchedEffect(bypass.isEmpty(), retained.isEmpty()) {
        if (bypass.isEmpty() && retained.isEmpty()) onlyExceptions = false
    }
    // Pin the initial exception order while editing. A second tap at the same coordinates
    // must revert the same checkbox, not accidentally bypass a different app.
    val priority = beforeEdit ?: bypass
    val review = remember(bypass, retained) { bypass + retained }
    val visible = remember(apps, priority, review, query, showSystem, onlyExceptions) {
        val known = apps.orEmpty()
        val visibleIds = known.mapTo(mutableSetOf()) { it.packageName }
        val preserved = (review - visibleIds).sorted().map { DeviceApp(it, it, false, listed = false) }
        visibleApps(known + preserved, query, showSystem, review + priority)
            .filter { !onlyExceptions || it.packageName in review }
            .sortedBy { it.packageName !in priority }
    }
    fun set(next: Set<String>, clearAll: Boolean = false) {
        if (beforeEdit == null) beforeEdit = bypass
        if (clearAll) {
            retained = emptySet()
            onlyExceptions = false
        } else {
            retained += bypass - next
        }
        onChange(next)
    }
    if (reset) {
        InstrumentDialog(
            { reset = false },
            title = { Text(stringResource(R.string.apps_reset_title)) },
            scroll = rememberScrollState(), text = { Text(stringResource(R.string.apps_reset_detail, bypass.size)) },
            confirmButton = {
                InstrumentCommand({
                    reset = false
                    set(emptySet(), clearAll = true)
                }, Modifier.testTag("apps_reset_confirm")) {
                    Text(stringResource(R.string.apps_reset_confirm))
                }
            },
            dismissButton = {
                InstrumentAuxKey({ reset = false }, Modifier.testTag("apps_reset_cancel")) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            InstrumentPageBar(
                title = { Text(stringResource(R.string.apps_title)) },
                navigationIcon = {
                    InstrumentIconKey(onBack) { Icon(LerNetSymbols.arrowBack(), contentDescription = stringResource(R.string.back)) }
                },

            )
        },
    ) { padding ->
        val list = rememberLazyListState()
        val saveError = failure != null
        LaunchedEffect(failure) { if (saveError) list.scrollToItem(1) }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("apps_list"),
            state = list,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.apps_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                val changed = beforeEdit != null && bypass != beforeEdit
                AppWriteStatus(saving, saveError, changed)
            }
            item {
                InstrumentSearch(
                    query, { query = it }, stringResource(R.string.apps_search),
                    Modifier.fillMaxWidth().padding(top = 8.dp), wellHeight = 46.dp, inputModifier = Modifier.testTag("apps_query")
                )
            }
            item {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InstrumentChoice(
                        showSystem, { showSystem = !showSystem },
                        label = { Text(stringResource(R.string.apps_system)) },
                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).testTag("apps_system"),
                        enabled = !onlyExceptions
                    )
                    InstrumentChoice(
                        onlyExceptions, { onlyExceptions = !onlyExceptions },
                        label = { Text(stringResource(R.string.apps_only_exceptions, bypass.size)) },
                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).testTag("apps_exceptions"),
                        enabled = onlyExceptions || bypass.isNotEmpty()
                    )
                }
            }
            item {
                InstrumentAuxKey(
                    { reset = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("apps_reset"),
                    enabled = bypass.isNotEmpty()
                ) {
                    Text(stringResource(R.string.apps_all_on))
                }
            }
            if (onlyExceptions) {
                item {
                    Text(
                        stringResource(R.string.apps_review_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            val problem = loadError
            when {
                problem != null -> item {
                    Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
                    InstrumentAuxKey({ reload++ }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("apps_retry")) {
                        Text(stringResource(R.string.retry))
                    }
                }
                apps == null -> item { CircularProgressIndicator(Modifier.padding(16.dp)) }
                visible.isEmpty() -> item {
                    Text(
                        stringResource(if (query.isBlank()) R.string.apps_empty else R.string.search_profiles_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(visible, key = { it.packageName }) { app ->
                val through = app.packageName !in bypass
                InstrumentToggleRow(
                    through, { useTunnel ->
                        set(if (useTunnel) bypass - app.packageName else bypass + app.packageName)
                    }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("app_${app.packageName}"),
                    role = Role.Checkbox, indicatorFirst = false, gap = 12.dp
                ) {
                    if (app.listed) InstalledApplicationIcon(app.packageName)
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        if (app.label != app.packageName) {
                            Text(
                                app.packageName, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!app.listed && apps != null && problem == null) {
                            Text(
                                stringResource(R.string.apps_missing),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }
            }
        }
    }
}
