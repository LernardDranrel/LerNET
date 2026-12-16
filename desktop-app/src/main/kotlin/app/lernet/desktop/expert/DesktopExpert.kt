@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.desktop.DesktopHeaderActions
import app.lernet.desktop.DesktopInspector
import app.lernet.desktop.DesktopInspectorHost
import app.lernet.desktop.DesktopPaneWidths
import app.lernet.desktop.DesktopSideSheet
import app.lernet.desktop.DesktopWorkspaceSidebar
import app.lernet.desktop.InspectionActions
import app.lernet.desktop.LocalDesktopHeaderActions
import app.lernet.desktop.LocalDesktopInspector
import app.lernet.desktop.LocalWorkspacePanes
import app.lernet.desktop.PaneGrip
import app.lernet.desktop.WorkspacePaneSettings
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PauseAnnouncements
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.controls.TemplateChoices
import app.lernet.ui.controls.WorkspaceSectionKeys
import app.lernet.ui.controls.instrumentDesk

/** The controller alone starts networking and acknowledges applied revisions. */
@Composable
internal fun DesktopExpert(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier = Modifier,
    chrome: DesktopExpertChrome = DesktopExpertChrome(),
    library: ExpertLibraryActions = ExpertLibraryActions(),
    onTemplateChange: suspend (TemplateAction) -> String? = { "Шаблоны доступны в открытой рабочей области." },
    requests: ExpertPageRequests = ExpertPageRequests(),
) {
    // The runtime has already compiled the same draft and inventory on a worker thread.
    val validation = state.draftErrors ?: remember(state.draft, state.profiles, state.folders) {
        ExpertPolicyEditing.validation(state)
    }
    val paneSettings = LocalWorkspacePanes.current ?: remember { WorkspacePaneSettings() }
    val frame = ExpertDesktopFrame(
        state, onIntent, chrome, library, onTemplateChange, requests,
        expertNavigationState(state), validation, paneSettings,
    )
    frame.Workspace(modifier)
    frame.ConfirmAction()
}

