package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import java.util.UUID
import kotlinx.coroutines.delay

internal fun externalKindName(kind: ExternalExitKind): String = when (kind) {
    ExternalExitKind.SOCKS5 -> "SOCKS5-прокси"
    ExternalExitKind.HTTP -> "HTTP-прокси"
    ExternalExitKind.CORPORATE_INTERFACE -> "Системный VPN / интерфейс"
}

private fun ExpertUiState.subscriptionOwns(id: String) =
    SubscriptionFolders.owned(profiles.firstOrNull { it.id == id }?.subscriptionUrl)

internal data class ExpertDraftReference(val scope: PolicyScope, val title: String)

internal fun externalProfileReferences(state: ExpertUiState, profileId: String): List<ExpertDraftReference> =
    draftReferences(state.draft, includeChannels = true) { (it as? PolicyTarget.Profile)?.id == profileId }

/** Links in the editable scheme, not proof that any matching branch carried traffic. */
internal fun liveExitReferences(draft: NetworkPolicy, exit: ExpertExit): List<ExpertDraftReference> =
    draftReferences(draft, includeChannels = exit.channelId != null) { target ->
        when {
            exit.channelId != null -> target is PolicyTarget.Channel && target.id == exit.channelId
            exit.folderId != null -> target is PolicyTarget.Folder && target.id == exit.folderId
            else -> target is PolicyTarget.Profile && target.id == exit.profileId
        }
    }

private fun draftReferences(
    draft: NetworkPolicy,
    includeChannels: Boolean,
    matches: (PolicyTarget) -> Boolean,
): List<ExpertDraftReference> = buildList {
    (listOf(draft.device) + draft.trees).forEach { tree ->
        if (matches(tree.defaultTarget)) add(ExpertDraftReference(tree.scope, "Путь по умолчанию"))
        tree.nodes.forEach { node ->
            if (matches(node.target)) add(ExpertDraftReference(tree.scope, node.title.ifBlank { "Без названия" }))
        }
    }
    if (includeChannels) {
        draft.channels.forEach { channel ->
            if (matches(channel.target)) add(ExpertDraftReference(channel.owner, "Канал: ${channel.name}"))
        }
    }
}

