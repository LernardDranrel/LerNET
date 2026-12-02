package app.lernet.ui.settings

import app.lernet.ui.controls.InstrumentSwitch

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun EdgeAlertSetting(enabled: Boolean, change: (Boolean) -> Unit) {
    val context = LocalContext.current
    var awaiting by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val currentChange by rememberUpdatedState(change)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (awaiting) {
            awaiting = false
            val granted = Settings.canDrawOverlays(context)
            currentChange(granted)
            message = if (granted) "" else "Android не предоставил разрешение на показ поверх окон."
        }
    }
    val active = enabled && Settings.canDrawOverlays(context)
    Row(Modifier.fillMaxWidth().toggleable(active, role = Role.Switch) { next ->
        message = ""
        if (!next || Settings.canDrawOverlays(context)) currentChange(next)
        else {
            awaiting = true
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
            runCatching { launcher.launch(intent) }.onFailure { awaiting = false; message = "Этот экран разрешений недоступен на устройстве." }
        }
    }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text("Поверх экрана: beta", style = MaterialTheme.typography.titleSmall)
            Text(message.ifBlank { "При потере связи у края экрана появится знак. Нажмите для проверки или смены конфига." },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        InstrumentSwitch(active, onCheckedChange = null)
    }
}
