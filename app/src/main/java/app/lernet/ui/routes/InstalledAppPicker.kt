package app.lernet.ui.routes

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheck
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.motion.motionTween
import app.lernet.ui.motion.rememberReduceMotion

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.icons.LerNetSymbols
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledApp(val label: String, val packageName: String)

@Composable
internal fun AppSelectionField(values: List<String>, onChange: (List<String>) -> Unit) {
    var pickerOpen by remember { mutableStateOf(false) }
    InstrumentKey(onClick = { pickerOpen = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.rule_pick_app), Modifier.weight(1f))
        Icon(LerNetSymbols.expandMore(), contentDescription = null)
    }
    if (pickerOpen) {
        InstalledAppDialog(values, onChange, onDismiss = { pickerOpen = false })
    }
}

@Composable
private fun InstalledAppDialog(values: List<String>, onChange: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var accessDenied by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(context) {
        try {
            apps = withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                context.packageManager.getInstalledApplications(0).map { info ->
                    InstalledApp(info.loadLabel(context.packageManager).toString(), info.packageName)
                }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            }
        } catch (_: SecurityException) {
            accessDenied = true
            apps = emptyList()
        }
    }
    val type = MaterialTheme.typography
    val rowHeight = with(LocalDensity.current) {
        maxOf(52.dp, type.bodyMedium.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() + 10.dp)
    }
    val viewport by animateDpAsState(rowHeight * (apps?.size ?: 1).coerceIn(1, 7),
        animationSpec = motionTween(rememberReduceMotion(), 180), label = "appPickerViewport")
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rule_pick_app)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                InstrumentSearch(query, { query = it }, stringResource(R.string.rule_search_app), Modifier.fillMaxWidth(), wellHeight = 46.dp)
                val visible = apps?.filter {
                    query.isBlank() ||
                        it.label.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
                Box(Modifier.fillMaxWidth().height(viewport).testTag("app_picker_viewport"), contentAlignment = Alignment.Center) {
                    if (visible == null) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else if (visible.isEmpty()) {
                        Text(stringResource(if (accessDenied) R.string.rule_apps_unavailable else R.string.search_profiles_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    } else LazyColumn(Modifier.fillMaxSize()) {
                        items(visible, key = { it.packageName }) { app ->
                            val selected = app.packageName in values
                            Row(
                                Modifier.fillMaxWidth().height(rowHeight).clickable {
                                    onChange(if (selected) values - app.packageName else values + app.packageName)
                                }.padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                InstalledApplicationIcon(app.packageName)
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                InstrumentCheck(
                                    checked = selected,
                                    onCheckedChange = {
                                        onChange(if (selected) values - app.packageName else values + app.packageName)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { InstrumentAuxKey(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}
