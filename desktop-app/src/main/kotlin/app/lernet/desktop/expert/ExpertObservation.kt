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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.FolderPolicy
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.ExpertActionJournal
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey

@Composable
internal fun ExpertExits(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    library: ExpertLibraryActions = ExpertLibraryActions(),
    navigation: ExitNavigation = ExitNavigation(),
) {
    val frame = exitFrame(state, onIntent, library, navigation)
    frame.Show(modifier)
}

@Composable
private fun ExitFrame.Show(modifier: Modifier) {
    LaunchedEffect(navigation.inspectObject) {
        navigation.inspectObject?.let {
            if (it.folder) editingFolder = it.id else editingProfile = it.id
            navigation.onInspected()
        }
    }
    val catalog = remember(
        state.exits, state.profiles, state.folders, state.externalProfiles, state.draft,
        query, sleepingOnly, section
    ) { ExpertExitCatalog(state, section, query, sleepingOnly) }
    val list = key(section, query, sleepingOnly) { rememberLazyListState() }
    // Header, filters and list share one scroll range, even in a short split window.
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                Modifier.fillMaxWidth().padding(end = 14.dp).testTag("expert_exit_list"), state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item("toolbar") {
                    Toolbar(catalog)
                }
                if (!sleepingOnly) {
                    profiles(this@Show, catalog)
                    channels(this@Show, catalog)
                    folders(this@Show, catalog)
                }
                runtime(this@Show, catalog)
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
    OpenEditors()
    ExternalEditors()
    ActiveExit()
}

private fun ExitFrame.hasFilters(catalog: ExpertExitCatalog) =
    catalog.sizes.values.sum() > 12 || section != ExitSection.ALL || query.isNotEmpty()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExitFrame.Toolbar(catalog: ExpertExitCatalog) {
    val hasFilters = hasFilters(catalog)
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
        ToolbarFeedback(catalog)
    }
}

private fun LazyListScope.profiles(frame: ExitFrame, catalog: ExpertExitCatalog) {
    with(frame) {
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
                    action = "Добавить конфиг", onAction = library.onAddProfile, media = true,
                )
            }
        } else {
            items(catalog.profiles, key = { "profile:" + it.id }) { profile ->
                Profile(profile, catalog)
            }
        }
    }
}

@Composable
private fun ExitFrame.Profile(profile: ExpertProfile, catalog: ExpertExitCatalog) {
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

private fun LazyListScope.channels(frame: ExitFrame, catalog: ExpertExitCatalog) {
    with(frame) {
        val hasFilters = hasFilters(catalog)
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
    }
}

private fun LazyListScope.folders(frame: ExitFrame, catalog: ExpertExitCatalog) {
    with(frame) {
        folderHeading(frame, catalog)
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
                if (subscription && library.onRefreshSubscription != null && !subscriptionUrl.isNullOrBlank()) {
                    ExpertSubscriptionUpdate(folder.id, enabled = !state.busy) { library.onRefreshSubscription(subscriptionUrl) }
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
}

private fun LazyListScope.runtime(frame: ExitFrame, catalog: ExpertExitCatalog) {
    with(frame) {
        val exits = catalog.live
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

@Composable
private fun ExitFrame.ToolbarFeedback(catalog: ExpertExitCatalog) {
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

private fun LazyListScope.folderHeading(frame: ExitFrame, catalog: ExpertExitCatalog) {
    val exits = catalog.live
    val noOwners = catalog.folders.isEmpty() && exits.isEmpty()
    if (!noOwners) {
        item {
            Text(ExpertWords.SCHEME_USED, color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
            Text(
                ExpertWords.SCHEME_USED_HINT,
                color = ExpertColors.muted, fontSize = 12.sp,
            )
        }
    }
    if (frame.section == ExitSection.ALL &&
        catalog.profiles.isNotEmpty() &&
        noOwners &&
        !catalog.search
    ) {
        item {
            Text(
                ExpertWords.SCHEME_USED_EMPTY,
                color = ExpertColors.muted, fontSize = 13.sp,
            )
        }
    }
}
