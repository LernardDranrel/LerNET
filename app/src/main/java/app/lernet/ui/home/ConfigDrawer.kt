package app.lernet.ui.home

import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.KeyIcon

import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.controls.LightGuide
import androidx.compose.runtime.saveable.rememberSaveable
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSwitch

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import app.lernet.ui.controls.InstrumentField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.lernet.ui.controls.libraryObjectSurface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import app.lernet.R
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.theme.LerNetDimens
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class RenameHooks(
    val editing: Boolean,
    val onStart: () -> Unit,
    val onCommit: (String) -> Unit,
    val onCancel: () -> Unit,
)

private data class ProfileDragHooks(
    val onStart: (ProfileDrag) -> Unit,
    val onMove: (Offset) -> Unit,
    val onEnd: () -> Unit,
    val onCancel: () -> Unit,
)

@Composable
fun ConfigDrawer(
    profiles: List<Profile>,
    groups: List<Group>,
    activeProfileId: String?,
    probes: Map<String, ProfileProbe>,
    actions: DrawerActions,
    onDragActiveChange: (Boolean) -> Unit = {},
    activeFolderId: String? = null,
    visible: Boolean = true,
    onClose: (() -> Unit)? = null,
    choosingSource: Boolean = false,
    header: @Composable () -> Unit = {},
) {
    var editingId by remember { mutableStateOf<String?>(null) }
    var comparing by remember { mutableStateOf<String?>(null) }
    val compare: ((String) -> Unit)? = if (profiles.size > 1) ({ comparing = it }) else null
    comparing?.let { origin ->
        val slots = remember(profiles, groups) {
            val folders = groups.flatMap { group -> group.profileIds.map { it to group.name } }.toMap()
            profiles.map { profile ->
                val outbound = profile.selectedOutbound()
                app.lernet.ui.controls.ComparisonSlot(profile.id, profile.name, folders[profile.id] ?: "Без папки",
                    outbound?.type?.uppercase().orEmpty()) {
                    app.lernet.config.model.ProfileFacts.of(outbound, profile.outbounds.size, profile.modeOverride,
                        profile.dnsPolicy.name, !profile.dnsJson.isNullOrBlank(), !profile.extensionsJson.isNullOrBlank(),
                        SubscriptionFolders.owned(profile.subscriptionUrl))
                }
            }
        }
        app.lernet.ui.controls.CompareProfiles(origin, slots) { comparing = null }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var requestSearchFocus by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val dismissFocus = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun dismissInput() {
        if (searching) {
            keyboard?.hide()
            focus.clearFocus(force = true)
        }
        requestSearchFocus = false
    }
    fun finishSearch() {
        dismissInput()
        searching = false
        query = ""
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var sawSearchKeyboard by remember { mutableStateOf(false) }
    LaunchedEffect(visible, searching, imeVisible) {
        if (!visible || searching && searchFocused && sawSearchKeyboard && !imeVisible) finishSearch()
        sawSearchKeyboard = visible && searching && imeVisible
    }
    BackHandler(visible && (searching || onClose != null)) {
        if (searching) finishSearch() else onClose?.invoke()
    }
    val opening = remember(choosingSource, groups, profiles, activeFolderId, activeProfileId) {
        if (choosingSource) sourceShelfOpening(groups, profiles, activeFolderId, activeProfileId) else ShelfOpening()
    }
    val libraryFolders = rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    val pickerFolders = rememberSaveable(choosingSource, opening.folder) { mutableStateOf(opening.folder?.let { setOf(it) }.orEmpty()) }
    var expandedGroups by if (choosingSource) pickerFolders else libraryFolders
    var creatingGroup by remember { mutableStateOf(false) }
    var settingsGroup by remember { mutableStateOf<String?>(null) }
    var openFolderBoost by remember { mutableStateOf(false) }
    fun openFolderSettings(groupId: String, boost: Boolean = false) {
        openFolderBoost = boost
        settingsGroup = groupId
    }
    var createMenu by remember { mutableStateOf(false) }
    var movingId by remember { mutableStateOf<String?>(null) }
    var chooseFolderFor by rememberSaveable { mutableStateOf<String?>(null) }
    var renameGroup by remember { mutableStateOf<Group?>(null) }
    var deleteGroup by remember { mutableStateOf<Group?>(null) }
    var drag by remember { mutableStateOf<ProfileDrag?>(null) }
    var layerBounds by remember { mutableStateOf(Rect.Zero) }
    var dockBounds by remember { mutableStateOf(Rect.Zero) }
    var listBounds by remember { mutableStateOf(Rect.Zero) }
    val dropZones = remember { mutableStateMapOf<String, DrawerDropZone>() }
    val libraryScroll = rememberLazyListState()
    val pickerScroll = key(choosingSource, opening.folder) { rememberLazyListState(opening.firstIndex) }
    val listState = if (choosingSource) pickerScroll else libraryScroll
    var revealFolderMember by remember(visible, choosingSource) { mutableStateOf<Pair<String, String>?>(null) }
    val reducedMotion = app.lernet.ui.controls.LocalInstrumentMotionReduced.current
    LaunchedEffect(revealFolderMember, listState) {
        val (folderId, memberId) = revealFolderMember ?: return@LaunchedEffect
        // Wait for the newly inserted rows. A disclosure at the bottom of the viewport
        // must reveal its contents, while a fully visible folder should stay still.
        withFrameNanos { }
        val layout = listState.layoutInfo
        val header = layout.visibleItemsInfo.firstOrNull { it.key == "group:${folderId}" }
        val lastPreview = layout.visibleItemsInfo.firstOrNull { it.key == "member:${folderId}:${memberId}" }
        if (header != null && (lastPreview == null || lastPreview.offset + lastPreview.size > layout.viewportEndOffset)) {
            val roomAbove = (layout.viewportEndOffset - layout.viewportStartOffset) / 3
            if (reducedMotion) listState.scrollToItem(header.index, -roomAbove)
            else listState.animateScrollToItem(header.index, -roomAbove)
        }
        revealFolderMember = null
    }
    val view = LocalView.current
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { onDragActiveChange(false) } }
    val visibleKeys = listState.layoutInfo.visibleItemsInfo.map { it.key.toString() }.toSet()
    val currentProfiles by rememberUpdatedState(profiles)
    val currentGroups by rememberUpdatedState(groups)
    val management by rememberUpdatedState(actions.managementOnly)
    val currentEditingId by rememberUpdatedState(editingId)
    val drop = drag?.takeUnless { it.folder || dockBounds.contains(it.pointer) }?.let {
        resolveDrawerDrop(
            it.pointer, dropZones.values, visibleKeys, groups, profiles.map(Profile::id), it.id,

        )
    }
    val dragHooks = ProfileDragHooks(
        onStart = { item ->
            movingId = null
            drag = item
            onDragActiveChange(true)
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        },
        onMove = { delta -> drag = drag?.let { it.copy(pointer = it.pointer + delta) } },
        onEnd = {
            val source = drag
            val docked = source != null && !actions.managementOnly && dockBounds.contains(source.pointer)
            val target = source?.takeUnless { docked || it.folder }?.let {
                resolveDrawerDrop(
                    it.pointer,
                    dropZones.values,
                    listState.layoutInfo.visibleItemsInfo.map { item -> item.key.toString() }.toSet(),
                    groups,
                    currentProfiles.map(Profile::id),
                    it.id,

                )
            }
            if (source != null && docked) {
                finishSearch()
                if (source.folder) actions.onSelectFolder(source.id) else actions.onSelect(source.id)
            } else if (source != null && target != null && currentProfiles.any {
                    it.id == source.id && !SubscriptionFolders.owned(it.subscriptionUrl)
                }) {
                val sourceGroup = groups.firstOrNull { source.id in it.profileIds }
                val groupedIds = groups.flatMapTo(mutableSetOf()) { it.profileIds }
                val currentIndex = sourceGroup?.profileIds?.indexOf(source.id)
                    ?: currentProfiles.filterNot { it.id in groupedIds }.indexOfFirst { it.id == source.id }
                if (target.groupId != sourceGroup?.id || target.index != currentIndex) {
                    actions.onMoveProfile(source.id, target.groupId, target.index)
                }
            }
            drag = null
            onDragActiveChange(false)
        },
        onCancel = {
            drag = null
            onDragActiveChange(false)
        },
    )
    val currentDragHooks by rememberUpdatedState(dragHooks)
    LaunchedEffect(drag?.id) {
        while (drag != null) {
            val pointer = drag?.pointer ?: break
            val edge = with(density) { 60.dp.toPx() }
            val speed = when {
                pointer.y < listBounds.top + edge -> -((listBounds.top + edge - pointer.y) / edge).coerceIn(0f, 1f) * 22f
                pointer.y > listBounds.bottom - edge -> ((pointer.y - listBounds.bottom + edge) / edge).coerceIn(0f, 1f) * 22f
                else -> 0f
            }
            if (speed != 0f && listBounds.height > 0f) listState.scrollBy(speed)
            delay(16)
        }
    }
    LaunchedEffect(drop?.targetKey) {
        if (drag != null && drop != null) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        val folder = groups.firstOrNull { drop?.targetKey == "group:${it.id}" }
        if (folder != null && folder.id !in expandedGroups && drag != null) {
            delay(600)
            if (drag != null) expandedGroups = expandedGroups + folder.id
        }
    }
    val filteredProfiles = remember(profiles, query) {
        if (query.isBlank()) profiles else profiles.filter { it.name.contains(query, ignoreCase = true) }
    }
    groups.firstOrNull { it.id == settingsGroup }?.let { group ->
        val members = profiles.filter { it.id in group.profileIds }.map { it.id to it.name }
        FolderConnectionDialog(group.name, members, group.connection, group.autoFailover,
            folderId = group.id, boostRuntime = actions.boostRuntime, openBoost = openFolderBoost, close = { settingsGroup = null }) { swap, policy ->
            actions.onFolderSettings(group.id, swap, policy)
            settingsGroup = null
        }
    }
    renameGroup?.let { group ->
        NameplateDialog(stringResource(R.string.rename), group.name, stringResource(R.string.save),
            { renameGroup = null }) { name -> actions.onRenameGroup(group.id, name); renameGroup = null }
    }
    profiles.firstOrNull { it.id == chooseFolderFor }?.let { profile ->
        val destinations = groups.filterNot { SubscriptionFolders.owned(it.subscriptionUrl) }
        val from = destinations.firstOrNull { profile.id in it.profileIds }?.id
        app.lernet.ui.controls.MoveProfileDialog(profile.name, from, destinations.map { it.id to it.name },
            { chooseFolderFor = null }, { target ->
                actions.onMoveProfile(profile.id, target, destinations.firstOrNull { it.id == target }?.profileIds?.size ?: 0)
                chooseFolderFor = null
            }, choosePosition = { chooseFolderFor = null; movingId = profile.id })
    }
    deleteGroup?.let { group ->
        val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
        app.lernet.ui.controls.RemoveLibraryItem(if (subscription) "Удалить подписку?" else "Удалить папку?", group.name,
            stringResource(if (subscription) R.string.group_delete_subscription_body else R.string.group_delete_body, group.name),
            { deleteGroup = null }, { actions.onDeleteGroup(group.id); deleteGroup = null })
    }
    if (creatingGroup) {
        NameplateDialog(stringResource(R.string.drawer_new_folder), "", stringResource(R.string.create_group),
            { creatingGroup = false }) { name -> actions.onCreateGroup(name); creatingGroup = false }
    }
    val drawerWidth = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp * .88f).coerceAtMost(348.dp)
    ModalDrawerSheet(modifier = Modifier.width(drawerWidth).testTag("library_drawer"), drawerContainerColor = LightGuide.surface,
        drawerShape = androidx.compose.ui.graphics.RectangleShape) {
        Column(Modifier.fillMaxHeight().instrumentRail()) {
            header()
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).onGloballyPositioned { dockBounds = it.boundsInRoot() },
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (drag != null && !actions.managementOnly) {
                        val over = drag?.let { dockBounds.contains(it.pointer) } == true
                        Text("Вставить в слот VPN", Modifier.weight(1f).background(
                            if (over) LightGuide.selection else LightGuide.well, app.lernet.ui.controls.InstrumentShapes.small)
                            .padding(7.dp), color = LightGuide.accent)
                    } else Text(if (choosingSource) "Источник VPN" else stringResource(R.string.drawer_title) + " · " + profiles.size,
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (profiles.isNotEmpty() || groups.isNotEmpty()) {
                        InstrumentIconKey({
                            if (searching) finishSearch() else {
                                requestSearchFocus = true
                                searching = true
                            }
                        }, Modifier.testTag("library_search_toggle")) {
                            if (searching) Icon(LerNetSymbols.close(), "Закрыть поиск")
                            else Icon(Icons.Filled.Search, stringResource(R.string.search_profiles))
                        }
                    }
                    if (choosingSource && onClose != null) InstrumentIconKey({
                        finishSearch()
                        onClose()
                    }, Modifier.focusRequester(dismissFocus).testTag("library_picker_close")) {
                        Icon(LerNetSymbols.close(), "Закрыть выбор источника")
                    }
                    LaunchedEffect(visible, choosingSource, onClose != null) {
                        if (visible && choosingSource && onClose != null) {
                            withFrameNanos { }
                            if (!searching) dismissFocus.requestFocus()
                        }
                    }
                    if (!choosingSource) InstrumentIconKey(onClick = { actions.onProbe(profiles.map { it.id }) }, enabled = profiles.isNotEmpty()) {
                        Icon(
                            LerNetSymbols.probe(), contentDescription = "Проверить все конфиги",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (!choosingSource) Box {
                        InstrumentIconKey(onClick = { dismissInput(); createMenu = true }) {
                            KeyIcon(KeyGlyph.Add, description = stringResource(R.string.drawer_create))
                        }
                        InstrumentMenu(expanded = createMenu, onDismissRequest = { createMenu = false }) {
                            InstrumentMenuItem(text = { Text(stringResource(R.string.drawer_new_folder)) }, onClick = {
                                createMenu = false
                                creatingGroup = true
                            })
                            InstrumentMenuItem(text = { Text(stringResource(R.string.drawer_new_profile)) }, onClick = {
                                createMenu = false
                                actions.onImport()
                            })
                            InstrumentMenuItem(text = { Text(stringResource(R.string.transfer_import)) }, onClick = {
                                createMenu = false
                                actions.onImportArchive()
                            })
                            InstrumentMenuItem(text = { Text(stringResource(R.string.transfer_export_all)) }, onClick = {
                                createMenu = false
                                actions.onExportAll()
                            })
                        }
                    }
                }
                if (visible && searching) {
                    InstrumentSearch(query, { query = it }, stringResource(R.string.search_profiles),
                        Modifier.fillMaxWidth().onFocusChanged { searchFocused = it.hasFocus }
                            .focusRequester(searchFocus).testTag("library_search"), wellHeight = 46.dp)
                    LaunchedEffect(requestSearchFocus) {
                        if (requestSearchFocus) {
                            searchFocus.requestFocus()
                            keyboard?.show()
                            requestSearchFocus = false
                        }
                    }
                }
                val known = profiles.mapNotNull { probes[it.id] }.filter { it.running || it.reachable != null }
                if (!choosingSource && known.isNotEmpty()) {
                    val done = known.filter { !it.running }
                    Text(app.lernet.engine.text.ConfigListWords.summary(done.size, profiles.size,
                        done.count { it.reachable == true }, known.any { it.running }),
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (movingId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = LerNetDimens.screenPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.drawer_move_hint),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    InstrumentAuxKey(onClick = { movingId = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
            HorizontalDivider(color = LightGuide.outlineMuted)
            if (profiles.isEmpty() && groups.isEmpty()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding)) {
                    app.lernet.ui.controls.EmptySignalPanel(stringResource(R.string.empty_profiles),
                        stringResource(R.string.empty_profiles_body), Modifier.testTag("library_empty"),
                        stringResource(R.string.drawer_new_profile), actions.onImport, media = true)
                }
            } else if (filteredProfiles.isEmpty() && groups.none { it.name.contains(query, ignoreCase = true) }) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding)) {
                    app.lernet.ui.controls.EmptySignalPanel(stringResource(R.string.search_profiles_empty),
                        "Попробуй часть названия кассеты или папки.", Modifier.testTag("library_empty_filter"),
                        "Сбросить поиск", ::finishSearch, media = true)
                }
            } else {
                val grouped = groups.flatMap { it.profileIds }.toSet()
                val ungrouped = filteredProfiles.filter { it.id !in grouped }
                val ungroupedOrder = profiles.mapNotNull { it.id.takeUnless(grouped::contains) }
                val allById = profiles.associateBy { it.id }
                val visibleById = filteredProfiles.associateBy { it.id }
                Box(
                    Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { layerBounds = it.boundsInRoot() },
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                            .onGloballyPositioned { listBounds = it.boundsInRoot() }
                            .pointerInput(choosingSource) {
                                if (choosingSource) return@pointerInput
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { local ->
                                        val pointer = listBounds.topLeft + local
                                        val source = dropZones.values.firstOrNull { zone ->
                                            (zone.kind in listOf(DrawerZoneKind.MEMBER, DrawerZoneKind.PROFILE) ||
                                                (!management && zone.kind == DrawerZoneKind.FOLDER)) &&
                                                zone.bounds.contains(pointer) &&
                                                pointer.x < zone.bounds.right - with(density) { 96.dp.toPx() } &&
                                                zone.key in listState.layoutInfo.visibleItemsInfo.map { it.key.toString() }
                                        }
                                        val profile = currentProfiles.firstOrNull { it.id == source?.profileId }
                                        if (source != null) {
                                            val offset = pointer - source.bounds.topLeft
                                            val folder = currentGroups.firstOrNull { it.id == source.groupId && source.kind == DrawerZoneKind.FOLDER }
                                            if (folder != null && folder.profileIds.isNotEmpty())
                                                currentDragHooks.onStart(ProfileDrag(folder.id, folder.name, pointer, offset, folder = true))
                                            else if (profile != null && profile.id != currentEditingId && (!management || !SubscriptionFolders.owned(profile.subscriptionUrl)))
                                                currentDragHooks.onStart(ProfileDrag(profile.id, profile.name, pointer, offset))
                                        }
                                    },
                                    onDrag = { change, delta ->
                                        if (drag != null) {
                                            change.consume()
                                            currentDragHooks.onMove(delta)
                                        }
                                    },
                                    onDragEnd = { currentDragHooks.onEnd() },
                                    onDragCancel = { currentDragHooks.onCancel() },
                                )
                            },
                    ) {
                    groups.forEachIndexed { folderIndex, group ->
                        val nameMatches = group.name.contains(query, ignoreCase = true)
                        val byId = if (nameMatches) allById else visibleById
                        val members = group.profileIds.mapNotNull(byId::get)
                        if (query.isBlank() || members.isNotEmpty() || nameMatches) {
                            item(key = "group:${group.id}") {
                                FolderHeader(
                                    group = group,
                                    expanded = group.id in expandedGroups || query.isNotBlank(),
                                    moving = movingId != null, selected = !actions.managementOnly && group.id == activeFolderId,
                                    searching = query.isNotBlank(),
                                    dropHighlighted = drop?.targetKey == "group:${group.id}",
                                    onBounds = { bounds ->
                                        dropZones["group:${group.id}"] = DrawerDropZone(
                                            "group:${group.id}", DrawerZoneKind.FOLDER, bounds, group.id,
                                        )
                                    },
                                    onExpand = {
                                        val openingFolder = group.id !in expandedGroups
                                        expandedGroups = if (openingFolder) expandedGroups + group.id else expandedGroups - group.id
                                        revealFolderMember = if (openingFolder) {
                                            members.take(2).lastOrNull()?.let { group.id to it.id }
                                        } else null
                                    },
                                    onActivate = {
                                        finishSearch()
                                        val moving = movingId
                                        if (moving != null) {
                                            if (!SubscriptionFolders.owned(group.subscriptionUrl)) {
                                                actions.onMoveProfile(moving, group.id, group.profileIds.size)
                                            }
                                            movingId = null
                                        } else if (actions.managementOnly) openFolderSettings(group.id)
                                        else if (group.profileIds.isNotEmpty()) actions.onSelectFolder(group.id)
                                        else if (group.subscriptionUrl != null) openFolderSettings(group.id)
                                        else actions.onImportIntoGroup(group.id)
                                    },
                                    probe = probes,
                                    onRename = {
                                        renameGroup = group
                                    },
                                    onDelete = { deleteGroup = group },
                                    onSettings = { openFolderSettings(group.id) },
                                    onBoost = { openFolderSettings(group.id, boost = true) },
                                    index = folderIndex,
                                    folderCount = groups.size,
                                    actions = actions,
                                    choosingSource = choosingSource,
                                    onOpenMenu = ::dismissInput,
                                )
                            }
                            if (group.id in expandedGroups || query.isNotBlank()) {
                                items(members, key = { "member:${group.id}:${it.id}" }) { profile ->
                                    val key = "member:${group.id}:${profile.id}"
                                    Box(Modifier.animateItem().padding(start = 48.dp)) {
                                        ProfileDrawerItem(
                                            profile, group.name, activeFolderId == null && profile.id == activeProfileId, actions,
                                            siblings = group.profileIds, folderId = group.id, compare = compare,
                                            assignedCountry = group.connection.countries[profile.id],
                                            rename = RenameHooks(
                                                editing = profile.id == editingId,
                                                onStart = { editingId = profile.id },
                                                onCommit = { name ->
                                                    actions.onRename(profile.id, name)
                                                    editingId = null
                                                },
                                                onCancel = { editingId = null },
                                            ),
                                            probe = probes[profile.id],
                                            moving = movingId == profile.id,
                                            dragging = drag?.id == profile.id,
                                            onBounds = { bounds ->
                                                dropZones[key] = DrawerDropZone(
                                                    key, DrawerZoneKind.MEMBER, bounds, group.id, profile.id,
                                                )
                                            },
                                            onMoveRequested = { chooseFolderFor = profile.id },
                                            onOpenMenu = ::dismissInput,
                                            choosingSource = choosingSource,
                                            onClick = {
                                                finishSearch()
                                                val moving = movingId
                                                if (moving == null) {
                                                    actions.openProfile(profile.id)
                                                } else if (!SubscriptionFolders.owned(group.subscriptionUrl) &&
                                                    !SubscriptionFolders.owned(currentProfiles.firstOrNull { it.id == moving }?.subscriptionUrl)
                                                ) {
                                                    val targetIndex = group.profileIds.indexOf(profile.id)
                                                    val sourceIndex = group.profileIds.indexOf(moving)
                                                    val adjusted = targetIndex - if (sourceIndex in 0 until targetIndex) 1 else 0
                                                    actions.onMoveProfile(moving, group.id, adjusted)
                                                    movingId = null
                                                } else {
                                                    movingId = null
                                                }
                                            },
                                        )
                                        DropGuide(drop?.targetKey == key, drop?.after == true)
                                    }
                                }
                            }
                        }
                    }
                    if (ungrouped.isNotEmpty() || movingId != null || drag != null) {
                        item(key = "ungrouped") {
                            val highlighted = drop?.targetKey == "ungrouped"
                            val headerColor by animateColorAsState(
                                if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                label = "ungrouped-drop",
                            )
                            Text(
                                stringResource(R.string.drawer_ungrouped),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (highlighted) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(headerColor)
                                    .onGloballyPositioned { bounds ->
                                        dropZones["ungrouped"] = DrawerDropZone(
                                            "ungrouped", DrawerZoneKind.UNGROUPED, bounds.boundsInRoot(),
                                        )
                                    }
                                    .then(movingId?.let { id ->
                                        Modifier.clickable {
                                            actions.onMoveProfile(id, null, 0)
                                            movingId = null
                                        }
                                    } ?: Modifier)
                                    .padding(LerNetDimens.screenPadding),
                            )
                        }
                    }
                    items(ungrouped, key = { "profile:${it.id}" }) { profile ->
                        val key = "profile:${profile.id}"
                        Box(Modifier.animateItem()) {
                            ProfileDrawerItem(
                                profile = profile,
                                siblings = ungroupedOrder, folderId = null, compare = compare,
                                selected = activeFolderId == null && profile.id == activeProfileId,
                                actions = actions,
                                rename = RenameHooks(
                                    editing = profile.id == editingId,
                                    onStart = { editingId = profile.id },
                                    onCommit = { name ->
                                        actions.onRename(profile.id, name)
                                        editingId = null
                                    },
                                    onCancel = { editingId = null },
                                ),
                                probe = probes[profile.id],
                                moving = movingId == profile.id,
                                dragging = drag?.id == profile.id,
                                onBounds = { bounds ->
                                    dropZones[key] = DrawerDropZone(key, DrawerZoneKind.PROFILE, bounds, profileId = profile.id)
                                },
                                onMoveRequested = { chooseFolderFor = profile.id },
                                onOpenMenu = ::dismissInput,
                                choosingSource = choosingSource,
                                onClick = {
                                    finishSearch()
                                    val moving = movingId
                                    if (moving == null) {
                                        actions.openProfile(profile.id)
                                    } else {
                                        if (moving in ungrouped.map { it.id }) {
                                            actions.onReorderUngrouped(moving, profile.id)
                                        } else {
                                            actions.onMoveProfile(moving, null, 0)
                                        }
                                        movingId = null
                                    }
                                },
                            )
                            DropGuide(drop?.targetKey == key, drop?.after == true)
                        }
                    }
                    }
                    drag?.let { activeDrag ->
                        val ghostWidth = with(density) { layerBounds.width.toDp() }
                            .coerceAtMost(250.dp).coerceAtLeast(120.dp)
                        val freeX = activeDrag.pointer.x - layerBounds.left - activeDrag.grabOffset.x
                        val snapX = drop?.let { target ->
                            dropZones[target.targetKey]?.bounds?.left?.minus(layerBounds.left)?.plus(with(density) { 8.dp.toPx() })
                        } ?: freeX
                        val maxX = (layerBounds.width - with(density) { ghostWidth.toPx() }).coerceAtLeast(0f)
                        val ghostX by animateFloatAsState(snapX.coerceIn(0f, maxX), label = "profile-drag-snap")
                        val ghostY = activeDrag.pointer.y - layerBounds.top - activeDrag.grabOffset.y
                        Surface(
                            modifier = Modifier
                                .offset { IntOffset(ghostX.roundToInt(), ghostY.roundToInt()) }
                                .width(ghostWidth)
                                .zIndex(2f),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(14.dp),
                            shadowElevation = 12.dp,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(LerNetSymbols.drag(), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text(activeDrag.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        when {
                                            drop == null -> stringResource(R.string.drawer_drag_target_hint)
                                            dropZones[drop.targetKey]?.profileId != null -> {
                                                val adjacent = allById[dropZones[drop.targetKey]?.profileId]?.name.orEmpty()
                                                (if (drop.after) "После " else "Перед ") + adjacent
                                            }
                                            drop.groupId == null -> stringResource(R.string.drawer_ungrouped)
                                            else -> "В папку «${groups.firstOrNull { it.id == drop.groupId }?.name.orEmpty()}»"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class ShelfOpening(val folder: String? = null, val firstIndex: Int = 0)

/** Counts exactly the folder headers, visible members and ungrouped header that this LazyColumn emits. */
private fun sourceShelfOpening(groups: List<Group>, profiles: List<Profile>, folderId: String?, profileId: String?): ShelfOpening {
    val chosenFolder = groups.indexOfFirst { it.id == folderId }
    val folderIndex = if (chosenFolder >= 0) chosenFolder else groups.indexOfFirst { profileId in it.profileIds }
    if (folderIndex >= 0) {
        val group = groups[folderIndex]
        val available = profiles.mapTo(mutableSetOf()) { it.id }
        val memberIndex = if (chosenFolder >= 0) 0 else group.profileIds.filter(available::contains).indexOfFirst { it == profileId }
        // Keep the header for the first two members, otherwise the immediately preceding cassette.
        return ShelfOpening(group.id, folderIndex + if (memberIndex > 1) memberIndex else 0)
    }
    if (profileId == null) return ShelfOpening()
    val grouped = groups.flatMapTo(mutableSetOf()) { it.profileIds }
    val index = profiles.filterNot { it.id in grouped }.indexOfFirst { it.id == profileId }
    return ShelfOpening(firstIndex = if (index >= 0) groups.size + index else 0)
}

@Composable
private fun FolderHeader(
    group: Group,
    expanded: Boolean,
    moving: Boolean,
    dropHighlighted: Boolean,
    onBounds: (Rect) -> Unit,
    onExpand: () -> Unit, onActivate: () -> Unit, selected: Boolean, searching: Boolean,
    probe: Map<String, ProfileProbe>,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onSettings: () -> Unit,
    onBoost: () -> Unit,
    index: Int,
    folderCount: Int,
    actions: DrawerActions,
    onOpenMenu: () -> Unit,
    choosingSource: Boolean,
) {
    var menu by remember { mutableStateOf(false) }
    var subscriptionInfo by remember(group.id) { mutableStateOf(false) }
    if (subscriptionInfo) group.subscriptionUrl?.let { url ->
        app.lernet.ui.controls.SubscriptionDetails(group.name, url, group.profileIds.size, actions.subscriptionEntry,
            actions.onRefreshSubscription) { subscriptionInfo = false }
    }
    LibraryObjectRow(
        modifier = Modifier.fillMaxWidth().onGloballyPositioned { onBounds(it.boundsInRoot()) }.testTag("library_folder_" + group.id)
            .clickable(enabled = !choosingSource || group.profileIds.isNotEmpty(), onClick = onActivate),
        leadingContent = {
            val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
            Row(verticalAlignment = Alignment.CenterVertically) {
            app.lernet.ui.controls.FolderDisclosure(expanded, onExpand, "library_expand_" + group.id, enabled = !searching)
            if (subscription) Icon(Icons.Outlined.Public, stringResource(R.string.expert_subscription_folder),
                tint = MaterialTheme.colorScheme.primary)
            else app.lernet.ui.controls.LibraryMediaGlyph(folder = true)
            }
        },
        headlineContent = {
            Text(group.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            // As in the Windows column: «2 конфига», then «Отвечают: 1 из 2» (or the check in progress).
            val results = group.profileIds.mapNotNull(probe::get).filter { it.running || it.reachable != null }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(app.lernet.engine.text.ConfigListWords.configCount(group.profileIds.size), Modifier.weight(1f, fill = false))
                    if (group.autoFailover) {
                        Surface(shape = RoundedCornerShape(5.dp), color = app.lernet.ui.theme.LerNetOk.copy(alpha = .12f),
                            modifier = Modifier.semantics { contentDescription = app.lernet.engine.text.ConfigListWords.AUTO_DESCRIPTION }) {
                            Text(app.lernet.engine.text.ConfigListWords.AUTO, color = app.lernet.ui.theme.LerNetOk,
                                style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                        }
                    }
                }
                if (results.any { it.running }) {
                    Text(app.lernet.engine.text.ConfigListWords.folderChecking(results.count { it.running }, group.profileIds.size))
                } else if (results.isNotEmpty()) {
                    Text(app.lernet.engine.text.ConfigListWords.folderAnswer(results.count { it.reachable == true }, group.profileIds.size), color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        selected = selected || moving || dropHighlighted,
        trailingContent = {
            if (!choosingSource) Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    InstrumentIconKey(onClick = { onOpenMenu(); menu = true }) {
                        KeyIcon(KeyGlyph.MoreVertical, description = stringResource(R.string.more))
                    }
                    InstrumentMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (group.profileIds.isNotEmpty()) {
                                InstrumentMenuItem(text = { Text("Проверить папку") },
                                onClick = { menu = false; actions.onProbe(group.profileIds) })
                        }
                        if (SubscriptionFolders.owned(group.subscriptionUrl)) {
                            InstrumentMenuItem(text = { Text("Сведения о подписке") }, onClick = {
                                menu = false
                                subscriptionInfo = true
                            })
                            InstrumentMenuItem(text = { Text(stringResource(R.string.expert_subscription_refresh)) }, onClick = {
                                menu = false
                                group.subscriptionUrl?.let(actions.onRefreshSubscription)
                            })
                        } else {
                            InstrumentMenuItem(text = { Text(stringResource(R.string.drawer_add_to_folder)) }, onClick = {
                                menu = false
                                actions.onImportIntoGroup(group.id)
                            })
                        }
                        InstrumentMenuItem(text = { Text("Настройки выхода папки") },
                            onClick = { menu = false; onSettings() })
                        InstrumentMenuItem(text = { Text("Boost") },
                            onClick = { menu = false; onBoost() })
                        if (index > 0) InstrumentMenuItem(
                            text = { Text(stringResource(R.string.drawer_move_up)) },
                            onClick = {
                                menu = false
                                actions.onMoveGroup(group.id, index - 1)
                            }
                        )
                        if (index < folderCount - 1) InstrumentMenuItem(
                            text = { Text(stringResource(R.string.drawer_move_down)) },
                            onClick = {
                                menu = false
                                actions.onMoveGroup(group.id, index + 1)
                            }
                        )
                        InstrumentMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = {
                            menu = false
                            onRename()
                        })
                        InstrumentMenuItem(text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    LerNetSymbols.autoSwap(), contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(stringResource(R.string.settings_failover), maxLines = 1)
                            }
                        }, trailingIcon = {
                            InstrumentSwitch(checked = group.autoFailover, onCheckedChange = null)
                        }, onClick = {
                            menu = false
                            actions.onSetAutoFailover(group.id, !group.autoFailover)
                        })
                        InstrumentMenuItem(text = { Text(stringResource(R.string.group_routes)) }, onClick = {
                            menu = false
                            actions.onGroupRoutes(group.id)
                        })
                        InstrumentMenuItem(text = { Text(stringResource(R.string.transfer_export_group)) }, onClick = {
                            menu = false
                            actions.onExportGroup(group.id)
                        })
                        InstrumentMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                            menu = false
                            onDelete()
                        })
                    }
                }
            }
        },
    )
}

@Composable
private fun BoxScope.DropGuide(visible: Boolean, after: Boolean) {
    val color by animateColorAsState(
        if (visible) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "profile-drop-guide",
    )
    Box(Modifier.matchParentSize()) {
        Box(
            Modifier
                .align(if (after) Alignment.BottomCenter else Alignment.TopCenter)
                .fillMaxWidth()
                .height(3.dp)
                .background(color),
        )
    }
}

@Composable
private fun ProfileDrawerItem(
    profile: Profile,
    location: String = "Без папки",
    selected: Boolean,
    actions: DrawerActions,
    siblings: List<String>,
    folderId: String?,
    compare: ((String) -> Unit)?,
    rename: RenameHooks,
    assignedCountry: String? = null,
    probe: ProfileProbe?,
    moving: Boolean,
    dragging: Boolean,
    onBounds: (Rect) -> Unit,
    onMoveRequested: () -> Unit,
    onOpenMenu: () -> Unit,
    choosingSource: Boolean,
    onClick: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .graphicsLayer { alpha = if (dragging) 0.28f else 1f },
    ) {
        if (rename.editing) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = LerNetDimens.primaryActionMinHeight)
                    .padding(start = LerNetDimens.screenPadding, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActiveMark(selected)
                InlineRenameRow(current = profile.name, rename = rename)
            }
        } else {
            val check = probe?.let {
                app.lernet.engine.text.ConfigCheckWords.line(checking = it.running, budgetWaitMs = it.budgetWaitMs,
                    serverOk = it.reachable == true, serverMs = it.tcpMs, serverChecked = it.reachable != null && !it.running,
                    tunnelMs = it.tunnelMs, tunnelFailed = it.tunnelChecked && it.tunnelMs == null)
            }
            ProfileActionBlock(profile, selected, assignedCountry, check, probe?.budgetWaitMs != null, moving, onClick) {
                if (!choosingSource) {
                    val index = if (menu) siblings.indexOf(profile.id) else -1
                    ProfileOverflow(profile, location, actions, probe?.running == true, check?.text, selected, compare,
                        earlier = if (index > 0) ({ actions.onMoveProfile(profile.id, folderId, index - 1) }) else null,
                        later = if (index >= 0 && index < siblings.lastIndex) ({ actions.onMoveProfile(profile.id, folderId, index + 1) }) else null,
                        onMoveRequested = onMoveRequested, expanded = menu, onExpanded = {
                            if (it) onOpenMenu()
                            menu = it
                        })
                }
            }
        }
    }
}

@Composable
private fun ProfileActionBlock(
    profile: Profile,
    selected: Boolean,
    assignedCountry: String?,
    check: app.lernet.engine.text.ConfigCheckWords.Line?,
    awaitingBudget: Boolean,
    moving: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    LibraryObjectRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_profile_" + profile.id)
            .clickable(onClick = onClick)
            .heightIn(min = LerNetDimens.buttonMinHeight),
        headlineContent = {
            Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            // The same words as the narrow Windows column (shared ConfigCheckWords), without protocol names.
            val line = if (moving) {
                app.lernet.engine.text.ConfigCheckWords.Line(stringResource(R.string.drawer_move_selected),
                    app.lernet.engine.text.ConfigCheckWords.Tone.NEUTRAL)
            } else check
            LibraryProfileDetails(profile.name, assignedCountry, profile.selectedOutbound()?.singBoxJson) {
                line?.let {
                    app.lernet.ui.controls.CompactLabel(
                        it.text, it.compactText,
                        color = when (it.tone) {
                            app.lernet.engine.text.ConfigCheckWords.Tone.OK -> app.lernet.ui.theme.LerNetOk
                            app.lernet.engine.text.ConfigCheckWords.Tone.BAD -> MaterialTheme.colorScheme.error
                            app.lernet.engine.text.ConfigCheckWords.Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = if (awaitingBudget) 2 else 1,
                    )
                }
            }
        },
        leadingContent = {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                LibraryMediaGlyph(folder = false)
            }
        },
        trailingContent = trailing,
        selected = moving || selected,
    )
}

