package app.lernet.ui.home

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.DrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.LibraryItem
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileFacts
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.engine.text.ShelfCheck
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.EmptyLibraryFolder
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.FolderBench
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderDisclosure
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryChecks
import app.lernet.ui.controls.LibraryFilterKey
import app.lernet.ui.controls.LibraryFolderReadings
import app.lernet.ui.controls.LibraryMatches
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.LibraryReveal
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.MoveProfileDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.RemoveProfileDialog
import app.lernet.ui.controls.RevealExpandedFolder
import app.lernet.ui.controls.SubscriptionDetails
import app.lernet.ui.controls.SubscriptionNoticeKey
import app.lernet.ui.controls.cassetteShelf
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.controls.libraryObjectSurface
import app.lernet.ui.controls.rememberLibraryResults
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.nav.intersectsWindow
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.LerNetOk
import kotlinx.coroutines.delay

private fun ProfileProbe?.shelfCheck(): ShelfCheck = when {
    this == null || interrupted -> ShelfCheck.UNMEASURED
    else -> ShelfCheck.of(running, reachable, if (tunnelChecked) tunnelMs != null else null)
}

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
    vpnStatus: VpnStatus = VpnStatus.OFF,
    visible: Boolean = true,
    onClose: (() -> Unit)? = null,
    choosingSource: Boolean = false,
    personalRules: Map<String, List<RuleNodeRecord>> = emptyMap(),
    folderReadings: () -> FolderReadings = { FolderReadings() },
    liveProfileId: String? = null,
    drawerState: DrawerState? = null,
    footer: @Composable () -> Unit = {},
    header: @Composable () -> Unit = {},
) {
    // Only the library position and expanded folders survive dismissal. The
    // source picker always reopens at the current cassette, even after a change.
    val libraryFolders = rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    val libraryScroll = rememberLazyListState()
    val windowWidth = LocalWindowInfo.current.containerSize.width
    val drawerWidth = with(LocalDensity.current) { (windowWidth.toDp() * .88f).coerceAtMost(348.dp) }
    val measured = remember { mutableIntStateOf(0) }
    val panel = Modifier.width(drawerWidth).onSizeChanged { measured.intValue = it.width }
    if (drawerState != null && !drawerState.intersectsWindow(measured)) {
        Spacer(panel.fillMaxHeight())
        return
    }
    val names = rememberLibraryLabels(profiles, groups)
    var folderBench by rememberSaveable { mutableStateOf<String?>(null) }
    var subscriptionInfo by rememberSaveable { mutableStateOf<String?>(null) }
    val subscriptionNotices = if (!choosingSource && groups.any { SubscriptionFolders.owned(it.subscriptionUrl) }) {
        actions.subscriptionNotices?.collectAsState(null)?.value
    } else {
        null
    }
    var comparing by remember { mutableStateOf<String?>(null) }
    val compare: ((String) -> Unit)? = if (profiles.size > 1) ({ comparing = it }) else null
    comparing?.let { origin ->
        val slots = remember(profiles, groups) {
            profiles.map { profile ->
                val outbound = profile.selectedOutbound()
                ComparisonSlot(
                    profile.id, names.profiles.getValue(profile.id),
                    names.owner(profile.id) ?: "Без папки",
                    outbound?.type?.uppercase().orEmpty()
                ) {
                    ProfileFacts.of(
                        outbound, profile.outbounds.size, profile.modeOverride,
                        profile.dnsPolicy.name, !profile.dnsJson.isNullOrBlank(), !profile.extensionsJson.isNullOrBlank(),
                        SubscriptionFolders.owned(profile.subscriptionUrl)
                    )
                }
            }
        }
        CompareProfiles(origin, slots) { comparing = null }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var requestSearchFocus by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val dismissFocus = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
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
        filter = LibraryFilter.ALL
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var sawSearchKeyboard by remember { mutableStateOf(false) }
    LaunchedEffect(visible, searching, imeVisible) {
        if (!visible) {
            finishSearch()
        } else if (searching && searchFocused && sawSearchKeyboard && !imeVisible) {
            // Hiding the IME is also how people uncover the matches or rotate a phone.
            // Keep a useful query and filter until Back or the explicit close key.
            if (query.isBlank() && filter == LibraryFilter.ALL) finishSearch() else dismissInput()
        }
        sawSearchKeyboard = visible && searching && imeVisible
    }
    var movingId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(visible, choosingSource, movingId, profiles) {
        if (!visible ||
            choosingSource ||
            movingId != null &&
            profiles.none {
                it.id == movingId && !SubscriptionFolders.owned(it.subscriptionUrl)
            }
        ) {
            movingId = null
        }
    }
    BackHandler(visible && (movingId != null || searching || onClose != null)) {
        when {
            movingId != null -> movingId = null
            searching -> finishSearch()
            else -> onClose?.invoke()
        }
    }
    val opening = remember(choosingSource, groups, profiles, activeFolderId, activeProfileId) {
        if (choosingSource) sourceShelfOpening(groups, profiles, activeFolderId, activeProfileId) else ShelfOpening()
    }
    val pickerFolders = rememberSaveable(choosingSource, opening.folder) { mutableStateOf(opening.folder?.let { setOf(it) }.orEmpty()) }
    var expandedGroups by if (choosingSource) pickerFolders else libraryFolders
    var creatingGroup by rememberSaveable { mutableStateOf(false) }
    var settingsGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var folderPage by rememberSaveable { mutableStateOf(FolderPage.CONNECTION) }
    fun openFolderSettings(groupId: String, page: FolderPage = FolderPage.CONNECTION) {
        folderPage = page
        settingsGroup = groupId
    }
    var createMenu by remember { mutableStateOf(false) }
    var chooseFolderFor by rememberSaveable { mutableStateOf<String?>(null) }
    var renameGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteGroup by remember { mutableStateOf<FolderRemoval?>(null) }
    var drag by remember { mutableStateOf<ProfileDrag?>(null) }
    var layerBounds by remember { mutableStateOf(Rect.Zero) }
    var dockBounds by remember { mutableStateOf(Rect.Zero) }
    var listBounds by remember { mutableStateOf(Rect.Zero) }
    val dropZones = remember { mutableStateMapOf<String, DrawerDropZone>() }
    val pickerScroll = key(choosingSource, opening.folder) { rememberLazyListState(opening.firstIndex) }
    // Searching has its own cursor. The first result must not become the
    // permanent top row (or hide every item above it) when the query clears.
    val listState = when {
        query.isNotBlank() || filter != LibraryFilter.ALL -> key(query, filter) { rememberLazyListState() }
        choosingSource -> pickerScroll
        else -> libraryScroll
    }
    var reveal by remember(visible, choosingSource, listState) { mutableStateOf<LibraryReveal?>(null) }
    val reducedMotion = LocalInstrumentMotionReduced.current
    RevealExpandedFolder(listState, reveal) { reveal = null }
    val view = LocalView.current
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { onDragActiveChange(false) } }
    // Material keeps the closed drawer composed. layoutInfo is replaced on every
    // measure, so read membership only while hit-testing or displaying a drag.
    val visibleKeys by remember(listState) {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo.mapTo(hashSetOf()) { it.key.toString() }
        }
    }

    @Composable fun ReleaseDropZone(key: String) {
        DisposableEffect(key) { onDispose { dropZones.remove(key) } }
    }
    val currentProfiles by rememberUpdatedState(profiles)
    val currentGroups by rememberUpdatedState(groups)
    val management = actions.managementOnly
    val liftSource = remember(profiles, groups, names, management) {
        ShelfDragSource(profiles, groups, names, management)
    }
    val docking = drag != null && !management
    val overDock = docking && drag?.let { dockBounds.contains(it.pointer) } == true
    val drop = drag?.takeIf { it.canMove && !overDock }?.let {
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
        onMove = { point -> drag = drag?.copy(pointer = point) },
        onEnd = {
            val source = drag?.takeIf { item ->
                visible &&
                    !choosingSource &&
                    if (item.folder) {
                        currentGroups.any { it.id == item.id && it.profileIds.isNotEmpty() }
                    } else {
                        currentProfiles.any { it.id == item.id }
                    }
            }
            val docked = source != null && !actions.managementOnly && dockBounds.contains(source.pointer)
            val target = source?.takeIf { it.canMove && !docked }?.let {
                resolveDrawerDrop(
                    it.pointer,
                    dropZones.values,
                    visibleKeys,
                    currentGroups,
                    currentProfiles.map(Profile::id),
                    it.id,
                )
            }
            if (source != null && docked) {
                finishSearch()
                if (source.folder) actions.onSelectFolder(source.id) else actions.onSelect(source.id)
            } else if (source != null &&
                target != null &&
                currentProfiles.any {
                    it.id == source.id && !SubscriptionFolders.owned(it.subscriptionUrl)
                }
            ) {
                val sourceGroup = currentGroups.firstOrNull { source.id in it.profileIds }
                val groupedIds = currentGroups.flatMapTo(mutableSetOf()) { it.profileIds }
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
    // A held cassette and its landing must belong to the same library revision.
    // The pointer coroutine also restarts so its hit test uses the new labels and scroll owner.
    LaunchedEffect(visible, choosingSource, listState, liftSource) {
        if (drag != null) currentDragHooks.onCancel()
    }
    LaunchedEffect(drag?.id, listState) {
        while (drag?.canMove == true) {
            val pointer = drag?.pointer ?: break
            val edge = with(density) { 60.dp.toPx() }
            val speed = when {
                !management && dockBounds.contains(pointer) -> 0f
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
    val inventory = remember(profiles, groups) {
        val folders = groups.flatMap { group -> group.profileIds.map { it to group } }.toMap()
        profiles.map { profile ->
            val owner = folders[profile.id]
            LibraryItem(
                profile.id, profile.name, names.owner(profile.id), owner?.connection?.countries?.get(profile.id),
                SubscriptionFolders.owned(profile.subscriptionUrl), profile.selectedOutbound(), names.profiles[profile.id]
            )
        }
    }
    val failed = remember(probes) {
        probes.filterValues {
            val check = it.shelfCheck()
            check == ShelfCheck.SERVER_DOWN || check == ShelfCheck.PATH_DOWN
        }.keys
    }
    val found = rememberLibraryResults(inventory, query, filter, failed, visible && searching, names.folders)
    val filteredProfiles = remember(profiles, found) {
        if (found.filtered) profiles.filter { it.id in found.ids } else profiles
    }
    groups.firstOrNull { it.id == settingsGroup }?.let { group ->
        val members = remember(names, group.profileIds) {
            group.profileIds.mapNotNull { id -> names.profiles[id]?.let { id to it } }
        }
        FolderConnectionDialog(
            names.folders.getValue(group.id), members, group.connection, group.autoFailover,
            readings = folderReadings, liveProfileId = liveProfileId,
            chooseFolder = actions.onChooseBoost?.takeUnless { actions.managementOnly }?.let { choose ->
                { swap, policy ->
                    choose(group.id, swap, policy)
                    settingsGroup = null
                }
            },
            applyNow = actions.onApplyFolder?.let { apply ->
                { swap, policy ->
                    apply(group.id, swap, policy)
                    settingsGroup = null
                }
            },
            boostSession = BoostSession(
                activeFolderId, vpnStatus, expert = actions.expertActive, launch = actions.boostLaunch,
                savedExits = remember(profiles) { SavedBoostExits.from(profiles) }
            ),
            folderId = group.id, boostRuntime = actions.boostRuntime,
            initialPage = folderPage, close = { settingsGroup = null }
        ) { swap, policy ->
            actions.onFolderSettings(group.id, swap, policy)
            settingsGroup = null
        }
    }
    groups.firstOrNull { it.id == folderBench }?.let { group ->
        val position = groups.indexOfFirst { it.id == group.id }
        val url = group.subscriptionUrl?.takeIf { SubscriptionFolders.owned(it) }
        val readings = remember(group.profileIds, probes) { ShelfReadings.of(group.profileIds) { probes[it].shelfCheck() } }
        FolderBench(
            names.folders.getValue(group.id), readings, group.autoFailover, group.id, group.profileIds, group.connection,
            BoostSession(activeFolderId, vpnStatus, expert = actions.expertActive, launch = actions.boostLaunch), actions.boostRuntime,
            close = { folderBench = null }, probe = { actions.onProbe(group.profileIds) },
            settings = { openFolderSettings(group.id) }, boost = { openFolderSettings(group.id, FolderPage.BOOST) },
            swap = { actions.onSetAutoFailover(group.id, it) }, rules = { actions.onGroupRoutes(group.id) },
            add = if (url == null) ({ actions.onImportIntoGroup(group.id) }) else null,
            subscription = url?.let { { subscriptionInfo = group.id } },
            refresh = url?.let { source -> { actions.onRefreshSubscription(source) } },
            export = { actions.onExportGroup(group.id) },
            rename = { renameGroup = group.id }, remove = { deleteGroup = FolderRemoval(group) },
            earlier = if (position > 0) ({ actions.onMoveGroup(group.id, position - 1) }) else null,
            later = if (position < groups.lastIndex) ({ actions.onMoveGroup(group.id, position + 1) }) else null
        )
    }
    groups.firstOrNull { it.id == subscriptionInfo }?.let { group ->
        group.subscriptionUrl?.let { url ->
            SubscriptionDetails(
                names.folders.getValue(group.id),
                url, group.profileIds.size, actions.subscriptionEntry,
                actions.onRefreshSubscription, actions.scheduleSubscription, actions.waitForConnection, subscriptionNotices
            ) { subscriptionInfo = null }
        }
    }
    groups.firstOrNull { it.id == renameGroup }?.let { group ->
        NameplateDialog(
            stringResource(R.string.rename), group.name, stringResource(R.string.save),
            { renameGroup = null }
        ) { name ->
            actions.onRenameGroup(group.id, name)
            renameGroup = null
        }
    }
    profiles.firstOrNull { it.id == chooseFolderFor }?.let { profile ->
        val destinations = groups.filterNot { SubscriptionFolders.owned(it.subscriptionUrl) }
        val from = destinations.firstOrNull { profile.id in it.profileIds }?.id
        MoveProfileDialog(
            names.profiles.getValue(profile.id), from,
            destinations.map { it.id to names.folders.getValue(it.id) },
            { chooseFolderFor = null }, { target ->
                actions.onMoveProfile(profile.id, target, Int.MAX_VALUE)
                chooseFolderFor = null
            }, choosePosition = {
                chooseFolderFor = null
                finishSearch()
                movingId = profile.id
            }
        )
    }
    deleteGroup?.let { target ->
        RemoveLibraryFolder(target, { deleteGroup = null }) {
            actions.onDeleteGroup(target)
            deleteGroup = null
        }
    }
    if (creatingGroup) {
        NameplateDialog(
            stringResource(R.string.drawer_new_folder), "", stringResource(R.string.create_group),
            { creatingGroup = false }
        ) { name ->
            actions.onCreateGroup(name)
            creatingGroup = false
        }
    }
    ModalDrawerSheet(
        modifier = panel.testTag("library_drawer"), drawerContainerColor = LightGuide.surface,
        drawerShape = RectangleShape
    ) {
        Column(
            Modifier.fillMaxHeight().instrumentRail().onPreviewKeyEvent { key ->
                when {
                    !visible || key.type != KeyEventType.KeyDown -> false
                    key.isCtrlPressed && key.key == Key.F && (profiles.isNotEmpty() || groups.isNotEmpty()) -> {
                        searching = true
                        requestSearchFocus = true
                        true
                    }
                    key.key == Key.Escape && movingId != null -> {
                        movingId = null
                        true
                    }
                    key.key == Key.Escape && searching -> {
                        finishSearch()
                        true
                    }
                    else -> false
                }
            }
        ) {
            header()
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val dockHeight = if (docking) with(density) { dockBounds.height.toDp().coerceAtLeast(44.dp) } else 44.dp
                Row(
                    Modifier.fillMaxWidth().heightIn(min = dockHeight).onGloballyPositioned { dockBounds = it.boundsInRoot() },
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    if (docking) {
                        ShelfDock(drag?.folder == true, overDock)
                    } else {
                        Text(
                            if (choosingSource) "На пульт" else stringResource(R.string.drawer_title) + " · " + profiles.size,
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)
                        )
                        if (profiles.isNotEmpty() || groups.isNotEmpty()) {
                            InstrumentIconKey({
                                if (searching) {
                                    finishSearch()
                                } else {
                                    requestSearchFocus = true
                                    searching = true
                                }
                            }, Modifier.testTag("library_search_toggle")) {
                                if (searching) {
                                    Icon(LerNetSymbols.close(), "Закрыть поиск")
                                } else {
                                    Icon(Icons.Filled.Search, stringResource(R.string.search_profiles))
                                }
                            }
                        }
                        if (choosingSource && onClose != null) {
                            InstrumentIconKey({
                                finishSearch()
                                onClose()
                            }, Modifier.focusRequester(dismissFocus).testTag("library_picker_close")) {
                                Icon(LerNetSymbols.close(), "Закрыть выбор источника")
                            }
                        }
                        LaunchedEffect(visible, choosingSource, onClose != null) {
                            if (visible && choosingSource && onClose != null) {
                                withFrameNanos { }
                                if (!searching) dismissFocus.requestFocus()
                            }
                        }
                        if (!choosingSource) {
                            InstrumentIconKey(
                                onClick = { actions.onProbe(found.ids.toList()) },
                                enabled = found.ids.isNotEmpty() && !found.preparing && found.ids.none { probes[it]?.running == true }
                            ) {
                                Icon(
                                    LerNetSymbols.probe(),
                                    contentDescription = if (found.filtered) "Проверить найденные конфиги" else "Проверить все конфиги",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        if (!choosingSource) {
                            Box {
                                InstrumentIconKey(onClick = {
                                    dismissInput()
                                    createMenu = true
                                }) {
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
                    }
                }
                if (visible && searching) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        InstrumentSearch(
                            query, { query = it }, stringResource(R.string.library_search_hint),
                            Modifier.weight(1f),
                            inputModifier = Modifier.onFocusChanged { searchFocused = it.hasFocus }
                                .focusRequester(searchFocus).testTag("library_search"),
                            wellHeight = 46.dp
                        )
                        LibraryFilterKey(filter, { filter = it }, ::dismissInput)
                    }
                    LibraryMatches(found, filter) { filter = LibraryFilter.ALL }
                    LaunchedEffect(requestSearchFocus) {
                        if (requestSearchFocus) {
                            searchFocus.requestFocus()
                            keyboard?.show()
                            requestSearchFocus = false
                        }
                    }
                }
                if (!choosingSource && movingId == null && !found.preparing) {
                    val counts = remember(filteredProfiles, probes) {
                        ShelfReadings.of(filteredProfiles) { probes[it.id].shelfCheck() }
                    }
                    val target = remember(groups, names, found.ids, activeFolderId) {
                        val enabled = groups.filter { it.connection.boost.enabled }.mapTo(mutableSetOf()) { it.id }
                        names.boostTarget(found.ids, activeFolderId, enabled)
                    }
                    LibraryChecks(counts, filter, names.folders[target], showFailed = {
                        dismissInput()
                        filter = LibraryFilter.FAILED
                        searching = true
                    }, openBoost = {
                        dismissInput()
                        if (target != null) openFolderSettings(target, FolderPage.REPORT)
                    })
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
                    InstrumentAuxKey(onClick = { movingId = null }, modifier = Modifier.testTag("library_cancel_position")) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
            HorizontalDivider(color = LightGuide.outlineMuted)
            if (profiles.isEmpty() && groups.isEmpty()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding)) {
                    EmptySignalPanel(
                        stringResource(R.string.empty_profiles),
                        stringResource(R.string.empty_profiles_body), Modifier.testTag("library_empty"),
                        stringResource(R.string.drawer_new_profile), actions.onImport, media = true
                    )
                }
            } else if (filteredProfiles.isEmpty() && found.folders.isEmpty() && !found.preparing) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding)) {
                    EmptySignalPanel(
                        stringResource(R.string.search_profiles_empty),
                        stringResource(R.string.library_no_filter_matches), Modifier.testTag("library_empty_filter"),
                        "Сбросить поиск", ::finishSearch, media = true
                    )
                }
            } else {
                val grouped = groups.flatMap { it.profileIds }.toSet()
                val ungrouped = filteredProfiles.filter { it.id !in grouped }
                val ungroupedOrder = profiles.mapNotNull { it.id.takeUnless(grouped::contains) }
                val visibleById = filteredProfiles.associateBy { it.id }
                Box(
                    Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { layerBounds = it.boundsInRoot() },
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().cassetteShelf(listState)
                            .onGloballyPositioned { listBounds = it.boundsInRoot() }
                            .pointerInput(visible, choosingSource, listState, liftSource) {
                                if (!visible || choosingSource) return@pointerInput
                                shelfDrag(
                                    lift = { local ->
                                        val item = liftSource.lift(
                                            listBounds.topLeft + local, 96.dp.toPx(), dropZones.values, visibleKeys
                                        )
                                        if (item != null) currentDragHooks.onStart(item)
                                        item != null
                                    },
                                    move = { local -> currentDragHooks.onMove(listBounds.topLeft + local) },
                                    release = { currentDragHooks.onEnd() },
                                    cancel = { currentDragHooks.onCancel() }
                                )
                            },
                    ) {
                        groups.forEach { group ->
                            if (movingId != null && SubscriptionFolders.owned(group.subscriptionUrl)) return@forEach
                            val members = group.profileIds.mapNotNull(visibleById::get)
                            if (!found.filtered || members.isNotEmpty() || group.id in found.folders) {
                                item(key = "group:${group.id}") {
                                    ReleaseDropZone("group:${group.id}")
                                    FolderHeader(
                                        group = group,
                                        displayName = names.folders.getValue(group.id),
                                        expanded = group.id in expandedGroups || found.filtered,
                                        moving = movingId != null, selected = !actions.managementOnly && group.id == activeFolderId,
                                        searching = found.filtered,
                                        dropHighlighted = drop?.targetKey == "group:${group.id}",
                                        onBounds = { bounds ->
                                            dropZones["group:${group.id}"] = DrawerDropZone(
                                                "group:${group.id}", DrawerZoneKind.FOLDER, bounds, group.id,
                                            )
                                        },
                                        onExpand = {
                                            val openingFolder = group.id !in expandedGroups
                                            expandedGroups = if (openingFolder) expandedGroups + group.id else expandedGroups - group.id
                                            reveal = if (openingFolder) {
                                                val item = members.getOrNull(1) ?: members.firstOrNull()
                                                val target = item?.let { "member:${group.id}:${it.id}" }
                                                    ?: "empty-folder:${group.id}"
                                                LibraryReveal("group:${group.id}", target)
                                            } else {
                                                null
                                            }
                                        },
                                        onActivate = {
                                            finishSearch()
                                            val moving = movingId
                                            if (moving != null) {
                                                if (!SubscriptionFolders.owned(group.subscriptionUrl)) {
                                                    actions.onMoveProfile(moving, group.id, Int.MAX_VALUE)
                                                }
                                                movingId = null
                                            } else if (actions.managementOnly) {
                                                openFolderSettings(group.id)
                                            } else if (group.profileIds.isNotEmpty()) {
                                                actions.onSelectFolder(group.id)
                                            } else if (group.subscriptionUrl != null) {
                                                openFolderSettings(group.id)
                                            } else {
                                                actions.onImportIntoGroup(group.id)
                                            }
                                        },
                                        probe = probes,
                                        choosingSource = choosingSource,
                                        onOpenMenu = {
                                            dismissInput()
                                            folderBench = group.id
                                        },
                                    )
                                    if (movingId == null) {
                                        subscriptionNotices?.get(group.subscriptionUrl)?.let { notice ->
                                            SubscriptionNoticeKey(group.id, notice) {
                                                dismissInput()
                                                subscriptionInfo = group.id
                                            }
                                        }
                                    }
                                }
                                if (group.profileIds.isEmpty() &&
                                    movingId == null &&
                                    found.showEmptyFolder(
                                        group.id,
                                        group.id in expandedGroups
                                    )
                                ) {
                                    item(key = "empty-folder:" + group.id) {
                                        val subscribed = SubscriptionFolders.owned(group.subscriptionUrl)
                                        EmptyLibraryFolder(
                                            group.id, subscribed,
                                            if (choosingSource) {
                                                null
                                            } else {
                                                (
                                                    {
                                                        dismissInput()
                                                        if (subscribed) subscriptionInfo = group.id else actions.onImportIntoGroup(group.id)
                                                    }
                                                    )
                                            }
                                        )
                                    }
                                }
                                if (group.id in expandedGroups || found.filtered) {
                                    items(members, key = { "member:${group.id}:${it.id}" }) { profile ->
                                        val key = "member:${group.id}:${profile.id}"
                                        ReleaseDropZone(key)
                                        // An item brought back by the disclosure must not reuse a disappearing layer.
                                        val placement = if (reducedMotion || searching || choosingSource) {
                                            Modifier
                                        } else {
                                            Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                                        }
                                        Box(placement.padding(start = if (density.fontScale > 1.15f) 24.dp else 48.dp)) {
                                            ProfileDrawerItem(
                                                profile, names.profiles.getValue(profile.id), names.folders.getValue(group.id),
                                                !actions.managementOnly && activeFolderId == null && profile.id == activeProfileId, actions,
                                                siblings = group.profileIds, folderId = group.id, compare = compare,
                                                rules = personalRules[profile.id].orEmpty(),
                                                assignedCountry = group.connection.countries[profile.id],
                                                probe = probes[profile.id],
                                                moving = movingId == profile.id,
                                                dragging = drag?.let { !it.folder && it.id == profile.id } == true,
                                                onBounds = { bounds ->
                                                    dropZones[key] = DrawerDropZone(
                                                        key, DrawerZoneKind.MEMBER, bounds, group.id, profile.id,
                                                    )
                                                },
                                                onMoveRequested = { chooseFolderFor = profile.id },
                                                onOpenMenu = ::dismissInput,
                                                choosingSource = choosingSource || movingId != null,
                                                onClick = {
                                                    finishSearch()
                                                    val moving = movingId
                                                    if (moving == null) {
                                                        actions.openProfile(profile.id)
                                                    } else if (!SubscriptionFolders.owned(group.subscriptionUrl) &&
                                                        !SubscriptionFolders.owned(
                                                            currentProfiles.firstOrNull { it.id == moving }?.subscriptionUrl
                                                        )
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
                        if (ungrouped.isNotEmpty() || movingId != null || drag?.canMove == true) {
                            item(key = "ungrouped") {
                                ReleaseDropZone("ungrouped")
                                val highlighted = drop?.targetKey == "ungrouped"
                                val headerColor by animateColorAsState(
                                    if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    label = "ungrouped-drop",
                                )
                                Text(
                                    stringResource(R.string.drawer_ungrouped),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (highlighted) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(headerColor)
                                        .onGloballyPositioned { bounds ->
                                            dropZones["ungrouped"] = DrawerDropZone(
                                                "ungrouped", DrawerZoneKind.UNGROUPED, bounds.boundsInRoot(),
                                            )
                                        }
                                        .then(
                                            movingId?.let { id ->
                                                Modifier.clickable {
                                                    actions.onMoveProfile(id, null, 0)
                                                    movingId = null
                                                }
                                            } ?: Modifier
                                        )
                                        .padding(LerNetDimens.screenPadding),
                                )
                            }
                        }
                        items(ungrouped, key = { "profile:${it.id}" }) { profile ->
                            val key = "profile:${profile.id}"
                            ReleaseDropZone(key)
                            val placement = if (reducedMotion || searching || choosingSource) {
                                Modifier
                            } else {
                                Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                            }
                            Box(placement) {
                                ProfileDrawerItem(
                                    profile = profile,
                                    displayName = names.profiles.getValue(profile.id),
                                    siblings = ungroupedOrder, folderId = null, compare = compare,
                                    rules = personalRules[profile.id].orEmpty(),
                                    selected = !actions.managementOnly && activeFolderId == null && profile.id == activeProfileId,
                                    actions = actions,
                                    probe = probes[profile.id],
                                    moving = movingId == profile.id,
                                    dragging = drag?.let { !it.folder && it.id == profile.id } == true,
                                    onBounds = { bounds ->
                                        dropZones[key] = DrawerDropZone(key, DrawerZoneKind.PROFILE, bounds, profileId = profile.id)
                                    },
                                    onMoveRequested = { chooseFolderFor = profile.id },
                                    onOpenMenu = ::dismissInput,
                                    choosingSource = choosingSource || movingId != null,
                                    onClick = {
                                        finishSearch()
                                        val moving = movingId
                                        if (moving == null) {
                                            actions.openProfile(profile.id)
                                        } else {
                                            if (moving != profile.id) actions.onReorderUngrouped(moving, profile.id)
                                            movingId = null
                                        }
                                    },
                                )
                                DropGuide(drop?.targetKey == key, drop?.after == true)
                            }
                        }
                    }
                    drag?.let { item ->
                        ProfileDragPreview(
                            item, layerBounds, overDock, drop, drop?.let { dropZones[it.targetKey] }, names
                        )
                    }
                }
            }
            footer()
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
    displayName: String,
    expanded: Boolean,
    moving: Boolean,
    dropHighlighted: Boolean,
    onBounds: (Rect) -> Unit,
    onExpand: () -> Unit,
    onActivate: () -> Unit,
    selected: Boolean,
    searching: Boolean,
    probe: Map<String, ProfileProbe>,
    onOpenMenu: () -> Unit,
    choosingSource: Boolean,
) {
    val readings = remember(group.profileIds, probe) { ShelfReadings.of(group.profileIds) { probe[it].shelfCheck() } }
    LibraryObjectRow(
        modifier = Modifier.fillMaxWidth().onGloballyPositioned { onBounds(it.boundsInRoot()) }.testTag("library_folder_" + group.id)
            .clickable(enabled = !choosingSource || group.profileIds.isNotEmpty(), onClick = onActivate),
        leadingContent = {
            val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FolderDisclosure(expanded, onExpand, "library_expand_" + group.id, enabled = !searching)
                if (subscription) {
                    Icon(
                        Icons.Outlined.Public, stringResource(R.string.expert_subscription_folder),
                        tint = MaterialTheme.colorScheme.primary
                    )
                } else {
                    LibraryMediaGlyph(folder = true)
                }
            }
        },
        headlineContent = {
            Text(displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            LibraryFolderReadings(readings, group.autoFailover)
        },
        selected = selected, highlighted = moving || dropHighlighted,
        trailingContent = {
            if (!choosingSource && !moving) {
                InstrumentIconKey(onClick = onOpenMenu, modifier = Modifier.testTag("library_folder_actions_" + group.id)) {
                    KeyIcon(KeyGlyph.MoreVertical, description = "Действия с папкой " + displayName)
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
    displayName: String,
    location: String = "Без папки",
    selected: Boolean,
    actions: DrawerActions,
    siblings: List<String>,
    folderId: String?,
    rules: List<RuleNodeRecord>,
    compare: ((String) -> Unit)?,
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
    var menu by rememberSaveable(profile.id) { mutableStateOf(false) }
    Surface(
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .graphicsLayer { alpha = if (dragging) 0.28f else 1f },
    ) {
        val check = probe?.let {
            ConfigCheckWords.line(
                checking = it.running, budgetWaitMs = it.budgetWaitMs,
                serverOk = it.reachable == true, serverMs = it.tcpMs, serverChecked = it.reachable != null && !it.running,
                tunnelMs = it.tunnelMs, tunnelFailed = it.tunnelChecked && it.tunnelMs == null
            )
        }
        ProfileActionBlock(profile, displayName, selected, assignedCountry, check, probe?.budgetWaitMs != null, moving, onClick) {
            if (!choosingSource) {
                val index = if (menu) siblings.indexOf(profile.id) else -1
                ProfileOverflow(
                    profile,
                    displayName, folderId, rules, location, actions, probe?.running == true, check?.text, selected, compare,
                    earlier = if (index > 0) ({ actions.onMoveProfile(profile.id, folderId, index - 1) }) else null,
                    later = if (index >= 0 && index < siblings.lastIndex) {
                        (
                            { actions.onMoveProfile(profile.id, folderId, index + 1) }
                            )
                    } else {
                        null
                    },
                    onMoveRequested = onMoveRequested, expanded = menu, onExpanded = {
                        if (it) onOpenMenu()
                        menu = it
                    }
                )
            }
        }
    }
}

@Composable
private fun ProfileActionBlock(
    profile: Profile,
    displayName: String,
    selected: Boolean,
    assignedCountry: String?,
    check: ConfigCheckWords.Line?,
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
            Text(displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            // The same words as the narrow Windows column (shared ConfigCheckWords), without protocol names.
            val line = if (moving) {
                ConfigCheckWords.Line(
                    stringResource(R.string.drawer_move_selected),
                    ConfigCheckWords.Tone.NEUTRAL
                )
            } else {
                check
            }
            LibraryProfileDetails(profile.name, assignedCountry, profile.selectedOutbound()?.singBoxJson) {
                line?.let {
                    CompactLabel(
                        it.text, it.compactText,
                        color = when (it.tone) {
                            ConfigCheckWords.Tone.OK -> LerNetOk
                            ConfigCheckWords.Tone.BAD -> MaterialTheme.colorScheme.error
                            ConfigCheckWords.Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = if (awaitingBudget || moving) 2 else 1,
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
        selected = selected, highlighted = moving,
    )
}

@Composable
private fun LibraryObjectRow(
    modifier: Modifier,
    selected: Boolean,
    highlighted: Boolean,
    headlineContent: @Composable () -> Unit,
    supportingContent: @Composable () -> Unit,
    leadingContent: @Composable () -> Unit,
    trailingContent: @Composable () -> Unit
) {
    Row(
        modifier.padding(horizontal = 8.dp, vertical = 2.dp).libraryObjectSurface(selected, lifted = highlighted).heightIn(min = 48.dp)
            .padding(start = 9.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        leadingContent()
        Column(Modifier.weight(1f)) {
            ProvideTextStyle(MaterialTheme.typography.titleSmall, headlineContent)
            CompositionLocalProvider(LocalContentColor provides LightGuide.muted) {
                ProvideTextStyle(MaterialTheme.typography.bodySmall, supportingContent)
            }
        }
        trailingContent()
    }
}

@Composable
private fun ProfileOverflow(
    profile: Profile,
    displayName: String,
    folderId: String?,
    rules: List<RuleNodeRecord>,
    location: String,
    actions: DrawerActions,
    probing: Boolean,
    measurement: String?,
    selected: Boolean,
    compare: ((String) -> Unit)?,
    earlier: (() -> Unit)?,
    later: (() -> Unit)?,
    onMoveRequested: () -> Unit,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit
) {
    InstrumentIconKey(onClick = { onExpanded(true) }, modifier = Modifier.testTag("library_manage_" + profile.id)) {
        KeyIcon(KeyGlyph.MoreVertical, description = stringResource(R.string.more))
    }
    var deleting by remember(profile, folderId, rules) { mutableStateOf(false) }
    if (deleting) {
        RemoveProfileDialog(
            displayName, rules.size, folderId != null,
            { deleting = false }, {
                deleting = false
                actions.onDelete(ProfileRemoval(profile, folderId, rules))
            }
        )
    }
    if (!expanded) return
    val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
    CassetteBench(
        profile.name, profile.selectedOutbound()?.type?.uppercase() ?: "Конфиг", location,
        measurement ?: "Нет измерения", probing,
        displayName = displayName,
        close = { onExpanded(false) }, probe = { actions.onProbe(listOf(profile.id)) },
        copy = {
            onExpanded(false)
            actions.onDuplicate(profile)
        },
        compare = compare?.let { open ->
            {
                onExpanded(false)
                open(profile.id)
            }
        },
        edit = if (owned) {
            null
        } else {
            (
                {
                    onExpanded(false)
                    actions.onConfig(profile.id)
                }
                )
        },
        subscription = if (owned) {
            (
                {
                    onExpanded(false)
                    actions.onConfig(profile.id)
                }
                )
        } else {
            null
        },
        rules = if (owned) {
            null
        } else {
            (
                {
                    onExpanded(false)
                    actions.onRoutes(profile.id)
                }
                )
        },
        rename = if (owned) null else ({ name -> actions.onRename(profile.id, name) }),
        move = if (owned) {
            null
        } else {
            (
                {
                    onExpanded(false)
                    onMoveRequested()
                }
                )
        },
        remove = if (owned) {
            null
        } else {
            (
                {
                    onExpanded(false)
                    deleting = true
                }
                )
        },
        select = if (actions.managementOnly || selected) {
            null
        } else {
            (
                {
                    onExpanded(false)
                    actions.openProfile(profile.id)
                }
                )
        },
        earlier = earlier?.takeUnless { owned }?.let { shift ->
            {
                onExpanded(false)
                shift()
            }
        },
        later = later?.takeUnless { owned }?.let { shift ->
            {
                onExpanded(false)
                shift()
            }
        }
    )
}
