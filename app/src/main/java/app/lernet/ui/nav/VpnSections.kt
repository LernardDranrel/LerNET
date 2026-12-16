package app.lernet.ui.nav

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.WorkspaceSectionKeys
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.homeRouteOwnerId

internal val vpnSections = listOf(Dest.Home, Dest.Routes, Dest.Diag)

@Composable
internal fun VpnSections(nav: NavHostController, entry: NavBackStackEntry, home: HomeUiState, visits: WorkspaceVisits) {
    val route = entry.destination.route
    val selected = vpnSections.firstOrNull { it.route == route } ?: when (route) {
        Dest.Network.route, Dest.Trace.route -> Dest.Diag
        Dest.SiteCheck.route -> if (nav.previousBackStackEntry?.destination?.route == Dest.Diag.route) Dest.Diag else Dest.Home
        else -> null
    }
    val secondary = route == Dest.SiteCheck.route || selected == Dest.Diag && route != Dest.Diag.route
    VpnSectionBar(
        selected, canOpenRules = selected == Dest.Routes || homeRouteOwnerId(home) != null,
        reactivate = secondary
    ) { dest ->
        if (dest != selected || secondary) {
            val target = if (dest == Dest.Routes) homeRouteOwnerId(home)?.let(Dest.Routes::of) else dest.route
            if (target != null) visits.open(target, tab = selected != null)
        }
    }
}

@Composable
internal fun VpnSectionBar(selected: Dest?, canOpenRules: Boolean, reactivate: Boolean = false, onSelect: (Dest) -> Unit) {
    val visible = if (canOpenRules) vpnSections else vpnSections.filter { it != Dest.Routes }
    val title: (Dest?) -> String = {
        when (it) {
            Dest.Home -> "Пульт"
            Dest.Routes -> "Схема"
            Dest.Diag -> "Диагностика"
            else -> "Сеть"
        }
    }
    WorkspaceSectionKeys<Dest?>(
        visible,
        selected,
        title,
        { it?.let(onSelect) },
        modifier = Modifier.navigationBarsPadding(),
        compact = true,
        options = TabOptions(
            glyph = {
                when (it) {
                    Dest.Home -> KeyGlyph.Deck
                    Dest.Routes -> KeyGlyph.Branch
                    else -> KeyGlyph.Pulse
                }
            },
            tag = { "vpn_section_${it?.route?.substringBefore('/')}" },
            reactivateSelected = reactivate,
        ),
    )
}
