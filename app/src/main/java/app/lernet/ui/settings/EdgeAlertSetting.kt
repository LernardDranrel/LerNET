package app.lernet.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ToggleLayout

private fun overlayAccess(context: Context) =
    runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

@Composable
internal fun rememberOverlayAccess(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var granted by remember(context) { mutableStateOf(overlayAccess(context)) }
    DisposableEffect(context, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = overlayAccess(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return granted
}

@Composable
internal fun EdgeAlertSetting(enabled: Boolean, granted: Boolean, change: (Boolean) -> Unit) {
    val context = LocalContext.current
    var awaiting by rememberSaveable { mutableStateOf(false) }
    var message by remember(granted) { mutableIntStateOf(0) }
    val currentChange by rememberUpdatedState(change)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (awaiting) {
            awaiting = false
            if (overlayAccess(context)) {
                currentChange(true)
                message = 0
            } else {
                message = R.string.settings_alert_denied
            }
        }
    }
    val active = enabled && granted
    val hint = when {
        message != 0 -> message
        enabled && !granted -> R.string.settings_alert_denied
        else -> R.string.settings_alert_help
    }
    InstrumentToggleRow(
        active,
        { next ->
            message = 0
            if (!next || overlayAccess(context)) {
                currentChange(next)
            } else {
                awaiting = true
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
                runCatching { launcher.launch(intent) }.onFailure {
                    awaiting = false
                    message = R.string.settings_alert_missing
                }
            }
        },
        Modifier.fillMaxWidth().testTag("settings_edge_alert"),
        enabled = !awaiting,
        layout = ToggleLayout(padding = PaddingValues(vertical = 10.dp)),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_alert_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(hint), style = MaterialTheme.typography.bodySmall,
                color = if (hint == R.string.settings_alert_help) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    LightGuide.warning
                }
            )
        }
    }
    if (enabled && !granted) {
        InstrumentAuxKey(
            onClick = {
                awaiting = false
                message = 0
                currentChange(false)
            },
            modifier = Modifier.fillMaxWidth().testTag("settings_edge_disable")
        ) {
            Text(stringResource(R.string.settings_alert_disable))
        }
    }
}
