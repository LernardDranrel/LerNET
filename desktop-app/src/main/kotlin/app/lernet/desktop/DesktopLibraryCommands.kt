package app.lernet.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.config.model.LibraryFilter
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

private class ExportSelection(val groupId: String?)

internal class DesktopShelfView {
    var search by mutableStateOf("")
    var filter by mutableStateOf(LibraryFilter.ALL)
    var collapsed by mutableStateOf(emptySet<String>())
    var openEmpty by mutableStateOf(emptySet<String>())
    var firstIndex = 0
    var firstOffset = 0
}

internal class DesktopLibraryCommands {
    private var importOpen by mutableStateOf(false)
    private var importDraft by mutableStateOf("")
    private var importGroupId by mutableStateOf<String?>(null)
    private var newGroupOpen by mutableStateOf(false)
    private var exportRequest by mutableStateOf<ExportSelection?>(null)

    fun openImport(groupId: String?, raw: String = "") {
        importGroupId = groupId
        importDraft = raw
        importOpen = true
    }

    fun exportGroup(group: StoredGroup) {
        exportRequest = ExportSelection(group.id)
    }

    @Composable
    fun CreateKey(controller: DesktopController) {
        val ui by controller.state.collectAsState()
        var createMenu by remember { mutableStateOf(false) }
        Box {
            GroupActionButton("Добавить конфиг или папку", onClick = { createMenu = true }) { color ->
                KeyIcon(KeyGlyph.Add, tint = color)
            }
            InstrumentMenu(createMenu, onDismissRequest = { createMenu = false }) {
                InstrumentMenuItem(text = { Text("Импортировать конфиг") }, onClick = {
                    openImport(null)
                    createMenu = false
                })
                InstrumentMenuItem(text = { Text("Импорт архива LerNET") }, enabled = !ui.busy && ui.archive == null, onClick = {
                    createMenu = false
                    chooseTransferFile(controller::showMessage)?.let(controller.archives::importFrom)
                })
                InstrumentMenuItem(text = { Text("Создать папку") }, onClick = {
                    newGroupOpen = true
                    createMenu = false
                })
                InstrumentMenuItem(text = { Text("Экспортировать всё") }, enabled = !ui.archiveBusy && ui.archive == null, onClick = {
                    createMenu = false
                    exportRequest = ExportSelection(null)
                })
            }
        }
    }

    @Composable
    fun Dialogs(controller: DesktopController, saved: StoredState) {
        if (importOpen) {
            val workspace = LocalWorkspaceImport.current
            ImportDialog(
                saved,
                onDismiss = {
                    importOpen = false
                    importDraft = ""
                },
                initial = importDraft,
                initialFolder = importGroupId,
                actions = DesktopImportActions(
                    download = controller.imports::download,
                    save = controller.imports::save,
                    restore = { offer, links -> controller.archives.save(offer, links, false, workspace) },
                ),
            )
        }
        if (newGroupOpen) {
            NameDialog("Новая папка", "", { newGroupOpen = false }) {
                controller.library.addGroup(it)
                newGroupOpen = false
            }
        }
        exportRequest?.let { request ->
            val offer = remember(request) {
                if (request.groupId == null) {
                    controller.archiveOffer?.invoke(saved) ?: DesktopArchiveOffer(saved)
                } else {
                    DesktopArchiveOffer(saved, request.groupId)
                }
            }
            val contents = offer.contents
            if (contents == null) {
                LaunchedEffect(offer) {
                    exportRequest = null
                    controller.showMessage(ArchiveOptions.CHANGED)
                }
            } else {
                ArchiveExportDialog(contents, { exportRequest = null }) { options ->
                    exportRequest = null
                    val name = contents.fileName(options)
                    chooseTransferFile(controller::showMessage, name)?.let { controller.archives.exportTo(it, offer, options) }
                }
            }
        }
    }
}

@Composable
internal fun ExpertConfigShelf(
    controller: DesktopController,
    shelfView: DesktopShelfView,
    expertActive: Boolean = false,
    inspect: (String, Boolean) -> Unit,
) {
    val ui by controller.state.collectAsState()
    val tunnel by controller.tunnel.state.collectAsState()
    val commands = remember { DesktopLibraryCommands() }
    ConfigList(
        DesktopShelfSource(ui.saved, tunnel = tunnel, probes = ui.probes),
        controller,
        commands = ShelfCommands(
            onImport = { commands.openImport(it) },
            onGroupRoutes = { inspect(it, true) },
            onExportGroup = commands::exportGroup,
            onSelect = { inspect(it.profile.id, false) },
            onProfileRoutes = { inspect(it, false) },
        ),
        interaction = ShelfInteraction(compact = true, expertActive = expertActive, inspect = inspect),
        shelfView = shelfView,
    ) {
        commands.CreateKey(controller)
    }
    commands.Dialogs(controller, ui.saved)
}