/** Immutable profile definitions are listed separately from observed running exits. */
@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.externalProfileDefinitions(
    state: ExpertUiState,
    details: (ExpertExternalProfile) -> Unit,
    edit: (ExpertExternalProfile) -> Unit,
    importedInterfaceDetails: (ExpertProfile) -> Unit = {},
    copyProfile: ((String) -> Unit)? = null,
    visibleIds: Set<String>? = null,
) {
    val configured = state.externalProfiles.filter { visibleIds == null || it.id in visibleIds }
    val configuredIds = configured.mapTo(hashSetOf()) { it.id }
    val importedInterfaces = state.profiles.filter { profile ->
        profile.interfaceBinding != null && profile.id !in configuredIds && (visibleIds == null || profile.id in visibleIds)
    }
    if (configured.isNotEmpty() || importedInterfaces.isNotEmpty()) {
        item {
            Text("Настроенные внешние выходы", color = ExpertColors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Сохранённый конфиг ещё не означает поднятое соединение. Его можно выбрать целью в схеме или поместить в папку конфигов.",
                color = ExpertColors.muted, fontSize = 13.sp
            )
        }
    }
    items(configured, key = { "external:${it.id}" }) { profile ->
        ExpertPanel(profile.request.name, trailing = { ExpertTag(externalKindName(profile.request.kind)) }) {
            if (profile.request.kind == ExternalExitKind.CORPORATE_INTERFACE) {
                Text("Привязка: ${profile.request.binding?.name ?: "не передана"}", color = ExpertColors.muted)
                val current = state.interfaces.firstOrNull { sameBinding(it.binding, profile.request.binding) }
                if (current == null || !current.eligible) {
                    ExpertMessage(
                        "Интерфейс сейчас не подтверждён",
                        current?.reason ?: "Сохранённая привязка будет проверена перед каждым соединением. " +
                            "Она не заменяется обычным адаптером.",
                        warning = true
                    )
                }
            } else {
                Text(profile.request.serverAddress, color = ExpertColors.muted)
                Text(
                    if (profile.request.username.isEmpty()) "Без авторизации" else "Авторизация настроена",
                    color = ExpertColors.muted, fontSize = 12.sp
                )
            }
            val owned = state.subscriptionOwns(profile.id)
            if (owned) {
                Text(
                    "Оригинал обновляется по подписке. Для изменений создайте отдельную копию.",
                    color = ExpertColors.muted, fontSize = 12.sp
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InstrumentAuxKey({ details(profile) }, Modifier.testTag("external_details:" + profile.id)) {
                    Text("Сведения и привязки")
                }
                if (!owned) {
                    InstrumentKey(
                        onClick = { edit(profile) }, modifier = Modifier.testTag("external_edit:" + profile.id),
                        enabled = !state.busy && state.externalSavePending == null,
                    ) { Text("Изменить конфиг") }
                } else if (copyProfile != null) {
                    InstrumentKey(
                        { copyProfile(profile.id) },
                        Modifier.testTag("external_copy:" + profile.id), enabled = !state.busy
                    ) { Text("Скопировать себе") }
                }
            }
        }
    }
    items(importedInterfaces, key = { "imported-interface:${it.id}" }) { profile ->
        ExpertPanel(profile.name, trailing = { ExpertTag("Расширенный интерфейсный выход", ExpertColors.muted) }) {
            Text("Сохранённый адаптер: ${profile.interfaceBinding?.name}", color = ExpertColors.text)
            Text(
                "В конфиге есть расширенные настройки. Упрощённая форма их не перезаписывает. " +
                    "Для изменения используй JSON редактор конфига в обычном режиме VPN.",
                color = ExpertColors.muted, fontSize = 13.sp
            )
            InstrumentAuxKey(onClick = { importedInterfaceDetails(profile) }) { Text("Сохранённая привязка и пути") }
        }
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
    val initial = original?.request
    var kind by remember { mutableStateOf(initial?.kind ?: initialKind) }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var host by remember { mutableStateOf(initial?.host.orEmpty()) }
    var port by remember {
        mutableStateOf(
            initial?.port?.takeIf { it > 0 }?.toString()
                ?: if (initialKind == ExternalExitKind.HTTP) "8080" else "1080"
        )
    }
    var portEdited by remember { mutableStateOf(false) }
    var auth by remember { mutableStateOf(!initial?.username.isNullOrEmpty() || !initial?.password.isNullOrEmpty()) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }
    var revealPassword by remember { mutableStateOf(false) }
    LaunchedEffect(revealPassword, auth) {
        if (revealPassword && auth) delay(12_000)
        revealPassword = false
    }
    var tls by remember { mutableStateOf(initial?.tls ?: false) }
    var binding by remember { mutableStateOf(initial?.binding) }
    var dns by remember { mutableStateOf(initial?.dnsServer.orEmpty()) }
    var pendingToken by remember { mutableStateOf<String?>(null) }
    var localFailure by remember { mutableStateOf<String?>(null) }
    var delayed by remember(pendingToken) { mutableStateOf(false) }
    LaunchedEffect(pendingToken) {
        if (pendingToken != null) {
            revealPassword = false
            delay(12_000)
            delayed = true
        }
    }
    val corporate = kind == ExternalExitKind.CORPORATE_INTERFACE
    val editable = pendingToken == null && state.externalSavePending == null
    LaunchedEffect(corporate) {
        if (corporate && state.interfaces.isEmpty() && !state.interfacesLoading) onIntent(ExpertIntent.RefreshInterfaces)
    }
    val request = ExternalExitRequest(
        kind, name.trim(), host.trim(), port.toIntOrNull() ?: 0,
        if (auth && !corporate) username else "", if (auth && !corporate) password else "",
        tls = tls && kind == ExternalExitKind.HTTP, binding = if (corporate) binding else null,
        dnsServer = dns.trim().takeIf { corporate && it.isNotBlank() }
    )
    val selectedInterface = state.interfaces.firstOrNull { sameBinding(it.binding, binding) }
    val retainedBinding = original != null && sameBinding(initial?.binding, binding)
    val errors = ExternalExitProfiles.validateEditor(request, auth) + buildList {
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
    LaunchedEffect(pendingToken, state.externalSaveAck, state.externalSaveErrorRequestId) {
        val token = pendingToken ?: return@LaunchedEffect
        if (state.externalSaveErrorRequestId == token) {
            localFailure = state.externalSaveError ?: "Конфиг не сохранён. Поля оставлены для исправления и повторной попытки."
            pendingToken = null
        } else if (state.externalSaveAck == token) {
            onDismiss()
        }
    }
    val modified = kind != (initial?.kind ?: initialKind) ||
        name != initial?.name.orEmpty() ||
        host != initial?.host.orEmpty() ||
        port != (
            initial?.port?.takeIf { it > 0 }?.toString()
                ?: if (initialKind == ExternalExitKind.HTTP) "8080" else "1080"
            ) ||
        auth != (!initial?.username.isNullOrEmpty() || !initial?.password.isNullOrEmpty()) ||
        username != initial?.username.orEmpty() ||
        password != initial?.password.orEmpty() ||
        tls != (initial?.tls ?: false) ||
        binding != initial?.binding ||
        dns != initial?.dnsServer.orEmpty()
    ExpertModal(
        if (original == null) ExpertWords.EXTERNAL_ADD else ExpertWords.EXTERNAL_EDIT, onDismiss, {
            if (original != null && (original !in state.externalProfiles || state.subscriptionOwns(original.id))) return@ExpertModal
            if (pendingToken != null || state.externalSavePending != null) return@ExpertModal
            val token = UUID.randomUUID().toString()
            pendingToken = token
            localFailure = null
            onIntent(ExpertIntent.SaveExternalExit(original?.id, request, token, original?.fingerprint))
        }, errors.isEmpty() && editable && !state.busy, "Сохранить конфиг", modified = modified && !delayed,
        pending = pendingToken != null && !delayed
    ) {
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
            name, { name = it }, Modifier.fillMaxWidth().testTag("external_name"), label = { Text("Название конфига") },
            singleLine = true, enabled = editable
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
        if (corporate) {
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
                dnsLabel, dns, { dns = it },
                numericOnly = true, emptyHint = "1.1.1.1 через этот выход", enabled = editable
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
        } else {
            NetworkHostField("Сервер или IP", host, { host = it }, enabled = editable)
            InstrumentNumberField(
                "Порт", port, {
                    portEdited = true
                    port = it
                }, 1..65535,
                enabled = editable, initial = if (kind == ExternalExitKind.HTTP) 8080 else 1080
            )
            if (kind == ExternalExitKind.HTTP) {
                ExpertToggle("TLS к HTTP-прокси", "Проверка сертификата сервера остаётся включённой.", tls, editable) { tls = it }
            }
            ExpertToggle(
                "Нужна авторизация",
                "Учётные данные сохраняются в локальном конфиге и попадают в его явный экспорт.", auth, editable
            ) { auth = it }
            if (auth) {
                InstrumentField(
                    username, { username = it }, Modifier.fillMaxWidth().testTag("external_username"), label = {
                        Text("Имя пользователя")
                    }, singleLine = true,
                    enabled = editable
                )
                InstrumentField(
                    password, { password = it }, Modifier.fillMaxWidth().testTag("external_password"), label = { Text("Пароль") },
                    singleLine = true, enabled = editable,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password
                    ),
                    visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        InstrumentAuxKey(onClick = { revealPassword = !revealPassword }, enabled = editable) {
                            Text(if (revealPassword) "Скрыть" else "Показать")
                        }
                    }
                )
            }
            ExpertMessage(
                "Прокси — отдельный путь",
                "Протокол прокси сам по себе не гарантирует шифрование. Выбирай доверенный сервер. " +
                    "Этот конфиг можно использовать в нескольких ветках, папке или общем канале."
            )
        }
        if (errors.isNotEmpty()) ExpertMessage("Проверь поля", errors.joinToString("\n"), error = true)
    }
}

@Composable
internal fun ExpertExternalExitDetails(
    profile: ExpertExternalProfile,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    openScope: (PolicyScope) -> Unit = {},
    copyProfile: ((String) -> Unit)? = null,
) {
    ExpertModal(profile.request.name, onDismiss, onDismiss, true, "Закрыть", showCancel = false) {
        if (profile !in state.externalProfiles) {
            ExpertMessage("Конфиг изменился или удалён", "Вернитесь в библиотеку и откройте актуальные сведения.", warning = true)
            return@ExpertModal
        }
        ExpertTag(externalKindName(profile.request.kind))
        val request = profile.request
        if (request.kind == ExternalExitKind.CORPORATE_INTERFACE) {
            Text("Адаптер: ${request.binding?.name ?: "не передан"}", color = ExpertColors.text)
            Text("Номер: ${request.binding?.index ?: "не передан"}", color = ExpertColors.muted)
            Text("GUID: ${request.binding?.guid ?: "не передан"}", color = ExpertColors.muted, fontSize = 12.sp)
            Text("DNS: ${request.dnsServer ?: "сохранённая настройка конфига"}", color = ExpertColors.muted)
            ExpertMessage(
                "Привязка сохраняется между устройствами",
                "На другом Windows-устройстве выбери его подтверждённый адаптер. На Android эта привязка не создаёт системный VPN " +
                    "и остаётся недоступной; ветка не получает обычный прямой выход автоматически."
            )
        } else {
            Text("Сервер: ${request.serverAddress}", color = ExpertColors.text)
            Text(
                if (request.username.isEmpty()) {
                    "Авторизация не используется"
                } else {
                    "Авторизация настроена"
                },
                color = ExpertColors.muted
            )
            if (request.password.isNotEmpty()) Text("Пароль сохранён в конфиге.", color = ExpertColors.muted)
            if (request.kind == ExternalExitKind.HTTP) {
                Text(
                    if (
                        request.tls
                    ) {
                        "TLS к прокси включён"
                    } else {
                        "TLS к прокси выключен"
                    },
                    color = ExpertColors.muted
                )
            }
        }
        ExternalReferenceLinks(profile.id, state, openScope)
        if (state.subscriptionOwns(profile.id)) {
            Text("Оригинал обновляется по подписке. Изменения можно внести в отдельную копию.", color = ExpertColors.muted)
            if (copyProfile != null) {
                InstrumentKey(
                    {
                        copyProfile(profile.id)
                        onDismiss()
                    },
                    Modifier.testTag("external_details_copy"), enabled = !state.busy
                ) { Text("Скопировать себе") }
            }
        } else {
            InstrumentKey(
                onClick = onEdit, enabled = !state.busy && state.externalSavePending == null,
                modifier = Modifier.testTag("external_details_edit")
            ) { Text("Изменить конфиг") }
        }
    }
}

@Composable
internal fun ExpertImportedInterfaceDetails(
    profile: ExpertProfile,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    openScope: (PolicyScope) -> Unit = {},
) {
    val binding = profile.interfaceBinding ?: return
    ExpertModal(profile.name, onDismiss, onDismiss, true, "Закрыть", showCancel = false) {
        ExpertTag("Расширенный конфиг · только просмотр", ExpertColors.muted)
        Text("Сохранённый адаптер: ${binding.name}", color = ExpertColors.text)
        Text("Номер: ${binding.index}", color = ExpertColors.muted)
        Text("GUID: ${binding.guid}", color = ExpertColors.muted, fontSize = 12.sp)
        ExpertMessage(
            "Это привязка из конфига",
            "GUID, имя и номер указывают нужный интерфейс Windows. Они сами по себе не подтверждают, " +
                "что VPN сейчас подключён или что адаптер шифрует трафик. Ядро проверяет идентичность и доступность перед соединением."
        )
        val current = state.interfaces.firstOrNull { sameBinding(it.binding, binding) }
        ExpertMessage(
            "Сведения текущего снимка",
            current?.let {
                "${it.label} · ${it.status}${it.reason?.let { reason -> ". $reason" }.orEmpty()}"
            } ?: "Список адаптеров ещё не подтвердил эту привязку на текущем устройстве.",
            warning = current?.eligible != true
        )
        ExpertMessage(
            "Расширенные параметры сохраняются",
            "Здесь показаны только привязка и связи со схемой. Остальные поля конфига остаются как в импорте. " +
                "Открой конфиг в обычном режиме VPN и используй его JSON редактор для изменения; " +
                "упрощённая форма не может безопасно представить все его настройки."
        )
        ExternalReferenceLinks(profile.id, state, openScope)
    }
}

@Composable
private fun ExternalReferenceLinks(profileId: String, state: ExpertUiState, openScope: (PolicyScope) -> Unit) {
    val references = remember(state.draft, profileId) { externalProfileReferences(state, profileId) }
    DraftReferenceLinks(references, state, openScope)
}

@Composable
internal fun DraftReferenceLinks(
    references: List<ExpertDraftReference>,
    state: ExpertUiState,
    openScope: (PolicyScope) -> Unit,
) {
    Text("Пути черновика с этой целью", color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
    if (references.isEmpty()) {
        Text("Прямых ссылок в черновике пока нет.", color = ExpertColors.muted)
        return
    }
    var limit by remember(references) { mutableIntStateOf(6) }
    for (index in 0 until minOf(limit, references.size)) {
        val reference = references[index]
        val present = when (val scope = reference.scope) {
            PolicyScope.Device -> true
            is PolicyScope.Profile -> state.profiles.any { it.id == scope.id }
            is PolicyScope.Folder -> state.folders.any { it.id == scope.id }
        }
        InstrumentJackRow(
            reference.title, ExpertPolicyEditing.scopeName(reference.scope, state), if (present) "К схеме" else "",
            { openScope(reference.scope) }, Modifier.testTag("exit_reference_$index"), enabled = present,
        )
    }
    if (limit < references.size) {
        InstrumentAuxKey({ limit += 6 }, Modifier.testTag("exit_references_more")) {
            Text("Ещё ${minOf(6, references.size - limit)} из ${references.size - limit}")
        }
    }
}

private fun sameBinding(first: VerifiedInterfaceBinding?, second: VerifiedInterfaceBinding?): Boolean =
    first != null && second != null && ExternalExitProfiles.normalizeBinding(first) == ExternalExitProfiles.normalizeBinding(second)
