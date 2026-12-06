package app.lernet.ui.nav

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import app.lernet.R
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.homeRouteOwnerId
import app.lernet.ui.routes.RouteEditorViewModel

internal val vpnSections = listOf(Dest.Home, Dest.Routes, Dest.Diag)

@Composable
internal fun VpnSections(nav: NavHostController, entry: NavBackStackEntry, home: HomeUiState) {
    val route = entry.destination.route
    val selected = vpnSections.firstOrNull { it.route == route }
        ?: Dest.Diag.takeIf { route == Dest.Network.route || route == Dest.Trace.route }
    val editor = if (selected == Dest.Routes) hiltViewModel<RouteEditorViewModel>(entry).state.collectAsStateWithLifecycle().value else null
    var pending by remember(entry) { mutableStateOf<Dest?>(null) }
    fun open(dest: Dest) {
        val route = if (dest == Dest.Routes) homeRouteOwnerId(home)?.let(Dest.Routes::of) ?: return else dest.route
        if (selected == null) nav.navigate(route) { launchSingleTop = true }
        else if (dest == Dest.Home) nav.popBackStack(Dest.Home.route, false)
        else nav.navigate(route) { popUpTo(Dest.Home.route); launchSingleTop = true }
    }
    val secondary = selected == Dest.Diag && route != Dest.Diag.route
    VpnSectionBar(selected, canOpenRules = selected == Dest.Routes || homeRouteOwnerId(home) != null,
        reactivate = secondary) { dest ->
        if ((dest != selected || secondary) && editor?.saving != true) {
            if (editor != null && !editor.loading && !editor.routesLocked && !editor.saved) pending = dest else open(dest)
        }
    }
    pending?.let { dest ->
        InstrumentDialog(onDismissRequest = { pending = null }, title = { Text(stringResource(R.string.routes_unsaved_title)) },
            text = { Text(stringResource(R.string.routes_unsaved_body)) },
            confirmButton = { InstrumentAuxKey({ pending = null; open(dest) }) { Text(stringResource(R.string.routes_leave)) } },
            dismissButton = { InstrumentAuxKey({ pending = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun VpnSectionBar(selected: Dest?, canOpenRules: Boolean, reactivate: Boolean = false, onSelect: (Dest) -> Unit) {
    val visible = if (canOpenRules) vpnSections else vpnSections.filter { it != Dest.Routes }
    val title: (Dest?) -> String = { when (it) {
        Dest.Home -> "Пульт"
        Dest.Routes -> "Схема"
        Dest.Diag -> "Диагностика"
        else -> "Сеть"
    } }
    InstrumentTabs<Dest?>(visible, selected, title, { it?.let(onSelect) },
        Modifier.fillMaxWidth().instrumentRail().navigationBarsPadding().padding(vertical = 3.dp),
        tag = { "vpn_section_${it?.route?.substringBefore('/')}" }, accessibilityTitle = title,
        reactivateSelected = reactivate)
}
