package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey

internal fun externalKindName(kind: ExternalExitKind): String = when (kind) {
    ExternalExitKind.SOCKS5 -> "SOCKS5-прокси"
    ExternalExitKind.HTTP -> "HTTP-прокси"
    ExternalExitKind.CORPORATE_INTERFACE -> "Системный VPN / интерфейс"
}

internal fun ExpertUiState.subscriptionOwns(id: String) =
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
        ExternalProfileRow(profile, state, details, edit, copyProfile)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExternalProfileRow(
    profile: ExpertExternalProfile,
    state: ExpertUiState,
    details: (ExpertExternalProfile) -> Unit,
    edit: (ExpertExternalProfile) -> Unit,
    copyProfile: ((String) -> Unit)?,
) {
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

@Composable
internal fun ExpertExternalExitDetails(
    profile: ExpertExternalProfile,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    openScope: (PolicyScope) -> Unit = {},
    copyProfile: ((String) -> Unit)? = null,
) {
    RouteEditorModal(
        profile.request.name,
        onDismiss,
        RouteCommit(onDismiss, canSave = true, saveText = "Закрыть"),
        showCancel = false,
    ) {
        if (profile !in state.externalProfiles) {
            ExpertMessage("Конфиг изменился или удалён", "Вернитесь в библиотеку и откройте актуальные сведения.", warning = true)
            return@RouteEditorModal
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
    RouteEditorModal(
        profile.name,
        onDismiss,
        RouteCommit(onDismiss, canSave = true, saveText = "Закрыть"),
        showCancel = false,
    ) {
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

internal fun sameBinding(first: VerifiedInterfaceBinding?, second: VerifiedInterfaceBinding?): Boolean =
    first != null && second != null && ExternalExitProfiles.normalizeBinding(first) == ExternalExitProfiles.normalizeBinding(second)
