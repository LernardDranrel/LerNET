package app.lernet.ui.routes

import android.content.Context
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.ConditionKind
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePatterns
import app.lernet.ui.components.rememberApplicationCatalogue
import app.lernet.ui.controls.DialogList
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.motion.motionTween
import app.lernet.ui.motion.rememberReduceMotion

internal data class InstalledApp(val label: String?, val packageName: String)

@Suppress("DEPRECATION")
private fun installedApplications(context: Context): List<InstalledApp> {
    val packages = context.packageManager
    return packages.getInstalledApplications(0).distinctBy { it.packageName }.map { info ->
        val label = runCatching { info.loadLabel(packages).toString() }.getOrNull()
            ?.takeIf(String::isNotBlank) ?: info.packageName
        InstalledApp(label, info.packageName)
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { app: InstalledApp -> app.label.orEmpty() }.thenBy { it.packageName })
}

/** Only an actual package-manager entry can be used to look up an icon. */
private fun orderedApps(installed: List<InstalledApp>, original: List<String>): List<InstalledApp> {
    val ids = original.map(PatternSign::body).filter(String::isNotBlank).toCollection(linkedSetOf())
    val byId = installed.associateBy { it.packageName }
    return ids.map { id -> byId[id] ?: InstalledApp(null, id) } + byId.values.filter { it.packageName !in ids }
}

@Composable
internal fun AppSelectionField(
    values: List<String>,
    single: Boolean = false,
    onChange: (List<String>) -> Unit,
) {
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    InstrumentKey(onClick = { pickerOpen = true }, modifier = Modifier.fillMaxWidth().testTag("route_app_pick")) {
        Text(stringResource(R.string.rule_pick_app), Modifier.weight(1f))
        Icon(LerNetSymbols.expandMore(), contentDescription = null)
    }
    if (pickerOpen) {
        InstalledAppDialog(values, single, onChange, onDismiss = { pickerOpen = false })
    }
}

