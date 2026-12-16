package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.ReleaseUpdates
import app.lernet.config.update.UpdateMonitor
import app.lernet.engine.text.SettingsWords
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.DeferredAnnouncement
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.ReleaseCheckPanel
import com.sun.jna.platform.win32.Shell32
import java.awt.Desktop
import java.io.InputStream
import java.io.OutputStream
import java.lang.Boolean.getBoolean
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.prefs.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal var desktopDiagnostic: (String) -> Unit = {}

/** The same UI serves installed and portable builds. A preview never launches the system installer. */
internal interface DesktopUpdateHost {
    val separate: Boolean
    val installed: Boolean
    fun openPage(url: String)
    suspend fun download(release: ClientRelease, progress: (Int) -> Unit): VerifiedInstaller
    fun recordDownload(success: Boolean, size: Long)
    fun runInstaller(verified: VerifiedInstaller)
}

internal object DesktopUpdates : DesktopUpdateHost {
    internal fun preferencesKey(studio: Boolean): String =
        if (studio) "app/lernet/studio/updates" else "app/lernet/updates"
    override val separate: Boolean get() = getBoolean("lernet.preview") || ReleaseUpdates.versionParts(version) == null
    private val preferences by lazy {
        val key = when {
            DesktopStore.studioPreview -> preferencesKey(true)
            DesktopStore.tapePreview -> "app/lernet/tape/updates"
            DesktopStore.cassettePreview -> "app/lernet/cassette/updates"
            separate -> "app/lernet/preview/updates"
            else -> preferencesKey(false)
        }
        Preferences.userRoot().node(key)
    }
    private val version by lazy {
        DesktopUpdates::class.java.getResourceAsStream("/lernet-version.txt")!!.bufferedReader().use { it.readText().trim() }
    }
    val monitor by lazy {
        UpdateMonitor(
            version,
            { preferences.getBoolean("automatic", !separate) }, {
                preferences.putBoolean("automatic", it)
                preferences.flush()
            },
            { preferences.getLong("lastCheck", 0) }, {
                preferences.putLong("lastCheck", it)
                preferences.flush()
            },
            note = { desktopDiagnostic(it) }, isolated = separate
        )
    }
    override val installed: Boolean by lazy {
        runCatching {
            Path.of(ProcessHandle.current().info().command().orElse(""))
                .toAbsolutePath().parent?.resolve("unins000.exe")?.let(Files::isRegularFile) == true
        }.getOrDefault(false)
    }

    override fun openPage(url: String) {
        Desktop.getDesktop().browse(URI(url))
    }
    override suspend fun download(release: ClientRelease, progress: (Int) -> Unit) =
        VerifiedInstaller.download(release, progress)

    override fun recordDownload(success: Boolean, size: Long) {
        runCatching {
            desktopDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.UPDATE_RESULT,
                    DiagKind.EDGE,
                    "outcome" to if (success) "fetched" else "fetch_fail",
                    "code" to size.toString(),
                )
            )
        }
    }

    internal fun copyVerified(
        input: InputStream,
        output: OutputStream,
        size: Long,
        digest: String,
        checkPath: () -> Unit = {},
        progress: (Int) -> Unit = {}
    ) {
        require(size in 1L..600_000_000L)
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        var last = -1
        while (true) {
            checkPath()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            check(total <= size) { "Размер установщика не совпадает с релизом" }
            hash.update(buffer, 0, count)
            output.write(buffer, 0, count)
            val percent = (total * 100 / size).toInt().coerceAtMost(99)
            if (percent != last) {
                progress(percent)
                last = percent
            }
        }
        checkPath()
        check(total == size && hash.digest().joinToString("") { "%02x".format(it) }.equals(digest, ignoreCase = true)) {
            "Проверка установщика не пройдена. Файл не будет запущен."
        }
        progress(100)
    }

    override fun runInstaller(verified: VerifiedInstaller) {
        check(installed && !separate)
        verified.handOff(::launch)
    }

    private fun launch(path: Path) {
        check(Shell32.INSTANCE.ShellExecute(null, "runas", path.toString(), null, path.parent.toString(), 1).toLong() > 32) {
            "Запуск установщика отменён или Windows не дала разрешение. Можно повторить обновление."
        }
    }
}

@Composable
internal fun DesktopUpdatePrompt(
    monitor: UpdateMonitor = DesktopUpdates.monitor,
    host: DesktopUpdateHost = DesktopUpdates,
    available: Boolean = true,
) {
    val state by monitor.state.collectAsState()
    var dismissed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(monitor, state.automatic) { if (state.automatic) monitor.watch() }
    state.release?.takeIf { state.announce && it.version != dismissed }?.let { release ->
        DeferredAnnouncement(release.version, available) {
            InstrumentDialog(
                onDismissRequest = { dismissed = release.version },
                title = { Text("Доступен LerNET v${release.version}") },
                scroll = rememberScrollState(), viewport = Modifier.testTag("update_prompt_body"),
                text = {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DesktopUpdateActions(release, host = host)
                    }
                },
                confirmButton = {
                    InstrumentAuxKey(
                        onClick = { dismissed = release.version },
                        modifier = Modifier.testTag("update_later")
                    ) { Text("Позже") }
                }
            )
        }
    }
}

