package app.lernet.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentLamp
import app.lernet.ui.controls.LightGuide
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
    val status = LocalWorkspaceStatus.current
    val inspector = LocalOpenInspector.current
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
            val lamp = when (status?.tone) {
                StripTone.OK -> LightGuide.success
                StripTone.WAIT -> LightGuide.warning
                StripTone.BAD -> LightGuide.problem
                StripTone.OFF, null -> LightGuide.muted
            }
            val inspectorKey: @Composable () -> Unit = {
                if (inspector != null) {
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
            }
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
                    if (!dense) inspectorKey()
                    if (wide) Text("LerNET", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (expertMode != null) {
                        WorkspaceModeSwitch(
                            expert, stringResource(R.string.expert_tab_vpn), stringResource(R.string.expert_tab_expert),
                            stringResource(R.string.mode_switch), { if (it) expertMode() else vpnMode() },
                            modifier = Modifier.widthIn(max = if (wide) 190.dp else 167.dp).fillMaxWidth()
                                .testTag(if (expert) "expert_mode_switch" else "home_mode_switch"),
                            minSegmentHeight = 42.dp,
                        )
                    } else if (!wide) {
                        Text("LerNET", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
                    }
                }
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
                        more != null -> more(dense && inspector != null)
                        dense && inspector != null -> inspectorKey()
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
        }
        HorizontalDivider(color = LightGuide.outlineMuted)
    }
}

/** Actual room for the page, including split windows and the open software keyboard. */
internal data class WorkspaceSpace(val short: Boolean = false, val typing: Boolean = false, val footer: Boolean = false)
internal val LocalWorkspaceSpace = compositionLocalOf { WorkspaceSpace() }

@Composable
internal fun WorkspaceFrame(
    secondary: Boolean,
    withSections: Boolean,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val hasIme = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(LightGuide.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()
    ) {
        val short = maxHeight < 460.dp || maxHeight < 345.dp * density.fontScale
        val typing = hasIme && short
        val focus = secondary && (typing || maxHeight < 242.dp)
        val joined = secondary && !focus && short && withSections && maxWidth >= 612.dp
        val top = secondary && !focus && (!short || joined || !withSections)
        val bottom = !focus && !joined && !typing
        CompositionLocalProvider(LocalWorkspaceSpace provides WorkspaceSpace(short, typing, bottom && withSections)) {
            Column(Modifier.fillMaxSize()) {
                // In landscape share the horizontal strip. The editor stays in the same slot
                // when the keyboard opens, the window resizes, or the two rails separate.
                if (joined) {
                    Row(
                        Modifier.fillMaxWidth().instrumentRail().statusBarsPadding()
                            .consumeWindowInsets(WindowInsets.navigationBars).testTag("workspace_joined"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.width((this@BoxWithConstraints.maxWidth * .49f).coerceIn(306.dp, 376.dp))) { header() }
                        Box(Modifier.weight(1f)) { footer() }
                    }
                } else if (top) {
                    header()
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .then(
                            when {
                                bottom && withSections -> Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                                secondary -> Modifier.navigationBarsPadding()
                                else -> Modifier
                            }
                        )
                        .then(
                            when {
                                top -> Modifier.consumeWindowInsets(WindowInsets.statusBars)
                                secondary -> Modifier.statusBarsPadding()
                                else -> Modifier
                            }
                        ),
                    content = content
                )
                if (bottom) footer()
            }
        }
    }
}
