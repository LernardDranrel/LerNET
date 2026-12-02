package app.lernet.ui.routes

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheck
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.stringResource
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
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            context.packageManager.getInstalledApplications(0).map { info ->
                InstalledApp(
                    info.loadLabel(context.packageManager).toString(),
                    info.packageName,
                )
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        }
    }
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rule_pick_app)) },
        text = {
            Column {
                InstrumentField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.rule_search_app)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val visible = apps?.filter {
                    query.isBlank() ||
                        it.label.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
                if (visible == null) {
                    CircularProgressIndicator(Modifier.padding(16.dp))
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(visible, key = { it.packageName }) { app ->
                            val selected = app.packageName in values
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    onChange(if (selected) values - app.packageName else values + app.packageName)
                                }.padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                InstalledApplicationIcon(app.packageName)
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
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