@Composable
internal fun DesktopUpdateCard(monitor: UpdateMonitor = DesktopUpdates.monitor, host: DesktopUpdateHost = DesktopUpdates) {
    val state by monitor.state.collectAsState()
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (host.separate) {
            Text(
                "Эта сборка хранит настройки отдельно. Проверка показывает выпуски основной версии.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
        }
        SettingsSwitch(SettingsWords.UPDATES, "", state.automatic) { value ->
            scope.launch(Dispatchers.IO) { monitor.automatic(value) }
        }
        ReleaseCheckPanel(state) { scope.launch { monitor.check(manual = true) } }
        state.published?.let { DesktopUpdateActions(it, update = state.release != null, host = host) }
    }
}

@Composable
internal fun DesktopUpdateActions(release: ClientRelease, update: Boolean = true, host: DesktopUpdateHost = DesktopUpdates) {
    // A replacement asset can carry a different digest even under the same release number.
    key(release, host, update) { ReleaseActions(release, update, host) }
}

@Composable
private fun ReleaseActions(release: ClientRelease, update: Boolean, host: DesktopUpdateHost) {
    val scope = rememberCoroutineScope()
    var request by remember { mutableStateOf<Job?>(null) }
    var launching by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf<VerifiedInstaller?>(null) }
    var percent by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    val asset = release.windowsInstaller()
    DisposableEffect(Unit) {
        onDispose {
            request?.cancel()
            ready?.close()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (update && asset != null && !host.separate && host.installed) {
            Text("При установке VPN временно отключится. Ваши конфиги сохранятся.")
            val file = ready
            if (file != null) {
                Text(
                    "Размер и SHA-256 файла совпали с данными выпуска.",
                    style = MaterialTheme.typography.bodySmall
                )
                InstrumentCommand(
                    enabled = !launching, modifier = Modifier.testTag("update_launch"),
                    onClick = start@{
                        if (launching || ready !== file) return@start
                        launching = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { host.runInstaller(file) }
                                message = "Установщик запущен. Продолжите обновление в его окне."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                message = "Установка отменена или файл изменился. Можно скачать его заново."
                            } finally {
                                file.close()
                                ready = null
                                launching = false
                            }
                        }
                    }
                ) { Text("Запустить установщик") }
                if (!launching) {
                    InstrumentAuxKey({
                        if (!launching && ready === file) {
                            file.close()
                            ready = null
                        }
                    }, Modifier.testTag("update_discard")) { Text("Удалить скачанный файл") }
                }
            } else {
                InstrumentCommand(
                    enabled = request == null, modifier = Modifier.testTag("update_download"),
                    onClick = start@{
                        if (request != null || ready != null || launching) return@start
                        message = ""
                        percent = 0
                        val job = scope.launch(start = CoroutineStart.LAZY) {
                            val pending = coroutineContext[Job]
                            try {
                                val verified = host.download(release) { value -> if (request === pending) percent = value }
                                if (!isActive || request !== pending) {
                                    verified.close()
                                    return@launch
                                }
                                ready = verified
                                runCatching { host.recordDownload(true, asset.size) }
                            } catch (cancelled: CancellationException) {
                                if (request === pending) message = "Скачивание отменено."
                                throw cancelled
                            } catch (error: Exception) {
                                if (request === pending) {
                                    runCatching { host.recordDownload(false, asset.size) }
                                    message = UserText.of(error, "Не удалось получить установщик")
                                }
                            } finally {
                                if (request === pending) request = null
                            }
                        }
                        request = job
                        job.start()
                    }
                ) { Text(if (request == null) "Скачать и проверить" else "Скачиваем… $percent%") }
                request?.let { job ->
                    InstrumentAuxKey({
                        if (request === job) {
                            request = null
                            job.cancel()
                            message = "Скачивание отменено."
                        }
                    }, Modifier.testTag("update_cancel")) { Text("Отмена") }
                }
            }
        } else if (update && !host.separate) {
            val instruction = if (host.installed) {
                "В выпуске нет установщика с контрольной суммой. Подробности доступны на странице выпуска."
            } else {
                "Портативная версия. Скачайте ZIP со страницы выпуска, выйдите из LerNET через меню в трее и замените файлы. " +
                    "Конфиги сохранятся."
            }
            Text(instruction, style = MaterialTheme.typography.bodyMedium)
        }
        InstrumentKey(onClick = {
            runCatching { host.openPage(release.pageUrl) }
                .onSuccess { message = "" }.onFailure { message = "Не удалось открыть браузер" }
        }, modifier = Modifier.testTag("update_release")) { Text("Открыть выпуск v${release.version} на GitHub") }
        if (message.isNotBlank()) Text(message, Modifier.testTag("update_feedback"))
    }
}
