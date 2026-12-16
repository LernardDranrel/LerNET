package app.lernet.desktop.expert

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.model.FolderRemoval
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.rememberProfileCopy
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.ExitHistoryButton
import app.lernet.ui.controls.ExpertActionJournal
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.PolicyScopePicker
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpertExits(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    openRoutes: () -> Unit = {},
    onCopyProfile: (suspend (String) -> String?)? = null,
    onRenameFolder: ((String, String) -> Unit)? = null,
    onDeleteFolder: (suspend (FolderRemoval) -> String?)? = null,
    onRefreshSubscription: (suspend (String) -> String)? = null,
    inspectObject: LibraryObject? = null,
    onInspected: () -> Unit = {},
    onAddProfile: (() -> Unit)? = null,
    onSimulate: ((ExpertConnection, Boolean) -> Unit)? = null,
) {
    val duplication = rememberProfileCopy()
    val duplicate: ((String) -> Unit)? = onCopyProfile?.let { save ->
        { id -> if (!state.busy) duplication.start { save(id) } }
    }
    var selected by remember(state.nativeTunnel) { mutableStateOf<String?>(null) }
    var sleepingOnly by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf(ExitSection.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var chooseOwner by remember { mutableStateOf(false) }
    var editingChannel by remember { mutableStateOf<PolicyChannel?>(null) }
    var editingProfile by remember { mutableStateOf<String?>(null) }
    var editingFolder by remember { mutableStateOf<String?>(null) }
    var pendingPolicy by remember { mutableStateOf<ExpertDraftSubmission?>(null) }
    var externalEditor by remember { mutableStateOf(false) }
    var editingExternal by remember { mutableStateOf<ExpertExternalProfile?>(null) }
    var externalDetails by remember { mutableStateOf<ExpertExternalProfile?>(null) }
    var importedInterfaceDetails by remember { mutableStateOf<ExpertProfile?>(null) }
    LaunchedEffect(inspectObject) {
        inspectObject?.let {
            if (it.folder) editingFolder = it.id else editingProfile = it.id
            onInspected()
        }
    }
    fun closeEditors() {
        editingChannel = null
        editingProfile = null
        editingFolder = null
    }
    var writeError by remember(editingChannel, editingProfile, editingFolder) { mutableStateOf<String?>(null) }
    val visible = writeError?.let { state.copy(error = it) } ?: state
    val editState = if (editingChannel != null || editingProfile != null || editingFolder != null) {
        rememberExpertEditorState(visible, editingChannel, editingProfile, editingFolder)
    } else {
        state
    }
    fun commit(policy: NetworkPolicy) {
        if (pendingPolicy != null || editState.busy) return
        if ((policy == editState.draft || policy == state.draft) && state.error == null && writeError == null) {
            closeEditors()
            return
        }
        writeError = null
        val submission = ExpertDraftSubmission.capture(policy, editState)
        pendingPolicy = submission
        onIntent(submission.intent())
    }
    WatchExpertWrite(pendingPolicy, state) { error ->
        writeError = error
        if (error == null) closeEditors()
        pendingPolicy = null
    }
    val catalog = remember(
        state.exits, state.profiles, state.folders, state.externalProfiles, state.draft,
        query, sleepingOnly, section
    ) { ExpertExitCatalog(state, section, query, sleepingOnly) }
    val exits = catalog.live
    val hasFilters = catalog.sizes.values.sum() > 12 || section != ExitSection.ALL || query.isNotEmpty()
    val list = key(section, query, sleepingOnly) { rememberLazyListState() }
    // Header, filters and list share one scroll range, even in a short split window.
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                Modifier.fillMaxWidth().padding(end = 14.dp).testTag("expert_exit_list"), state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item("toolbar") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasFilters) {
                            ExitFilters(catalog, query, { query = it }) {
                                section = it
                                if (section != ExitSection.ALL && section != ExitSection.LIVE) sleepingOnly = false
                            }
                        }
                        FlowRow(
                            Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (catalog.showRuntime && (state.exits.isNotEmpty() || sleepingOnly)) {
                                InstrumentChoice(
                                    sleepingOnly, { sleepingOnly = !sleepingOnly },
                                    label = { Text(ExpertWords.SLEEPING_ONLY) },
                                    modifier = Modifier.testTag("expert_sleeping_only")
                                )
                            }
                            if (catalog.showChannels && (hasFilters || state.draft.channels.isNotEmpty())) {
                                InstrumentKey({ chooseOwner = true }, Modifier.testTag("expert_channel_add"), enabled = !state.busy) {
                                    Text("Новый канал")
                                }
                            }
                            InstrumentKey(
                                onClick = {
                                    editingExternal = null
                                    externalEditor = true
                                },
                                enabled = !state.busy && state.externalSavePending == null
                            ) { Text(ExpertWords.EXTERNAL_ADD) }
                            InstrumentKey(onClick = { onIntent(ExpertIntent.Refresh) }, enabled = !state.busy) { Text("Обновить") }
                        }
                        if (catalog.showRuntime && state.exits.isNotEmpty()) {
                            Text(
                                "Сбой одного конфига не выключает туннель. Проверки не будят спящие конфиги.",
                                color = ExpertColors.muted, fontSize = 13.sp
                            )
                        }
                        if (catalog.empty && (catalog.search || section != ExitSection.ALL) && !sleepingOnly) {
                            Text(if (catalog.search) "Совпадений нет" else "В этом разделе пока нет записей", color = ExpertColors.muted)
                            InstrumentAuxKey({
                                query = ""
                                section = ExitSection.ALL
                            }, Modifier.testTag("exit_filter_reset")) {
                                Text("Показать все")
                            }
                        }
                    }
                }
                if (!sleepingOnly) {
                    if (catalog.profiles.isNotEmpty()) {
                        item {
                            Text(ExpertWords.ALL_CONFIGS, color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
                            Text(
                                ExpertWords.ALL_CONFIGS_HINT,
                                color = ExpertColors.muted, fontSize = 12.sp,
                            )
                        }
                    }
                    if (catalog.showLibrary && state.profiles.isEmpty() && !catalog.search) {
                        item {
                            EmptySignalPanel(
                                ExpertWords.EXITS_EMPTY,
                                "Добавьте кассету из ссылки, файла или QR-кода. Вы сможете назначить её выходом для отдельного правила.",
                                action = "Добавить конфиг", onAction = onAddProfile, media = true,
                            )
                        }
                    } else {
                        items(catalog.profiles, key = { "profile:" + it.id }) { profile ->
                            val contexts = catalog.byProfile[profile.id].orEmpty()
                            val live = contexts.singleOrNull { it.chosen && it.channelId == null } ?: contexts.singleOrNull()
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
                                if (owned) SubscriptionGlobe()
                                val folder = catalog.foldersById[profile.folderId]?.name
                                val hint = listOfNotNull(
                                    if (live?.chosen == true) "выбран сейчас" else null,
                                    "Выходов · ${contexts.size}".takeIf { contexts.size > 1 },
                                    if (owned) "из подписки" else null, folder?.let { "папка «$it»" },
                                    profile.protocol.takeIf { it.isNotBlank() }
                                ).joinToString(" · ").ifBlank { "конфиг VPN" }
                                InstrumentJackRow(
                                    profile.name,
                                    hint, live?.let { exitDisplayName(it, state) }.orEmpty(), {
                                        when {
                                            live != null -> selected = live.id
                                            state.externalProfiles.any { it.id == profile.id } ->
                                                externalDetails = state.externalProfiles.first { it.id == profile.id }
                                            profile.interfaceBinding != null -> importedInterfaceDetails = profile
                                            else -> editingProfile = profile.id
                                        }
                                    }, Modifier.weight(1f).testTag("expert_exit_profile_" + profile.id)
                                )
                                if (owned && duplicate != null) {
                                    val copy = duplicate
                                    InstrumentAuxKey(
                                        onClick = { copy(profile.id) },
                                        enabled = !state.busy && !duplication.writing
                                    ) { Text("Скопировать себе") }
                                }
                            }
                        }
                    }
                    if (catalog.channels.isNotEmpty()) {
                        item { Text("Каналы", color = ExpertColors.text, fontWeight = FontWeight.SemiBold) }
                        items(catalog.channels, key = { "channel:" + it.id }) { channel ->
                            InstrumentJackRow(
                                channel.name, ExpertPolicyEditing.scopeName(channel.owner, state),
                                ExpertPolicyEditing.targetName(channel.target, state), { editingChannel = channel },
                                Modifier.fillMaxWidth().testTag("expert_channel_row_" + channel.id),
                            )
                        }
                    }
                    if (!hasFilters && state.draft.channels.isEmpty()) {
                        item {
                            InstrumentAuxKey(
                                { chooseOwner = true }, Modifier.testTag("expert_channel_add"),
                                enabled = !state.busy
                            ) { Text("Новый канал") }
                        }
                    }
                    if (catalog.folders.isNotEmpty() || exits.isNotEmpty()) {
                        item {
                            Text(ExpertWords.SCHEME_USED, color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
                            Text(
                                ExpertWords.SCHEME_USED_HINT,
                                color = ExpertColors.muted, fontSize = 12.sp,
                            )
                        }
                    }
                    if (section == ExitSection.ALL &&
                        catalog.profiles.isNotEmpty() && catalog.folders.isEmpty() && exits.isEmpty() && !catalog.search
                    ) {
                        item {
                            Text(
                                ExpertWords.SCHEME_USED_EMPTY,
                                color = ExpertColors.muted, fontSize = 13.sp,
                            )
                        }
                    }
                    items(catalog.folders, key = { "folder:" + it.id }) { folder ->
                        val policy = catalog.policies[folder.id] ?: FolderPolicy(folder.id)
                        val count = folder.members?.size ?: catalog.memberCounts[folder.id] ?: 0
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val subscription = SubscriptionFolders.owned(folder.subscriptionUrl)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (subscription) SubscriptionGlobe()
                                Text(folder.name, color = ExpertColors.text, fontWeight = FontWeight.Medium)
                            }
                            Text(
                                "Стратегия: ${folderStrategyTitle(policy.selection)}" +
                                    (if (policy.autoSwap) " · автосмена" else ""),
                                color = ExpertColors.muted, fontSize = 12.sp,
                            )
                            catalog.activeMembers[folder.id]?.let { exit ->
                                Text("Сейчас выбран ${exit.name}", color = ExpertColors.text, fontSize = 13.sp)
                            }
                            val subscriptionUrl = folder.subscriptionUrl
                            if (subscription && onRefreshSubscription != null && !subscriptionUrl.isNullOrBlank()) {
                                ExpertSubscriptionUpdate(folder.id, enabled = !state.busy) { onRefreshSubscription(subscriptionUrl) }
                            }
                            InstrumentAuxKey(
                                onClick = { editingFolder = folder.id }, enabled = !state.busy,
                                modifier = Modifier.testTag("expert_folder_settings_" + folder.id)
                            ) {
                                Text("Настройки папки · $count")
                            }
                        }
                    }
                }
                if (exits.isNotEmpty()) {
                    item { ExpertExitTableHeader() }
                } else if (sleepingOnly) {
                    item {
                        EmptySignalPanel(
                            if (catalog.search) {
                                "Среди спящих выходов совпадений нет"
                            } else {
                                ExpertWords.SLEEPING_NONE.substringBefore(". ")
                            },
                            if (catalog.search) {
                                "Измените запрос или вернитесь к полному списку."
                            } else {
                                "Все конфиги сейчас на связи или ждут проверки. " +
                                    ExpertWords.SLEEPING_NONE.substringAfter(". ")
                            },
                            action = "Показать все", onAction = {
                                sleepingOnly = false
                                section = ExitSection.ALL
                                query = ""
                            },
                        )
                    }
                }
                items(exits, key = { "live:" + it.id }) { exit ->
                    ExpertExitTableRow(
                        exit, state,
                        onOpen = { selected = exit.id },
                        onWake = { onIntent(ExpertIntent.WakeExit(exit.id)) },
                        onSleep = { onIntent(ExpertIntent.SleepExit(exit.id)) },
                    )
                }
                if (catalog.external.isNotEmpty()) {
                    externalProfileDefinitions(
                        state, { externalDetails = it }, {
                            editingExternal = it
                            externalEditor = true
                        },
                        { importedInterfaceDetails = it }, copyProfile = duplicate, visibleIds = catalog.external,
                    )
                }
            }
            if (list.canScrollBackward || list.canScrollForward) {
                Box(Modifier.matchParentSize()) {
                    VerticalScrollbar(
                        rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        }
        duplication.Status(name = { id -> state.profiles.singleOrNull { it.id == id }?.name }) { copied ->
            val external = state.externalProfiles.firstOrNull { it.id == copied }
            val profile = state.profiles.singleOrNull { it.id == copied && it.subscriptionUrl.isNullOrBlank() }
            when {
                profile == null -> Unit
                external != null -> externalDetails = external
                profile.interfaceBinding != null -> importedInterfaceDetails = profile
                else -> editingProfile = copied
            }
        }
    }
    if (chooseOwner) {
        PolicyScopePicker(
            "Чья схема?", rememberPolicyOwners(state), null,
            { chooseOwner = false }
        ) { owner ->
            editingChannel = PolicyChannel(
                UUID.randomUUID().toString(), "", owner,
                if (owner == PolicyScope.Device) {
                    PolicyTarget.Block
                } else {
                    PolicyTarget.CurrentExit
                }
            )
            chooseOwner = false
        }
    }
    if (selected != null && state.exits.none { it.id == selected }) SideEffect { selected = null }
    if (externalEditor) {
        ExpertExternalExitEditor(editingExternal, state, onIntent, {
            externalEditor = false
            editingExternal = null
        })
    }
    externalDetails?.let { profile ->
        ExpertExternalExitDetails(profile, state, { externalDetails = null }, {
            editingExternal = profile
            externalDetails = null
            externalEditor = true
        }, { scope ->
            onIntent(ExpertIntent.SelectScope(scope))
            externalDetails = null
            openRoutes()
        }, copyProfile = duplicate)
    }
    importedInterfaceDetails?.let { profile ->
        ExpertImportedInterfaceDetails(profile, state, { importedInterfaceDetails = null }, { scope ->
            onIntent(ExpertIntent.SelectScope(scope))
            importedInterfaceDetails = null
            openRoutes()
        })
    }
    state.exits.firstOrNull { it.id == selected }?.let { exit ->
        ExpertModal("Сведения о выходе", { selected = null }, { selected = null }, true, "Закрыть", showCancel = false) {
            Text(exit.name, fontWeight = FontWeight.SemiBold, color = ExpertColors.text)
            ExpertTag(exitDisplayName(exit, state), exitDisplayColor(exit, state))
            ReadingRow("Цель", exit.targetDescription)
            exit.profileId?.let { id ->
                val external = state.externalProfiles.firstOrNull { it.id == id }
                external?.let { profile ->
                    InstrumentKey(onClick = {
                        selected = null
                        externalDetails = profile
                    }) { Text("Настройки внешнего конфига") }
                }
                if (external == null) {
                    state.profiles.firstOrNull { it.id == id && it.interfaceBinding != null }?.let { profile ->
                        InstrumentKey(onClick = {
                            selected = null
                            importedInterfaceDetails = profile
                        }) {
                            Text("Сохранённая привязка интерфейса")
                        }
                    }
                }
            }
            ReadingRow("Проверка", exit.lastCheck ?: "Подтверждённой проверки ещё нет")
            ReadingRow("Отклик через выход", exit.latencyMs?.let { "$it мс" } ?: "Нет замера")
            ReadingRow("Используется", "${exit.activeFlows} активных · ${exit.pendingFlows} в очереди")
            if (exit.drainingFlows > 0) ReadingRow("Из них по прежней схеме", exit.drainingFlows.toString())
            when {
                exit.canSleep -> InstrumentKey(
                    { onIntent(ExpertIntent.SleepExit(exit.id)) },
                    Modifier.testTag("exit_sleep"), enabled = !state.busy
                ) { Text("Усыпить") }
                exit.canWake -> InstrumentKey(
                    { onIntent(ExpertIntent.WakeExit(exit.id)) },
                    Modifier.testTag("exit_wake"), enabled = !state.busy
                ) {
                    Text(if (exit.phase == ExitPhase.DEGRADED) "Восстановить выход" else "Разбудить")
                }
                exit.activeFlows > 0 || exit.pendingFlows > 0 -> Text(
                    "Есть соединения или очередь. После их завершения выход можно усыпить.", color = ExpertColors.muted, fontSize = 12.sp
                )
            }
            val users = state.connections.filter { it.exitId == exit.id }
            ExitHistoryButton(
                users.size, state.connectionHistoryTruncated, state.historyChange,
                capture = { users.map { it.historyRow() } }
            ) { captured, close ->
                val row = users.firstOrNull { it.id == captured.id && it.identity == captured.identity }
                    ?: captured.copy(active = captured.active.takeIf { it == false })
                fun inspect(historical: Boolean) {
                    close()
                    selected = null
                    onSimulate?.invoke(row.copy(inspection = null), historical)
                }
                ExpertConnectionDetails(
                    row, state, close,
                    if (onSimulate == null) null else ({ inspect(false) }),
                    if (onSimulate == null) null else ({ inspect(true) }), false
                )
            }
            ReadingRow(
                "Сон",
                if (exit.coldStart) {
                    exit.idleRemainingMs?.let { "Через ${it / 1000} секунд тишины" }
                        ?: "Холодный старт включён"
                } else {
                    "Выход поддерживается активным"
                }
            )
            ExpertMessage("Почему такое состояние", exit.reason ?: "Ядро ещё не передало подробную причину.")
            ExitTransportQualification(exit, state)
            val channel = exit.channelId?.let { id -> state.draft.channels.firstOrNull { it.id == id } }
            val folder = exit.folderId?.let { id -> state.folders.firstOrNull { it.id == id } }
            val profile = exit.profileId?.let { id -> state.profiles.firstOrNull { it.id == id } }
            when {
                channel != null -> {
                    val active = state.applied?.channels?.firstOrNull { it.id == channel.id }
                    if (active != null && active != channel) {
                        Text(
                            "Канал в черновике уже изменён. Здесь показан работающий выход.",
                            color = ExpertColors.amber, fontSize = 12.sp
                        )
                    }
                    InstrumentKey(onClick = { editingChannel = channel }, enabled = !state.busy) {
                        Text("Настроить холодный старт и сон канала")
                    }
                }
                exit.channelId != null -> Text("Канала уже нет в черновике.", color = ExpertColors.muted)
                folder != null -> InstrumentKey(onClick = { editingFolder = folder.id }, enabled = !state.busy) {
                    Text("Настроить холодный старт папки")
                }
                exit.folderId != null -> Text("Папки уже нет в библиотеке.", color = ExpertColors.muted)
                profile != null && !SubscriptionFolders.owned(profile.subscriptionUrl) ->
                    InstrumentKey(onClick = { editingProfile = profile.id }, enabled = !state.busy) {
                        Text("Настроить холодный старт конфига")
                    }
                profile == null && exit.profileId != null -> Text("Конфига уже нет в библиотеке.", color = ExpertColors.muted)
            }
            val references = remember(state.draft, exit.channelId, exit.folderId, exit.profileId) {
                liveExitReferences(state.draft, exit)
            }
            DraftReferenceLinks(references, state) { owner ->
                selected = null
                onIntent(ExpertIntent.SelectScope(owner))
                openRoutes()
            }
            if (!interfaceBoundExit(exit, state)) {
                Text(
                    "Здоровье выхода определяется запросом через него. " +
                        "Доступный сервер с мёртвым каналом не считается рабочим выходом.",
                    color = ExpertColors.muted, fontSize = 13.sp
                )
            }
        }
    }
    editingChannel?.let { channel ->
        ExpertChannelEditor(channel, editState, { editingChannel = null }, { changed ->
            commit(ExpertPolicyEditing.putChannel(editState.draft, changed))
        }, {
            if (ExpertPolicyEditing.channelReferenceCount(editState.draft, channel.id) == 0) {
                commit(ExpertPolicyEditing.deleteChannel(editState.draft, channel.id))
            }
        }, pendingPolicy != null, current = state.draft)
    }
    editingProfile?.let { id ->
        val profile = state.profiles.firstOrNull { it.id == id }
        if (profile == null) {
            SideEffect { editingProfile = null }
        } else if (SubscriptionFolders.owned(profile.subscriptionUrl)) {
            ExpertModal(
                "Конфиг подписки", { editingProfile = null }, { editingProfile = null },
                true, "Закрыть", showCancel = false
            ) {
                Text(profile.name, color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
                Text(
                    "Оригинал обновляется по подписке. Настройки отдельной копии можно менять независимо от подписки.",
                    color = ExpertColors.muted
                )
                if (state.folders.any { it.id == profile.folderId }) {
                    InstrumentKey({
                        editingProfile = null
                        editingFolder = profile.folderId
                    }) { Text("Настройки папки") }
                }
                if (duplicate != null) {
                    InstrumentKey(
                        {
                            duplicate(id)
                            editingProfile = null
                        },
                        Modifier.testTag("expert_subscription_copy"),
                        enabled = !state.busy && !duplication.writing
                    ) { Text("Скопировать себе") }
                }
            }
        } else {
            ExpertProfileLifecycleEditor(id, editState, { editingProfile = null }, pendingPolicy != null) { changed ->
                commit(PolicyEditing.putProfile(editState.draft, changed))
            }
        }
    }
    editingFolder?.let { id ->
        val folder = state.folders.firstOrNull { it.id == id }
        if (folder == null) {
            SideEffect { editingFolder = null }
            return@let
        }
        val subscriptionUrl = folder.subscriptionUrl?.takeIf { SubscriptionFolders.owned(it) }
        ExpertFolderEditor(
            id, editState, { editingFolder = null }, pendingPolicy != null,
            onRename = onRenameFolder?.let { rename -> { name -> rename(id, name) } },
            onDelete = onDeleteFolder,
            onRefresh = if (onRefreshSubscription != null && subscriptionUrl != null) {
                { onRefreshSubscription(subscriptionUrl) }
            } else {
                null
            },
        ) { changed ->
            commit(PolicyEditing.putFolder(editState.draft, changed))
        }
    }
}

@Composable
internal fun ExpertEvents(
    state: ExpertUiState,
    modifier: Modifier,
    simulate: (ExpertConnection) -> Unit = {},
    showPath: (ExpertConnection) -> Unit = {},
    openPreview: (() -> Unit)? = null,
) {
    // «События»: connections (search, filters, history) moved here from the pult, plus what LerNET did.
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (tab == 0) {
                    if (state.connections.isEmpty()) "Соединения" else "Соединения · ${state.connections.count { it.active == true }}"
                } else if (state.events.isEmpty()) {
                    "Действия LerNET"
                } else {
                    "Действия LerNET · ${state.events.size}"
                },
                Modifier.weight(1f), color = ExpertColors.text, fontWeight = FontWeight.SemiBold
            )
            InstrumentAuxKey({ tab = 1 - tab }, Modifier.testTag("expert_event_source")) {
                Text(if (tab == 0) "Действия LerNET" else "К соединениям")
            }
        }
        if (tab == 0) {
            ExpertLiveStreams(state, Modifier.weight(1f), simulate, showPath, openPreview)
            return@Column
        }
        ExpertActionJournal(state.events, Modifier.weight(1f)) { tab = 0 }
    }
}

