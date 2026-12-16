package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.engine.text.ExpertWords
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.HostOptions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.NumberPresentation
import java.util.UUID
import kotlinx.coroutines.delay

/** Credentials live in the open form only, outside saveable UI state. */
internal class ExternalExitDraft(
    val original: ExpertExternalProfile?,
    private val initialKind: ExternalExitKind,
) {
    val initial = original?.request
    var kind by mutableStateOf(initial?.kind ?: initialKind)
    var name by mutableStateOf(initial?.name.orEmpty())
    var host by mutableStateOf(initial?.host.orEmpty())
    private val initialPort = initial?.port?.takeIf { it > 0 }?.toString()
        ?: if (initialKind == ExternalExitKind.HTTP) "8080" else "1080"
    var port by mutableStateOf(initialPort)
    var portEdited by mutableStateOf(false)
    var auth by mutableStateOf(!initial?.username.isNullOrEmpty() || !initial?.password.isNullOrEmpty())
    var username by mutableStateOf(initial?.username.orEmpty())
    var password by mutableStateOf(initial?.password.orEmpty())
    var revealPassword by mutableStateOf(false)
    var tls by mutableStateOf(initial?.tls ?: false)
    var binding by mutableStateOf(initial?.binding)
    var dns by mutableStateOf(initial?.dnsServer.orEmpty())
    var pendingToken by mutableStateOf<String?>(null)
    var localFailure by mutableStateOf<String?>(null)
    val corporate get() = kind == ExternalExitKind.CORPORATE_INTERFACE

    val modified get() = kind != (initial?.kind ?: initialKind) ||
        name != initial?.name.orEmpty() ||
        host != initial?.host.orEmpty() ||
        port != initialPort ||
        auth != (!initial?.username.isNullOrEmpty() || !initial?.password.isNullOrEmpty()) ||
        username != initial?.username.orEmpty() ||
        password != initial?.password.orEmpty() ||
        tls != (initial?.tls ?: false) ||
        binding != initial?.binding ||
        dns != initial?.dnsServer.orEmpty()

    fun request() = ExternalExitRequest(
        kind, name.trim(), host.trim(), port.toIntOrNull() ?: 0,
        if (auth && !corporate) username else "", if (auth && !corporate) password else "",
        tls = tls && kind == ExternalExitKind.HTTP, binding = if (corporate) binding else null,
        dnsServer = dns.trim().takeIf { corporate && it.isNotBlank() }
    )

    fun errors(state: ExpertUiState, request: ExternalExitRequest): List<String> {
        val selectedInterface = state.interfaces.firstOrNull { sameBinding(it.binding, binding) }
        val retainedBinding = original != null && sameBinding(initial?.binding, binding)
        return ExternalExitProfiles.validateEditor(request, auth) + buildList {
            if (original != null && original !in state.externalProfiles) {
                add(
                    "Конфиг изменился или удалён. Откройте свежие данные в библиотеке."
                )
            }
            if (original != null && state.subscriptionOwns(original.id)) add("Редактировать можно только копию конфига подписки.")
            if (corporate && selectedInterface?.eligible != true && !retainedBinding) {
                add("Обнови список и выбери доступный подтверждённый интерфейс Windows.")
            }
        }
    }

    fun save(state: ExpertUiState, request: ExternalExitRequest, onIntent: (ExpertIntent) -> Unit) {
        if (original != null && (original !in state.externalProfiles || state.subscriptionOwns(original.id))) return
        if (pendingToken != null || state.externalSavePending != null) return
        val token = UUID.randomUUID().toString()
        pendingToken = token
        localFailure = null
        onIntent(ExpertIntent.SaveExternalExit(original?.id, request, token, original?.fingerprint))
    }
}

@Composable
internal fun ExpertExternalExitEditor(
    original: ExpertExternalProfile?,
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    onDismiss: () -> Unit,
    initialKind: ExternalExitKind = ExternalExitKind.SOCKS5,
) {
    val draft = remember { ExternalExitDraft(original, initialKind) }
    draft.Editor(state, onIntent, onDismiss)
}

