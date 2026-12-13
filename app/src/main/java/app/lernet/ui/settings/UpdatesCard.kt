package app.lernet.ui.settings

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSwitch

import android.content.Context
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import app.lernet.engine.redact.LerNetLog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.lernet.BuildConfig
import app.lernet.config.update.UpdateMonitor
import kotlinx.coroutines.launch

private object AndroidUpdates {
    val studio = BuildConfig.APPLICATION_ID == "app.lernet.preview.studio"
    private var instance: UpdateMonitor? = null
    @Synchronized fun monitor(context: Context): UpdateMonitor {
        return instance ?: run {
            val prefs = context.applicationContext.getSharedPreferences("client-updates", Context.MODE_PRIVATE)
            UpdateMonitor(BuildConfig.VERSION_NAME,
                { prefs.getBoolean("automatic", !studio) }, { prefs.edit().putBoolean("automatic", it).apply() },
                { prefs.getLong("lastCheck", 0) }, { prefs.edit().putLong("lastCheck", it).apply() },
                note = { LerNetLog.i("update", it) },
            )
        }.also { instance = it }
    }
}

@Composable
fun AndroidUpdatePrompt() {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val monitor = remember { AndroidUpdates.monitor(context) }
    val state by monitor.state.collectAsState()
    var dismissed by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { monitor.check() }
    state.release?.takeIf { it.version != dismissed }?.let { release ->
        InstrumentDialog(onDismissRequest = { dismissed = release.version },
            title = { Text("Доступен LerNET v${release.version}") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (AndroidUpdates.studio) "Это выпуск основной версии. У Студии отдельная библиотека. Обновить её основным выпуском нельзя."
                    else "Откроется релиз на GitHub. Скачайте APK и подтвердите обновление в Android. Конфиги сохранятся.")
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { InstrumentAuxKey(onClick = {
                runCatching { uri.openUri(release.pageUrl) }.onSuccess { dismissed = release.version }
                    .onFailure { error = "Не удалось открыть браузер" }
            }) { Text("Открыть релиз") } },
            dismissButton = { InstrumentAuxKey(onClick = { dismissed = release.version }) { Text("Позже") } })
    }
}

/** Settings «Приложение» group (mockup m2): the update check as list rows, same facts as the old card. */
@Composable
fun UpdatesRows() {
    if (AndroidUpdates.studio) Text("Студия хранит настройки отдельно. Проверка показывает выпуски основной версии.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val monitor = remember { AndroidUpdates.monitor(context) }
    val state by monitor.state.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Switch) { monitor.automatic(!state.automatic) },
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(stringResource(app.lernet.R.string.settings_updates_row), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        InstrumentSwitch(state.automatic, onCheckedChange = null)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        InstrumentAuxKey(onClick = { scope.launch { monitor.check(manual = true) } }, enabled = !state.checking,
            modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(app.lernet.R.string.settings_updates_now)) }
    }
    state.release?.let { release ->
        InstrumentCommand(onClick = { runCatching { uri.openUri(release.pageUrl) }.onFailure { error = "Не удалось открыть браузер" } },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) { Text("Открыть релиз v${release.version} и скачать APK") }
    }
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
}
