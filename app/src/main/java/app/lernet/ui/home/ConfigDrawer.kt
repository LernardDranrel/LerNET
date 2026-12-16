package app.lernet.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.nav.intersectsWindow
import app.lernet.ui.theme.LerNetDimens

@Composable
internal fun ConfigDrawer(
    catalog: DrawerCatalog,
    actions: DrawerActions,
    window: DrawerWindow = DrawerWindow(),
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
    val drawerState = window.drawerState
    if (drawerState != null && !drawerState.intersectsWindow(measured)) {
        Spacer(panel.fillMaxHeight())
        return
    }
    val scope = rememberDrawerScope(catalog, window, actions)
    val position = scope.rememberPosition(libraryFolders, libraryScroll)
    val drag = remember(position.list) { DrawerDrag(position.list) }
    scope.DrawerOverlays()
    scope.DrawerPanel(panel, position, drag, header, footer)
}

@Composable
private fun DrawerScope.DrawerPanel(
    modifier: Modifier,
    position: DrawerPosition,
    drag: DrawerDrag,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    val found = results()
    val filteredProfiles = remember(profiles, found) {
        if (found.filtered) profiles.filter { it.id in found.ids } else profiles
    }
    ModalDrawerSheet(
        modifier = modifier.testTag("library_drawer"), drawerContainerColor = LightGuide.surface,
        drawerShape = RectangleShape
    ) {
        Column(Modifier.fillMaxHeight().instrumentRail().onPreviewKeyEvent(::handleKey)) {
            header()
            DrawerToolbar(drag, found, filteredProfiles)
            HorizontalDivider(color = LightGuide.outlineMuted)
            if (!hasItems) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding)) {
                    EmptySignalPanel(
                        stringResource(R.string.empty_profiles),
                        stringResource(R.string.empty_profiles_body), Modifier.testTag("library_empty"),
                        stringResource(R.string.drawer_new_profile), actions.files.onImport, media = true
                    )
                }
            } else if (filteredProfiles.isEmpty() && found.folders.isEmpty() && !found.preparing) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding)) {
                    EmptySignalPanel(
                        stringResource(R.string.search_profiles_empty),
                        stringResource(R.string.library_no_filter_matches), Modifier.testTag("library_empty_filter"),
                        "Сбросить поиск", search::finishSearch, media = true
                    )
                }
            } else {
                DrawerShelf(position, drag, found, filteredProfiles, Modifier.weight(1f))
            }
            footer()
        }
    }
}