@Composable
private fun ExternalExitDraft.Editor(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(revealPassword, auth) {
        if (revealPassword && auth) delay(12_000)
        revealPassword = false
    }
    var delayed by remember(pendingToken) { mutableStateOf(false) }
    LaunchedEffect(pendingToken) {
        if (pendingToken != null) {
            revealPassword = false
            delay(12_000)
            delayed = true
        }
    }
    val editable = pendingToken == null && state.externalSavePending == null
    WatchSave(state, onIntent, onDismiss)
    val request = request()
    val errors = errors(state, request)
    RouteEditorModal(
        if (original == null) ExpertWords.EXTERNAL_ADD else ExpertWords.EXTERNAL_EDIT,
        onDismiss,
        RouteCommit(
            {
                save(state, request, onIntent)
            },
            canSave = errors.isEmpty() && editable && !state.busy,
            saveText = "Сохранить конфиг",
            modified = modified && !delayed,
            pending = pendingToken != null && !delayed,
        ),
    ) {
        Header(delayed, editable)
        if (corporate) InterfaceFields(state, editable, onIntent) else ProxyFields(editable)
        if (errors.isNotEmpty()) ExpertMessage("Проверь поля", errors.joinToString("\n"), error = true)
    }
}

@Composable
private fun ExternalExitDraft.Header(delayed: Boolean, editable: Boolean) {
    if (pendingToken != null) {
        ExpertMessage(
            if (delayed) "Сохранение пока не подтверждено" else "Записываем конфиг",
            if (delayed) {
                "Можно закрыть окно. Запись может завершиться позже. Проверьте библиотеку перед повтором."
            } else {
                "Окно закроется после подтверждения."
            },
        )
    }
    localFailure?.let { ExpertMessage("Запись не завершена", it, error = true) }
    InstrumentField(
        name,
        { name = it },
        Modifier.fillMaxWidth().testTag("external_name"),
        input = FieldInput(enabled = editable, singleLine = true),
        content = FieldContent(label = { Text("Название конфига") }),
    )
    if (original == null) {
        ExpertSelect("Тип выхода", ExternalExitKind.entries.map { it to externalKindName(it) }, kind, enabled = editable) {
            if (!portEdited && it != ExternalExitKind.CORPORATE_INTERFACE) port = if (it == ExternalExitKind.HTTP) "8080" else "1080"
            kind = it
        }
    } else {
        ExpertTag(externalKindName(kind))
        Text(
            "Идентификатор конфига и связи сохраняются. Для другого типа транспорта создай новый конфиг.",
            color = ExpertColors.muted, fontSize = 12.sp
        )
    }
}

@Composable
private fun ExternalExitDraft.InterfaceFields(state: ExpertUiState, editable: Boolean, onIntent: (ExpertIntent) -> Unit) {
    val selectedInterface = state.interfaces.firstOrNull { sameBinding(it.binding, binding) }
    ExpertMessage(
        "Привязываемся к интерфейсу Windows",
        "Для корпоративного VPN сначала подключи его обычным клиентом. LerNET направит соединения через выбранный адаптер; " +
            "сам SSTP или другой системный VPN эта форма не запускает. В списке есть и физические адаптеры: " +
            "выбор Wi-Fi или Ethernet сам по себе не включает VPN или шифрование."
    )
    InstrumentKey(onClick = { onIntent(ExpertIntent.RefreshInterfaces) }, enabled = !state.interfacesLoading && editable) {
        Text(if (state.interfacesLoading) "Читаем интерфейсы…" else "Обновить интерфейсы")
    }
    state.interfacesNotice?.let { Text(it, color = ExpertColors.muted, fontSize = 12.sp) }
    val options = state.interfaces.filter { it.eligible }.map {
        it.binding to "${it.label} · №${it.binding.index} · ${it.status}"
    }.toMutableList()
    initial?.binding?.let { retained ->
        if (options.none {
                sameBinding(
                    it.first,
                    retained
                )
            }
        ) {
            options.add(retained to "${retained.name} · сохранённая привязка, сейчас недоступна")
        }
    }
    ExpertSelect<VerifiedInterfaceBinding?>(
        "Подтверждённый адаптер", listOf(null to "Выбери адаптер") + options, binding,
        enabled = editable && !state.interfacesLoading,
    ) { binding = it }
    selectedInterface?.let { selected ->
        selected.reason?.let { ExpertMessage("Что известно об адаптере", it, warning = !selected.eligible) }
    }
    if (binding != null && selectedInterface?.eligible != true) {
        ExpertMessage(
            "Привязка пока недоступна",
            "Она сохраняется для другого устройства или повторного подключения. Трафик не будет отправлен через " +
                "случайный физический адаптер.",
            warning = true
        )
    }
    val dnsLabel = "DNS корпоративной сети"
    NetworkHostField(
        dnsLabel,
        dns,
        { dns = it },
        options = HostOptions(numericOnly = true, emptyHint = "1.1.1.1 через этот выход"),
        enabled = editable,
    )
    Text(
        "Укажите IPv4 или IPv6 для внутренних имён. Если оставить поле пустым, запросы пойдут на 1.1.1.1 через этот выход.",
        style = MaterialTheme.typography.bodySmall, color = ExpertColors.muted
    )
    ExpertMessage(
        "Идентичность проверяется при подключении",
        "Совпасть должны GUID, имя, номер и рабочее состояние адаптера. При смене или отключении адаптера " +
            "выход станет недоступен. " +
            "Дальше действует выбранное в ветке правило отказа."
    )
}