@Composable
private fun LibraryObjectRow(modifier: Modifier, selected: Boolean, headlineContent: @Composable () -> Unit,
    supportingContent: @Composable () -> Unit, leadingContent: @Composable () -> Unit, trailingContent: @Composable () -> Unit) {
    Row(modifier.padding(horizontal = 8.dp, vertical = 2.dp).libraryObjectSurface(selected).heightIn(min = 48.dp)
        .padding(start = 9.dp, end = 5.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        leadingContent()
        Column(Modifier.weight(1f)) {
            androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.titleSmall, headlineContent)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides LightGuide.muted) {
                androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.bodySmall, supportingContent)
            }
        }
        trailingContent()
    }
}

@Composable
private fun ActiveMark(selected: Boolean) {
    if (selected) {
        Icon(
            LerNetSymbols.check(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
    } else {
        Spacer(Modifier.size(24.dp))
    }
}

@Composable
private fun ProfileOverflow(profile: Profile, location: String, actions: DrawerActions, probing: Boolean,
    measurement: String?, selected: Boolean, compare: ((String) -> Unit)?, earlier: (() -> Unit)?, later: (() -> Unit)?,
    onMoveRequested: () -> Unit, expanded: Boolean, onExpanded: (Boolean) -> Unit) {
    InstrumentIconKey(onClick = { onExpanded(true) }) {
        KeyIcon(KeyGlyph.MoreVertical, description = stringResource(R.string.more))
    }
    var deleting by remember(profile.id) { mutableStateOf(false) }
    if (deleting) app.lernet.ui.controls.RemoveLibraryItem("Удалить конфиг?", profile.name,
        "Конфиг будет удалён из библиотеки.", { deleting = false }, { deleting = false; actions.onDelete(profile.id) })
    if (!expanded) return
    val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
    CassetteBench(profile.name, profile.selectedOutbound()?.type?.uppercase() ?: "Конфиг", location,
        measurement ?: "Нет измерения", probing,
        close = { onExpanded(false) }, probe = { actions.onProbe(listOf(profile.id)) },
        copy = { onExpanded(false); actions.onDuplicate(profile.id) },
        compare = compare?.let { open -> { onExpanded(false); open(profile.id) } },
        edit = if (owned) null else ({ onExpanded(false); actions.onConfig(profile.id) }),
        rules = if (owned) null else ({ onExpanded(false); actions.onRoutes(profile.id) }),
        rename = if (owned) null else ({ name -> actions.onRename(profile.id, name) }),
        move = if (owned) null else ({ onExpanded(false); onMoveRequested() }),
        remove = if (owned) null else ({ onExpanded(false); deleting = true }),
        select = if (actions.managementOnly || selected) null else ({ onExpanded(false); actions.openProfile(profile.id) }),
        earlier = earlier?.takeUnless { owned }?.let { shift -> { onExpanded(false); shift() } },
        later = later?.takeUnless { owned }?.let { shift -> { onExpanded(false); shift() } })
}

@Composable
private fun RowScope.InlineRenameRow(current: String, rename: RenameHooks) {
    var draft by remember(current) { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun commit() {
        val value = draft.trim()
        if (value.isNotEmpty()) rename.onCommit(value) else rename.onCancel()
    }
    InstrumentField(
        value = draft,
        onValueChange = { draft = it },
        singleLine = true,
        isError = draft.isBlank(),
        validationMessage = "Введите название",
        placeholder = { Text("Название") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        modifier = Modifier
            .weight(1f)
            .padding(horizontal = 12.dp)
            .testTag("library_rename_input")
            .semantics { contentDescription = "Новое название" }
            .focusRequester(focus),
    )
    InstrumentAuxKey(onClick = { commit() }, enabled = draft.isNotBlank()) {
        Text(stringResource(R.string.done))
    }
}
