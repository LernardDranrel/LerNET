package app.lernet.ui.nav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentLamp
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.WorkspaceLabels
import app.lernet.ui.controls.WorkspaceModeSwitch
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.icons.LerNetSymbols

internal val LocalWorkspaceStatus = staticCompositionLocalOf<StripStatus?> { null }

@Composable
internal fun WorkspaceToolbar(
    expert: Boolean,
    library: () -> Unit,
    journal: (() -> Unit)?,
    settings: () -> Unit,
    vpnMode: () -> Unit,
    expertMode: (() -> Unit)?,
    more: (@Composable (compactInspector: Boolean) -> Unit)? = null
) {
    Column(Modifier.fillMaxWidth().instrumentRail().statusBarsPadding()) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 7.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            val wide = maxWidth >= 600.dp
            val fontScale = LocalDensity.current.fontScale
            val dense = maxWidth < 350.dp || (fontScale > 1.3f && maxWidth < 412.dp)
            val leftWidth = when {
                wide -> 190.dp
                dense -> 44.dp
                else -> 92.dp
            }
            val rightWidth = if (wide) 190.dp else 92.dp
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    Modifier.width(leftWidth), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    InstrumentIconKey(library, Modifier.size(44.dp).testTag("workspace_library")) {
                        Icon(LerNetSymbols.menu(), stringResource(R.string.cd_configs))
                    }
                    if (!dense) InspectorKey(wide)
                    if (wide) Text("LerNET", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    WorkspaceChoice(expert, wide, vpnMode, expertMode)
                }
                ToolbarEnd(expert, dense, wide, rightWidth, settings, journal, more)
            }
        }
        HorizontalDivider(color = LightGuide.outlineMuted)
    }
}

@Composable
private fun InspectorKey(wide: Boolean) {
    val inspector = LocalOpenInspector.current ?: return
    val status = LocalWorkspaceStatus.current
    val lamp = when (status?.tone) {
        StripTone.OK -> LightGuide.success
        StripTone.WAIT -> LightGuide.warning
        StripTone.BAD -> LightGuide.problem
        StripTone.OFF, null -> LightGuide.muted
    }
    InstrumentIconKey(
        inspector,
        Modifier.size(44.dp).testTag("session_inspector")
            .semantics {
                contentDescription = "Сведения о сеансе"
                if (status != null) stateDescription = status.text
            }
    ) {
        Box(Modifier.size(25.dp), contentAlignment = Alignment.Center) {
            Icon(LerNetSymbols.probe(), contentDescription = null, modifier = Modifier.size(20.dp))
            if (!wide && status != null) InstrumentLamp(lamp, Modifier.align(Alignment.TopEnd).testTag("status_strip"))
        }
    }
}

@Composable
private fun WorkspaceChoice(expert: Boolean, wide: Boolean, vpnMode: () -> Unit, expertMode: (() -> Unit)?) {
    if (expertMode != null) {
        WorkspaceModeSwitch(
            expert,
            WorkspaceLabels(
                vpnLabel = stringResource(R.string.expert_tab_vpn),
                expertLabel = stringResource(R.string.expert_tab_expert),
                description = stringResource(R.string.mode_switch),
            ),
            { if (it) expertMode() else vpnMode() },
            modifier = Modifier.widthIn(max = if (wide) 190.dp else 167.dp).fillMaxWidth()
                .testTag(if (expert) "expert_mode_switch" else "home_mode_switch"),
            minSegmentHeight = 42.dp,
        )
    } else if (!wide) {
        Text("LerNET", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
    }
}

@Composable
private fun ToolbarEnd(
    expert: Boolean,
    dense: Boolean,
    wide: Boolean,
    rightWidth: Dp,
    settings: () -> Unit,
    journal: (() -> Unit)?,
    more: (@Composable (compactInspector: Boolean) -> Unit)?,
) {
    val status = LocalWorkspaceStatus.current
    val compactInspector = dense && LocalOpenInspector.current != null
    Row(
        Modifier.width(rightWidth), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)
    ) {
        if (wide && status != null) {
            Text(
                status.text, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.weight(1f).testTag("status_strip"), maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        when {
            more != null -> more(compactInspector)
            compactInspector -> InspectorKey(wide)
            journal != null -> InstrumentIconKey(
                journal,
                Modifier.size(44.dp)
                    .testTag(if (expert) "expert_diag" else "home_diag")
            ) {
                Icon(LerNetSymbols.journal(), stringResource(R.string.cd_diag))
            }
        }
        InstrumentIconKey(settings, Modifier.size(44.dp).testTag(if (expert) "expert_settings" else "home_settings")) {
            Icon(LerNetSymbols.settings(), stringResource(R.string.cd_settings))
        }
    }
}
