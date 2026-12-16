package app.lernet.desktop

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.LibraryItem
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.ui.controls.SiteReserveDrop

internal class DesktopShelfSource(
    val saved: StoredState,
    val tunnel: TunnelSnapshot,
    val probes: Map<String, ProbeResult>,
)

internal class ShelfCommands(
    val onImport: (String?) -> Unit,
    val onGroupRoutes: (String) -> Unit,
    val onExportGroup: (StoredGroup) -> Unit,
    val onSelect: (WindowsSelection) -> Unit,
    val onProfileRoutes: (String) -> Unit = {},
    val onEditor: ((StoredProfile) -> Unit)? = null,
)

internal class ShelfInteraction(
    val compact: Boolean = false,
    val expertActive: Boolean = false,
    val inspect: ((String, Boolean) -> Unit)? = null,
    val choosing: Boolean = false,
    val onEndSelection: () -> Unit = {},
)

internal class ShelfDrop(
    val dockBounds: () -> Rect? = { null },
    val onDockHover: (Boolean) -> Unit = {},
    val siteDrop: SiteReserveDrop? = null,
)

@Composable
internal fun ConfigList(
    source: DesktopShelfSource,
    controller: DesktopController,
    commands: ShelfCommands,
    interaction: ShelfInteraction = ShelfInteraction(),
    drop: ShelfDrop = ShelfDrop(),
    shelfView: DesktopShelfView = remember { DesktopShelfView() },
    addAction: @Composable () -> Unit,
) {
    val index = remember(source.saved.profiles, source.saved.groups) { ShelfIndex(source.saved) }
    val management = interaction.inspect != null || interaction.expertActive
    val picker = if (management) null else confirmedProfileSelection(source.saved, source.tunnel, controller, commands.onSelect)
    val session = ShelfSession(
        source, controller, commands, interaction, drop, shelfView, index, picker, remember { ShelfPrompts() },
    )
    if (interaction.choosing && !management) {
        DesktopCassetteChooser(
            source.saved, source.probes, shelfView, interaction.onEndSelection, session::selectProfile, session::selectFolder,
        )
        return
    }
    val content = session.rememberShelfContent()
    content.Dialogs()
    content.Library(addAction)
}

internal class ShelfIndex(saved: StoredState) {
    val names = saved.libraryLabels()
    val grouped = saved.profiles.groupBy { it.groupId }
    val profilesById = saved.profiles.associateBy { it.id }
    val groupsById = saved.groups.associateBy { it.id }
    val catalogue =
        saved.profiles.map { profile ->
            val owner = groupsById[profile.groupId]
            LibraryItem(
                profile.id, profile.name, names.owner(profile.id), owner?.connection?.countries?.get(profile.id),
                SubscriptionFolders.owned(profile.subscriptionUrl), profile.selectedOutbound, names.profiles[profile.id]
            )
        }
}

internal class ShelfSession(
    val source: DesktopShelfSource,
    val controller: DesktopController,
    val commands: ShelfCommands,
    val interaction: ShelfInteraction,
    val drop: ShelfDrop,
    val shelfView: DesktopShelfView,
    val index: ShelfIndex,
    val picker: DesktopSourcePicker?,
    val prompts: ShelfPrompts,
) {
    val saved = source.saved
    val tunnel = source.tunnel
    val probes = source.probes
    val names = index.names
    val grouped = index.grouped
    val management = picker == null
    val openEditor: (StoredProfile) -> Unit = commands.onEditor ?: { prompts.editProfile = it }
    val compare: ((String) -> Unit)? = if (saved.profiles.size > 1) ({ prompts.comparing = it }) else null

    fun selectProfile(id: String) = activate(id, folder = false)
    fun selectFolder(id: String) = activate(id, folder = true)

    private fun activate(id: String, folder: Boolean) {
        when {
            interaction.inspect != null -> interaction.inspect.invoke(id, folder)
            picker != null -> picker(id, folder)
            folder -> prompts.openFolderSettings(id)
            else -> saved.profiles.firstOrNull { it.id == id }?.let { commands.onEditor?.invoke(it) }
        }
    }

    fun resetSearch() {
        shelfView.search = ""
        shelfView.filter = LibraryFilter.ALL
    }

    fun openFolder(id: String) {
        shelfView.collapsed = shelfView.collapsed - id
    }
}

@Composable
internal fun rememberSavedExits(profiles: List<StoredProfile>) = remember(profiles) {
    SavedBoostExits.from(profiles, StoredProfile::id, StoredProfile::selectedOutbound)
}
