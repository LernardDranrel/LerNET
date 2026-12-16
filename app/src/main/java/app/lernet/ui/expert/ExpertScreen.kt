package app.lernet.ui.expert

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.text.TrafficUnits
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.controls.ExpertFrameSpec
import app.lernet.ui.controls.ExpertFramedBox
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.nav.LocalOpenInspector
import app.lernet.ui.nav.WorkspaceToolbar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpertScreen(
    state: ExpertUiState,
    snackbar: SnackbarHostState,
    navigation: ExpertNavigation,
    session: ExpertSessionActions,
    edits: ExpertWorkspaceEdits = ExpertWorkspaceEdits(),
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
) {
    var localSection by rememberSaveable { mutableStateOf(ExpertSection.OVERVIEW) }
    val section = navigation.selectedSection ?: localSection
    fun selectSection(value: ExpertSection) {
        if (navigation.onSectionChange != null) navigation.onSectionChange(value) else localSection = value
    }
    val details = rememberExpertDetails(state, formMemory)
    val sectionStates = key(state.selectedTemplateId) { rememberSaveableStateHolder() }
    val reduced = rememberReduceMotion()
    // «Защита и DNS» opens from ⋮ and is not in the bottom menu: Back returns to the pult.
    BackHandler(enabled = section == ExpertSection.SAFETY) { selectSection(ExpertSection.OVERVIEW) }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = { ExpertToolbar(state, navigation, session, ::selectSection) },
        snackbarHost = { InstrumentMessages(snackbar) },
        bottomBar = { ExpertBottomMenu(section, ::selectSection) },
    ) { padding ->
        val runtime = state.runtime
        val bundle = state.inventory
        if (runtime == null || bundle == null) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.storageError == null) CircularProgressIndicator()
                Text(state.storageError ?: stringResource(R.string.expert_loading))
            }
        } else {
            val pages = ExpertPages(state, session, edits, formMemory, details, ::selectSection, navigation.onOpenDrawer)
            val content: @Composable (ExpertSection) -> Unit = { pages.Page(it, sectionStates, reduced) }
            ExpertFramedBox(
                ExpertFrameSpec.Phone,
                Modifier.padding(padding).fillMaxSize(),
                lit = if (runtime.phase == ExpertSessionPhase.RUNNING) 1f else 0.35f,
                animateIn = navigation.frameAnimateIn && !reduced,
            ) {
                Column(Modifier.fillMaxSize()) {
                    if (reduced) {
                        sectionStates.SaveableStateProvider(section) { content(section) }
                    } else {
                        AnimatedContent(section, label = "expert-section") {
                            sectionStates.SaveableStateProvider(it) { content(it) }
                        }
                    }
                }
            }
            pages.Editors()
        }
    }
}

@Composable
private fun ExpertToolbar(
    state: ExpertUiState,
    navigation: ExpertNavigation,
    session: ExpertSessionActions,
    selectSection: (ExpertSection) -> Unit,
) {
    var archiveMenu by remember { mutableStateOf(false) }
    WorkspaceToolbar(
        true, navigation.onOpenDrawer, navigation.onOpenDiag, navigation.onSettings, navigation.onVpn, {},
    ) { compactInspector ->
        val inspector = LocalOpenInspector.current
        Box {
            InstrumentIconKey(onClick = { archiveMenu = true }, Modifier.size(44.dp).testTag("expert_more")) {
                Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.expert_more))
            }
            InstrumentMenu(archiveMenu, onDismissRequest = { archiveMenu = false }) {
                if (compactInspector && inspector != null) {
                    InstrumentMenuItem(
                        text = { Text("Сведения о сеансе") },
                        onClick = {
                            archiveMenu = false
                            inspector()
                        },
                    )
                }
                InstrumentMenuItem(
                    text = { Text(stringResource(R.string.cd_diag)) },
                    onClick = {
                        archiveMenu = false
                        navigation.onOpenDiag()
                    },
                    modifier = Modifier.testTag("expert_diag"),
                )
                InstrumentMenuItem(
                    text = { Text(stringResource(R.string.expert_section_safety)) },
                    onClick = {
                        archiveMenu = false
                        selectSection(ExpertSection.SAFETY)
                    },
                    modifier = Modifier.testTag("expert_menu_safety"),
                )
                InstrumentMenuItem(
                    text = { Text(stringResource(R.string.expert_menu_network)) },
                    onClick = {
                        archiveMenu = false
                        navigation.onNetwork()
                    },
                    modifier = Modifier.testTag("expert_menu_network"),
                )
                HorizontalDivider()
                InstrumentMenuItem(
                    text = { Text(stringResource(R.string.expert_import)) },
                    enabled = state.inventory != null && state.storageError == null,
                    modifier = Modifier.testTag("expert_menu_import"),
                    onClick = {
                        archiveMenu = false
                        session.onImport()
                    },
                )
                InstrumentMenuItem(
                    text = { Text(stringResource(R.string.expert_export)) },
                    enabled = state.inventory != null && state.storageError == null && state.runtime != null,
                    modifier = Modifier.testTag("expert_menu_export"),
                    onClick = {
                        archiveMenu = false
                        session.onExport()
                    },
                )
            }
        }
    }
}

/** A list row that opens a page or editor: title, one-line hint, chevron. 56 dp, the whole row is the target. */
@Composable
internal fun ExpertLinkRow(title: String, hint: String, enabled: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun humanBytes(bytes: Long): String = TrafficUnits.bytes(bytes)