@Composable
private fun ReadingRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Text(value, color = ExpertColors.text, fontSize = 14.sp)
    }
}

private val exitColumns = listOf(0.30f, 0.20f, 0.115f, 0.18f, 0.205f)

@Composable
private fun hasExitColumns(width: Dp) =
    width >= 552.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)

@Composable
private fun ExpertExitTableHeader() {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (!hasExitColumns(maxWidth)) return@BoxWithConstraints
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("Конфиг", "Состояние", "Отклик", "Соединений", "").forEachIndexed { index, title ->
                Text(
                    title.uppercase(), Modifier.weight(exitColumns[index]),
                    color = ExpertColors.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpertExitTableRow(
    exit: ExpertExit,
    state: ExpertUiState,
    onOpen: () -> Unit,
    onWake: () -> Unit,
    onSleep: () -> Unit,
) {
    Surface(
        color = ExpertColors.panel,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().testTag("expert_live_" + exit.id).clickable(
            role = Role.Button,
            onClickLabel = "Открыть выход", onClick = onOpen
        ),
    ) {
        val delay = exit.latencyMs?.let { "$it мс" } ?: "—"
        val delayColor = if (exit.latencyMs != null) ExpertColors.text else ExpertColors.muted
        val flows = buildString {
            append(exit.activeFlows)
            if (exit.pendingFlows > 0) append(" · ждут ${exit.pendingFlows}")
        }
        val controls: @Composable () -> Unit = {
            when {
                exit.canWake -> InstrumentAuxKey(onClick = onWake, enabled = !state.busy) {
                    Text(if (exit.phase == ExitPhase.DEGRADED) "Восстановить" else "Разбудить")
                }
                exit.canSleep -> InstrumentAuxKey(onClick = onSleep, enabled = !state.busy) { Text("Усыпить") }
                else -> InstrumentAuxKey(onClick = onOpen) { Text("Подробнее") }
            }
        }
        val caption: @Composable () -> Unit = {
            Text(
                exit.name, color = ExpertColors.text, fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                exit.targetDescription, color = ExpertColors.muted, fontSize = 12.sp, maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            exit.reason?.takeIf { it.isNotBlank() && it != exit.targetDescription }?.let {
                Text(
                    it, color = ExpertColors.muted, fontSize = 12.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val padding = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
            if (hasExitColumns(maxWidth)) {
                Row(padding, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(exitColumns[0]).padding(end = 6.dp)) { caption() }
                    Row(Modifier.weight(exitColumns[1]).padding(end = 6.dp)) {
                        ExpertTag(exitDisplayName(exit, state), exitDisplayColor(exit, state))
                    }
                    Text(delay, Modifier.weight(exitColumns[2]), color = delayColor, fontSize = 13.sp)
                    Text(flows, Modifier.weight(exitColumns[3]), color = ExpertColors.text, fontSize = 13.sp)
                    Row(Modifier.weight(exitColumns[4]), horizontalArrangement = Arrangement.End) { controls() }
                }
            } else {
                Column(padding.testTag("exit_compact_" + exit.id), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    caption()
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        ExpertTag(exitDisplayName(exit, state), exitDisplayColor(exit, state))
                        Text("Отклик · " + delay, color = delayColor, fontSize = 13.sp)
                        Text("Соединений · " + flows, color = ExpertColors.text, fontSize = 13.sp)
                        controls()
                    }
                }
            }
        }
    }
}
