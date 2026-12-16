package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import app.lernet.desktop.expert.ExpertConfirm
import app.lernet.desktop.expert.ExpertProtection
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.LightGuide
import java.nio.file.Path
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Used only before the library opens, while no controller, session or automatic restore exists. */
internal class LibraryGuardRecovery(
    private val root: Path,
    private val service: WindowsExpertProtection,
    private val administrator: () -> Boolean,
) {
    fun read() = WindowsGuardControl(root, service).read(tunnelPresent = false)

    @Synchronized
    fun restore(approval: GuardReading) {
        check(administrator()) { "Открой LerNET от имени администратора." }
        val guard = WindowsGuardControl(root, service)
        val evidence = approval.report
        check(
            evidence != null &&
                (!approval.preferenceKnown || approval.requested || evidence.state != ProtectionState.OFF) &&
                guard.read(tunnelPresent = false) == approval
        ) {
            "Состояние защиты изменилось. Проверь фильтры Windows ещё раз."
        }
        // The guardian must still independently confirm release of any native owner's lease.
        DesktopSessionMarks(root).invalidateExpert()
        guard.recover(evidence.persistentKeys) { administrator() }
    }
}

@Composable
internal fun LibraryProtectionDialog(
    administrator: Boolean,
    inspect: () -> GuardReading,
    recover: (GuardReading) -> Unit,
    close: () -> Unit,
) {
    val session = remember { GuardReview() }
    val scope = rememberCoroutineScope()
    fun refresh(approved: GuardReading? = null) = session.refresh(scope, approved, inspect, recover)
    val checking = session.checking
    val changing = session.changing
    val checked = session.checked
    val failure = session.failure
    LaunchedEffect(Unit) { refresh() }
    val visible = session.reading
    val current = visible?.present(ExpertProtection(), checked)
    val canRestore = administrator && visible?.report != null && current?.canRecover == true
    val idle = !checking && !changing
    val request = session.confirmation
    if (request != null) {
        ExpertConfirm(
            "Снять защиту Windows?",
            "LerNET снимет свои фильтры со всего компьютера. Приложения смогут выходить в сеть напрямую. " +
                "Это затронет и другие версии LerNET. Автоматический запуск последнего туннеля Эксперта будет отменён. " +
                "Файлы библиотеки останутся без изменений.",
            "Снять защиту", {
                session.confirmation = null
                refresh(request)
            }, { session.confirmation = null },
        )
        return
    }
    InstrumentDialog(
        onDismissRequest = { if (!changing) close() },
        title = { Text("Защита Windows") },
        scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (checking || changing) Text(if (checking) "Проверяем фильтры…" else "Снимаем защиту…")
                failure?.let { Text(it, Modifier.testTag("recovery_guard_problem"), color = LightGuide.warning) }
                if (current != null) {
                    Text(current.explanation, Modifier.testTag("recovery_guard_status"))
                    Text("Последняя проверка · $checked", color = LightGuide.muted)
                }
                if (!administrator) {
                    Text(
                        "Для изменения защиты запусти LerNET от имени администратора.",
                        Modifier.testTag("recovery_guard_permissions"), color = LightGuide.warning
                    )
                }
                if (canRestore) {
                    InstrumentKey(
                        { session.confirmation = visible }, Modifier.fillMaxWidth().testTag("recovery_guard_restore"),
                        enabled = idle
                    ) { Text("Снять защиту…") }
                }
            }
        },
        confirmButton = {
            InstrumentAuxKey(close, Modifier.testTag("recovery_guard_close"), enabled = !changing) { Text("Закрыть") }
        },
        dismissButton = {
            InstrumentAuxKey({ refresh() }, Modifier.testTag("recovery_guard_check"), enabled = idle) { Text("Проверить") }
        },
    )
}

private class GuardReview {
    var reading by mutableStateOf<GuardReading?>(null)
    var checked by mutableStateOf("")
    var checking by mutableStateOf(false)
    var changing by mutableStateOf(false)
    var failure by mutableStateOf<String?>(null)
    var confirmation by mutableStateOf<GuardReading?>(null)

    fun refresh(
        scope: CoroutineScope,
        approved: GuardReading?,
        inspect: () -> GuardReading,
        recover: (GuardReading) -> Unit,
    ) {
        if (checking || changing) return
        checking = approved == null
        changing = approved != null
        failure = null
        reading = null
        scope.launch {
            try {
                if (approved != null) failure = tryGuardRecovery(approved, recover)
                reading = withContext(Dispatchers.IO) { inspect() }
                checked = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (failure == null) failure = "Не удалось прочитать состояние защиты Windows."
            } finally {
                checking = false
                changing = false
            }
        }
    }
}

private suspend fun tryGuardRecovery(approved: GuardReading, recover: (GuardReading) -> Unit): String? =
    try {
        withContext(Dispatchers.IO) { recover(approved) }
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        UserText.withReason("Не удалось снять защиту", error)
    }