@Composable
private fun ExpertDesktopFrame.Workspace(modifier: Modifier) {
    if (page != ExpertPage.OVERVIEW || state.busy || !state.workspaceReady || requests.exitsRequested) PauseAnnouncements()
    LaunchedEffect(requests.exitsRequested) {
        if (requests.exitsRequested) {
            openPage(ExpertPage.EXITS)
            requests.onExitsShown()
        }
    }
    LaunchedEffect(requests.overviewRequested) {
        if (requests.overviewRequested) {
            openPage(ExpertPage.OVERVIEW)
            requests.onOverviewShown()
        }
    }
    val pageStates = rememberSaveableStateHolder()
    val inspectorHost = remember(paneSettings) {
        DesktopInspectorHost {
            paneSettings.inspectorHidden = false
            inspectorOpen = true
        }
    }
    CompositionLocalProvider(LocalDesktopInspector provides inspectorHost) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val panes = DesktopPaneWidths(maxWidth, paneSettings)
            val docked = panes.dockInspector
            val dockLibrary = panes.dockLibrary
            val libraryPane: @Composable () -> Unit = { Library(panes) }
            Row(
                modifier.fillMaxSize().onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.S && canSave) {
                        onIntent(ExpertIntent.SaveDraft)
                        true
                    } else {
                        false
                    }
                },
            ) {
                if (dockLibrary) {
                    libraryPane()
                    PaneGrip(true, panes)
                }
                Column(Modifier.weight(1f).fillMaxHeight().instrumentDesk()) {
                    Header(panes)
                    Pages(this@Workspace, panes, pageStates)
                    Sections()
                }
                if (docked) PaneGrip(false, panes)
                Inspector(panes)
            }
            if (!panes.canDockLibrary && libraryOpen) {
                DesktopSideSheet(
                    true,
                    { libraryOpen = false },
                    panes.library,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        libraryPane()
                        Box(Modifier.align(Alignment.BottomCenter)) { chrome.notices(false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpertDesktopFrame.Library(panes: DesktopPaneWidths) {
    DesktopWorkspaceSidebar(width = panes.library, showBrand = chrome.showSidebarBrand) {
        val inspect: (LibraryObject) -> Unit = { item ->
            libraryOpen = false
            inspectObject = item
            openPage(ExpertPage.EXITS)
        }
        if (chrome.libraryRail == null) {
            ExpertLibraryRail(
                state, inspect,
                library.onAddProfile?.let { add ->
                    {
                        libraryOpen = false
                        add()
                    }
                }
            )
        } else {
            chrome.libraryRail { id, folder -> inspect(LibraryObject(id, folder)) }
        }
    }
}

@Composable
private fun ExpertDesktopFrame.Inspector(panes: DesktopPaneWidths) {
    DesktopInspector(
        "Эксперт · " + page.title,
        expertInspection(state) { target ->
            inspectorOpen = false
            if (target == ExpertPage.PREVIEW) {
                recordedFlow = null
                recordedPathOnly = false
                previewRequest++
            }
            openPage(target)
        },
        InspectionActions(null),
        inspectorOpen && !panes.canDockInspector,
        { inspectorOpen = false },
        panes.dockInspector,
        panes.inspector,
    )
}

@Composable
private fun ExpertDesktopFrame.Header(panes: DesktopPaneWidths) {
    val dockLibrary = panes.dockLibrary
    val docked = panes.dockInspector
    CompositionLocalProvider(
        LocalDesktopHeaderActions provides
            DesktopHeaderActions(
                library = { if (panes.canDockLibrary) paneSettings.libraryHidden = dockLibrary else libraryOpen = true },
                inspector = { if (panes.canDockInspector) paneSettings.inspectorHidden = docked else inspectorOpen = true },
                libraryDocked = dockLibrary, inspectorDocked = docked,
                settings = if (chrome.appSettings == null) null else ({ openPage(ExpertPage.APP_SETTINGS) }),
            ),
        content = chrome.topChrome
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val smallHeader = maxWidth < 735.dp
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 42.dp)
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.weight(1f)) {
                if (state.workspaceReady) {
                    val choices = remember(state.templateChoices) {
                        state.templateChoices.map { it.id to it.name }
                    }
                    val pickerWidth = 236.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                    ExpertTemplatePicker(
                        TemplateChoices(
                            choices,
                            selectedId = state.selectedTemplateId,
                            protectedId = state.appliedTemplateId,
                            catalog = state.templateChoices,
                        ),
                        enabled = !state.busy && state.phase !in setOf(ExpertPhase.STARTING, ExpertPhase.STOPPING),
                        onChange = onTemplateChange,
                        modifier = Modifier.widthIn(max = pickerWidth),
                        compact = true,
                    )
                }
            }
            ExpertWorkspaceMenu(state, onIntent, smallHeader, openPage) { confirmation = it }
        }
    }
    HorizontalDivider(color = ExpertColors.border)
}

@Composable
private fun ExpertDesktopFrame.Sections() {
    val selected = when (page) {
        ExpertPage.EXITS, ExpertPage.PROTECTION -> ExpertPage.OVERVIEW
        ExpertPage.PREVIEW -> ExpertPage.ROUTES
        else -> page
    }
    WorkspaceSectionKeys(
        ExpertNavPages,
        selected,
        { it.title },
        openPage,
        options = TabOptions(
            glyph = {
                when (it) {
                    ExpertPage.OVERVIEW -> KeyGlyph.Deck
                    ExpertPage.ROUTES -> KeyGlyph.Branch
                    else -> KeyGlyph.Pulse
                }
            },
            reactivateSelected = selected != page,
        ),
    )
}

@Composable
private fun ExpertWorkspaceMenu(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    compact: Boolean,
    go: (ExpertPage) -> Unit,
    confirm: (ExpertIntent) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        InstrumentAuxKey(onClick = { menu = true }, modifier = Modifier.testTag("expert_tools_open")) {
            if (compact) KeyIcon(KeyGlyph.MoreHorizontal, description = "Инструменты") else Text("Инструменты ▾")
        }
        InstrumentMenu(menu, onDismissRequest = { menu = false }) {
            InstrumentMenuItem(
                text = { Text("Защита и DNS") }, onClick = {
                    menu = false
                    go(ExpertPage.PROTECTION)
                },
                modifier = Modifier.testTag("expert_protection_open")
            )
            InstrumentMenuItem(text = { Text("Анализ сети") }, onClick = {
                menu = false
                onIntent(ExpertIntent.OpenNetworkObservation)
            })
            HorizontalDivider()
            if (state.appliedRevision != null && (state.hasDraftChanges || state.hasUnappliedChanges)) {
                InstrumentMenuItem(
                    text = { Text("Скопировать действующую схему в черновик…") },
                    onClick = {
                        menu = false
                        confirm(ExpertIntent.RestoreAppliedToDraft)
                    }, enabled = !state.busy,
                    modifier = Modifier.testTag("expert_restore_draft"),
                )
            }
            InstrumentMenuItem(
                text = { Text(if (state.historyClearing) "Очищаем историю…" else "Очистить завершённую историю") },
                onClick = {
                    menu = false
                    confirm(ExpertIntent.ClearConnectionHistory)
                },
                enabled = !state.busy &&
                    !state.historyClearing &&
                    state.connections.any { state.nativeTunnel == null || it.active == false || it.identity != state.nativeTunnel },
                modifier = Modifier.testTag("expert_clear_history")
            )
            InstrumentMenuItem(
                text = { Text("Импортировать рабочую схему") },
                onClick = {
                    menu = false
                    onIntent(ExpertIntent.Import)
                }, enabled = state.workspaceReady && !state.busy, modifier = Modifier.testTag("expert_workspace_import"),
            )
            InstrumentMenuItem(
                text = { Text("Сохранить рабочую схему в файл") },
                onClick = {
                    menu = false
                    onIntent(ExpertIntent.Export)
                }, enabled = state.workspaceReady && !state.busy, modifier = Modifier.testTag("expert_workspace_export"),
            )
        }
    }
}