@Composable
internal fun InstalledAppDialog(
    values: List<String>,
    single: Boolean,
    onChange: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    read: (Context) -> List<InstalledApp> = ::installedApplications,
) {
    var reload by remember { mutableIntStateOf(0) }
    val snapshot = rememberApplicationCatalogue(reload, R.string.rule_app_picker_failed, read)
    val problem = snapshot.issue
    val all = remember(snapshot.items, values) { snapshot.items?.let { orderedApps(it, values) } }
    var query by rememberSaveable { mutableStateOf("") }
    var draft by rememberSaveable(values) { mutableStateOf(values.toList()) }
    // A second tap on the same row must undo the change, including the last selected package.
    var review by rememberSaveable(values) { mutableStateOf<List<String>?>(null) }
    val marks = remember(values, draft, single) { AppMarks(values, draft, single) }
    val visible = remember(all, query, review) {
        val ids = review?.toSet()
        val search = query.trim()
        all?.filter { app ->
            (ids == null || app.packageName in ids) &&
                (app.label.orEmpty().contains(search, true) || app.packageName.contains(search, true))
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query, review, reload) { list.scrollToItem(0) }
    // Reserve room using the full list, including stored values. Searching and ticking never resize the window.
    val extra = when {
        problem != null -> 2
        values.isNotEmpty() -> 1
        else -> 0
    }
    val slots = ((all?.size ?: values.size) + extra).coerceIn(1, 7)
    val page = AppPickerPage(visible, problem, slots)
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = {
            if (single) {
                Text(stringResource(R.string.rule_block_app))
            } else {
                AppSelectionTabs(review != null, marks.selected.size) { chosen ->
                    review = if (chosen) marks.selected.keys.toList() else null
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                InstrumentSearch(
                    query, { query = it }, stringResource(R.string.rule_search_app), Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    inputModifier = Modifier.testTag("route_app_search"), wellHeight = 46.dp,
                )
                AppResults(page, marks, list, { reload++ }) { id, include ->
                    draft = when {
                        !single -> RoutePatterns.select(draft, id)
                        include -> listOf(id)
                        else -> emptyList()
                    }
                }
            }
        },
        dismissButton = {
            InstrumentAuxKey(onDismiss, Modifier.testTag("route_app_cancel")) { Text(stringResource(R.string.cancel)) }
        },
        confirmButton = {
            InstrumentCommand({
                if (draft != values) onChange(draft)
                onDismiss()
            }, Modifier.testTag("route_app_apply")) { Text(stringResource(R.string.done)) }
        },
    )
}

private data class AppPickerPage(val visible: List<InstalledApp>?, val problem: Int?, val slots: Int)

private class AppMarks(original: List<String>, draft: List<String>, val single: Boolean) {
    val selected = draft.associateBy(PatternSign::body)
    val exceptions = original.filter(PatternSign::negated).mapTo(mutableSetOf(), PatternSign::body)
}

@Composable
private fun AppResults(
    page: AppPickerPage,
    marks: AppMarks,
    list: LazyListState,
    retry: () -> Unit,
    change: (String, Boolean) -> Unit,
) {
    val type = MaterialTheme.typography
    val rowHeight = with(LocalDensity.current) {
        maxOf(52.dp, type.bodyMedium.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() + 10.dp)
    }
    val viewport by animateDpAsState(
        rowHeight * page.slots,
        animationSpec = motionTween(rememberReduceMotion(), 180),
        label = "appPickerViewport",
    )
    val visible = page.visible
    val problem = page.problem
    Box(Modifier.fillMaxWidth().height(viewport).testTag("app_picker_viewport"), contentAlignment = Alignment.Center) {
        if (visible == null) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else if (visible.isEmpty() && problem == null) {
            Text(
                stringResource(R.string.search_profiles_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = type.bodySmall,
            )
        } else {
            DialogList(Modifier.fillMaxSize().testTag("route_app_rows"), state = list) {
                if (problem != null) {
                    item {
                        Text(stringResource(problem), color = MaterialTheme.colorScheme.error, style = type.bodySmall)
                        InstrumentAuxKey(retry, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("route_app_retry")) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
                items(visible, key = { it.packageName }) { app ->
                    AppChoiceRow(app, marks, problem != null, rowHeight) { include -> change(app.packageName, include) }
                }
            }
        }
    }
}

@Composable
private fun AppChoiceRow(app: InstalledApp, marks: AppMarks, unavailable: Boolean, rowHeight: Dp, change: (Boolean) -> Unit) {
    val current = marks.selected[app.packageName]
    val allowed = marks.single || RoutePatterns.token(ConditionKind.APP, app.packageName) != null
    InstrumentToggleRow(
        current != null,
        change,
        Modifier.fillMaxWidth().heightIn(min = rowHeight).testTag("route_app_" + app.packageName),
        allowed || current != null,
        Role.Checkbox,
        indicatorFirst = false,
        gap = 8.dp,
        padding = PaddingValues(vertical = 5.dp),
    ) {
        if (app.label != null) InstalledApplicationIcon(app.packageName)
        Column(Modifier.weight(1f)) {
            AppDescription(app, unavailable, allowed)
            if (app.packageName in marks.exceptions) AppSign(current)
        }
    }
}

@Composable
private fun AppSign(current: String?) {
    val except = stringResource(R.string.rule_except_app)
    val status = when {
        current == null -> stringResource(R.string.rule_app_removed)
        PatternSign.negated(current) -> except
        else -> stringResource(R.string.rule_app_included)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = MaterialTheme.typography.bodySmall
        val measure = rememberTextMeasurer()
        val width = constraints.maxWidth
        val lines = remember(style, width, measure, except) {
            measure.measure(except, style, constraints = Constraints(maxWidth = width)).lineCount
        }
        Text(status, style = style, color = MaterialTheme.colorScheme.tertiary, minLines = lines)
    }
}

@Composable
private fun AppSelectionTabs(review: Boolean, count: Int, select: (Boolean) -> Unit) {
    val all = stringResource(R.string.rule_apps_all)
    val chosen = stringResource(R.string.rule_apps_selected, count)
    val allDescription = stringResource(R.string.rule_apps_all_accessibility)
    val selection = stringResource(R.string.rule_apps_selected_accessibility, count)
    InstrumentTabs(
        listOf(false, true), review, { if (it) chosen else all }, select,
        tag = { if (it) "route_app_selected" else "route_app_all" },
        enabled = { !it || count > 0 || review },
        accessibilityTitle = { if (it) selection else allDescription },
        scrollWhenNarrow = false,
    )
}

@Composable
private fun AppDescription(app: InstalledApp, unavailable: Boolean, allowed: Boolean) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    Text(app.label ?: app.packageName, style = type.bodyMedium)
    if (app.label == null) {
        val note = if (unavailable) R.string.rule_apps_saved else R.string.apps_missing
        Text(stringResource(note), style = type.bodySmall, color = colors.tertiary)
    } else if (app.label != app.packageName) {
        Text(app.packageName, style = type.bodySmall, color = colors.onSurfaceVariant)
    }
    if (!allowed) Text(stringResource(R.string.rule_app_too_short), style = type.bodySmall, color = colors.error)
}