@Composable
private fun ExternalExitDraft.ProxyFields(editable: Boolean) {
    NetworkHostField("Сервер или IP", host, { host = it }, enabled = editable)
    InstrumentNumberField(
        "Порт",
        port,
        {
            portEdited = true
            port = it
        },
        NumberFormatSpec(1..65535, initial = if (kind == ExternalExitKind.HTTP) 8080 else 1080),
        presentation = NumberPresentation(enabled = editable),
    )
    if (kind == ExternalExitKind.HTTP) {
        ExpertToggle("TLS к HTTP-прокси", "Проверка сертификата сервера остаётся включённой.", tls, editable) { tls = it }
    }
    ExpertToggle(
        "Нужна авторизация",
        "Учётные данные сохраняются в локальном конфиге и попадают в его явный экспорт.", auth, editable
    ) { auth = it }
    if (auth) Credentials(editable)
    ExpertMessage(
        "Прокси — отдельный путь",
        "Протокол прокси сам по себе не гарантирует шифрование. Выбирай доверенный сервер. " +
            "Этот конфиг можно использовать в нескольких ветках, папке или общем канале."
    )
}

@Composable
private fun ExternalExitDraft.Credentials(editable: Boolean) {
    InstrumentField(
        username,
        { username = it },
        Modifier.fillMaxWidth().testTag("external_username"),
        input = FieldInput(enabled = editable, singleLine = true),
        content = FieldContent(
            label = {
                Text("Имя пользователя")
            },
        ),
    )
    InstrumentField(
        password,
        { password = it },
        Modifier.fillMaxWidth().testTag("external_password"),
        input = FieldInput(
            enabled = editable,
            visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password
            ),
            singleLine = true,
        ),
        content = FieldContent(
            label = { Text("Пароль") },
            trailingIcon = {
                InstrumentAuxKey(onClick = { revealPassword = !revealPassword }, enabled = editable) {
                    Text(if (revealPassword) "Скрыть" else "Показать")
                }
            },
        ),
    )
}

@Composable
private fun ExternalExitDraft.WatchSave(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, onDismiss: () -> Unit) {
    LaunchedEffect(corporate) {
        if (corporate && state.interfaces.isEmpty() && !state.interfacesLoading) onIntent(ExpertIntent.RefreshInterfaces)
    }
    LaunchedEffect(pendingToken, state.externalSaveAck, state.externalSaveErrorRequestId) {
        val token = pendingToken ?: return@LaunchedEffect
        if (state.externalSaveErrorRequestId == token) {
            localFailure = state.externalSaveError ?: "Конфиг не сохранён. Поля оставлены для исправления и повторной попытки."
            pendingToken = null
        } else if (state.externalSaveAck == token) {
            onDismiss()
        }
    }
}
