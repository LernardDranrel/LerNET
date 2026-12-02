package app.lernet.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.*
import app.lernet.ui.expert.AppModeTabs
import app.lernet.ui.icons.LerNetSymbols

internal val LocalWorkspaceStatus = staticCompositionLocalOf<StripStatus?> { null }

@Composable
internal fun WorkspaceToolbar(expert: Boolean, library: () -> Unit, journal: () -> Unit, settings: () -> Unit,
    vpnMode: () -> Unit, expertMode: (() -> Unit)?, more: (@Composable () -> Unit)? = null) {
    val status = LocalWorkspaceStatus.current
    val inspector = LocalOpenInspector.current
    Column(Modifier.fillMaxWidth().background(LightGuide.surface).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 45.dp).padding(horizontal = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            InstrumentIconKey(library) { Icon(LerNetSymbols.menu(), stringResource(R.string.cd_configs)) }
            Column(Modifier.weight(1f).then(if (inspector != null) Modifier.clickable(role = Role.Button, onClick = inspector) else Modifier)) {
                Text("LerNET", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
                if (status != null) Row(Modifier.testTag("status_strip"), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Spacer(Modifier.size(7.dp).background(when (status.tone) {
                        StripTone.OK -> LightGuide.success
                        StripTone.WAIT -> LightGuide.warning
                        StripTone.BAD -> LightGuide.problem
                        StripTone.OFF -> LightGuide.muted
                    }, CircleShape))
                    Text(status.text, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            InspectorAction()
            InstrumentIconKey(journal, Modifier.testTag(if (expert) "expert_diag" else "home_diag")) {
                Icon(LerNetSymbols.journal(), stringResource(R.string.cd_diag))
            }
            InstrumentIconKey(settings, Modifier.testTag(if (expert) "expert_settings" else "home_settings")) {
                Icon(LerNetSymbols.settings(), stringResource(R.string.cd_settings))
            }
            more?.invoke()
        }
        expertMode?.let { AppModeTabs(expert, vpnMode, it, Modifier.testTag(if (expert) "expert_mode_switch" else "home_mode_switch")) }
        HorizontalDivider(color = LightGuide.outlineMuted)
    }
}

@Composable
internal fun WorkspaceFrame(secondary: Boolean, withSections: Boolean, header: @Composable () -> Unit,
    footer: @Composable () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        if (secondary) header()
        Box(Modifier.weight(1f).fillMaxWidth()
            .then(if (withSections) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)
            .then(if (secondary) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier), content = content)
        footer()
    }
}
