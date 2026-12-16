package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Window
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.LibraryAccessPanel
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentDesk
import java.awt.Desktop
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No engine, startup registration, subscription scheduler, updates or tray until the user can read the library. */
@Composable
internal fun DesktopRecoveryWindow(
    store: DesktopStore,
    access: LibraryAccess,
    instance: DesktopInstance?,
    onResult: (LibraryAccess) -> Unit,
    close: () -> Unit,
) {
    val size = DesktopWindowSize.RECOVERY.rememberState()
    Window(title = "${DesktopStore.windowLabel} · Библиотека", state = size, onCloseRequest = close) {
        LaunchedEffect(instance) {
            WindowsTitleBar.dark(window)
            instance?.activations?.collect {
                size.isMinimized = false
                window.toFront()
                window.requestFocus()
            }
        }
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography, shapes = InstrumentShapes) {
            val guard = remember(store) {
                LibraryGuardRecovery(store.recoveryDirectory, WindowsExpertProtection()) { WindowsElevation.isElevated }
            }
            DesktopLibraryRecovery(access, { store.inspect(it) }, {
                Desktop.getDesktop().open(store.workDirectory().toFile())
            }, onResult, protection = { dismiss ->
                LibraryProtectionDialog(WindowsElevation.isElevated, guard::read, guard::restore, dismiss)
            })
        }
    }
}

@Composable
internal fun DesktopLibraryRecovery(
    access: LibraryAccess,
    inspect: (LibraryAccess.Previous?) -> LibraryAccess,
    openDirectory: () -> Unit,
    onResult: (LibraryAccess) -> Unit,
    protection: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
) {
    val previous = access as? LibraryAccess.Previous
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var folderProblem by remember { mutableStateOf(false) }
    var checkingProtection by remember { mutableStateOf(false) }
    fun read(approval: LibraryAccess.Previous?) {
        if (reading || checkingProtection) return
        reading = true
        folderProblem = false
        scope.launch {
            try {
                onResult(withContext(Dispatchers.IO) { inspect(approval) })
            } finally {
                reading = false
            }
        }
    }
    val retry: (() -> Unit)? = if (reading) null else ({ read(previous) })
    LibraryAccessPanel(
        access.caption(reading), Modifier.fillMaxSize().instrumentDesk(), hint = access.hint(reading), retry = retry,
        retryLabel = if (previous != null) "Восстановить копию" else "Повторить"
    ) {
        if (!reading) {
            if (previous != null) {
                InstrumentAuxKey(
                    { read(null) },
                    Modifier.fillMaxWidth().testTag("library_read_again")
                ) { Text("Перечитать исходный файл") }
            }
            InstrumentAuxKey({
                folderProblem = runCatching(openDirectory).isFailure
            }, Modifier.fillMaxWidth().testTag("library_directory")) { Text("Открыть папку LerNET") }
            if (folderProblem) Text("Не удалось открыть папку. Проверьте права доступа.", color = LightGuide.warning)
            if (protection != null) {
                InstrumentAuxKey(
                    { checkingProtection = true },
                    Modifier.fillMaxWidth().testTag("library_guard")
                ) { Text("Проверить защиту Windows") }
            }
        }
    }
    if (checkingProtection && protection != null) protection { checkingProtection = false }
}

private fun LibraryAccess.caption(reading: Boolean): String = when {
    reading -> "Открываем библиотеку…"
    this is LibraryAccess.Previous && changed -> "Копия изменилась"
    this is LibraryAccess.Previous -> "Есть резервная копия"
    this == LibraryAccess.Damaged -> "Библиотека повреждена"
    else -> "Нет доступа к библиотеке"
}

private fun LibraryAccess.hint(reading: Boolean): String? = when {
    reading -> null
    this is LibraryAccess.Previous -> {
        val date = DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm").withZone(ZoneId.systemDefault()).format(timestamp)
        "$date\nПапки · $groups     Кассеты · ${profiles}\n\n" +
            "После восстановления откроются прежние конфиги и настройки. Подписки продолжат обновляться по расписанию. " +
            "Если исходный файл сохранился, LerNET оставит его рядом. VPN и Эксперт потребуется включить вручную."
    }
    this == LibraryAccess.Damaged ->
        "Сохраните исходные файлы отдельно. Верните рабочий state.json в папку LerNET и повторите чтение."
    else -> "Проверьте доступ к папке LerNET и свободное место. Закройте программы, которые удерживают state.json."
}
