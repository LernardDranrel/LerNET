package app.lernet.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.config.update.UpdateMonitor
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.commitSetting
import app.lernet.ui.controls.DeferredAnnouncement
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.ReleaseCheckPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private object AndroidUpdates {
    val separate = BuildConfig.APPLICATION_ID != "app.lernet"
    private var instance: UpdateMonitor? = null

    @Synchronized fun monitor(context: Context): UpdateMonitor = instance ?: run {
        val app = context.applicationContext
        val prefs by lazy { app.getSharedPreferences("client-updates", Context.MODE_PRIVATE) }
        UpdateMonitor(
            BuildConfig.VERSION_NAME,
            { prefs.getBoolean("automatic", !separate) }, { check(prefs.commitSetting("automatic", it)) },
            { prefs.getLong("lastCheck", 0) }, { check(prefs.commitSetting("lastCheck", it)) },
            note = { LerNetLog.i("update", it) }, isolated = separate,
        )
    }.also { instance = it }
}

@Composable
private fun rememberUpdates(): UpdateMonitor {
    val context = LocalContext.current.applicationContext
    return remember(context) { AndroidUpdates.monitor(context) }
}

@Composable
fun AndroidUpdatePrompt(monitor: UpdateMonitor = rememberUpdates(), available: Boolean = true) {
    val uri = LocalUriHandler.current
    val state by monitor.state.collectAsState()
    var dismissed by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember(state.release) { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(monitor, lifecycle, state.automatic) {
        if (state.automatic) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { monitor.watch() }
    }
    state.release?.takeIf { state.announce && it.version != dismissed }?.let { release ->
        DeferredAnnouncement(release.version, available) {
            InstrumentDialog(
                onDismissRequest = { dismissed = release.version },
                title = { Text("Доступен LerNET v${release.version}") },
                scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.testTag("update_prompt_body")),
                text = {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Откроется релиз на GitHub. Скачайте APK и подтвердите обновление в Android. Конфиги сохранятся.")
                        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    InstrumentAuxKey(
                        modifier = Modifier.testTag("update_release"),
                        onClick = open@{
                            if (monitor.state.value.release != release || !monitor.state.value.announce) return@open
                            runCatching { uri.openUri(release.pageUrl) }.onSuccess { dismissed = release.version }
                                .onFailure { error = "Не удалось открыть браузер" }
                        }
                    ) { Text("Открыть релиз") }
                },
                dismissButton = {
                    InstrumentAuxKey(
                        onClick = { dismissed = release.version },
                        modifier = Modifier.testTag("update_later")
                    ) { Text("Позже") }
                }
            )
        }
    }
}

/** Settings «Приложение» group (mockup m2): the update check as list rows, same facts as the old card. */
@Composable
fun UpdatesRows(monitor: UpdateMonitor = rememberUpdates()) {
    if (AndroidUpdates.separate) {
        Text(
            "Эта сборка хранит настройки отдельно. Проверка показывает выпуски основной версии.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
    }
    val uri = LocalUriHandler.current
    val state by monitor.state.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember(state.published?.version) { mutableStateOf("") }
    InstrumentToggleRow(state.automatic, { next ->
        scope.launch(Dispatchers.IO) { monitor.automatic(next) }
    }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("settings_updates_auto")) {
        Text(
            stringResource(R.string.settings_updates_row),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
    }
    ReleaseCheckPanel(state) { scope.launch { monitor.check(manual = true) } }
    state.published?.let { release ->
        InstrumentCommand(
            onClick = open@{
                if (monitor.state.value.published != release) return@open
                runCatching { uri.openUri(release.pageUrl) }.onSuccess { error = "" }.onFailure { error = "Не удалось открыть браузер" }
            },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("settings_release_open")
        ) {
            Text(
                if (state.release != null) {
                    "Открыть выпуск v${release.version} и скачать APK"
                } else {
                    "Открыть выпуск v${release.version} на GitHub"
                }
            )
        }
    }
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
}
