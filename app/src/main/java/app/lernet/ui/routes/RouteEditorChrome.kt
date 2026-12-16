package app.lernet.ui.routes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.R
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteHistoryKeys
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.nav.LocalWorkspaceSpace
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton
import app.lernet.ui.theme.lernetPrimaryAction

@Composable
internal fun RouteEditorSession.Header(
    branch: String?,
    up: (() -> Unit)?,
    requestBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val space = LocalWorkspaceSpace.current
    RouteTopBar(
        heading, if (directory.primary.isNotEmpty()) ({ overlays.picker = true }) else null,
        onBack = up ?: requestBack, backEnabled = !state.saving, branch = branch
    ) {
        if (space.short && needsSave) RouteSaveKey(state.saving, { save() }, Modifier.heightIn(min = 44.dp))
        actions()
    }
}

@Composable
internal fun RouteEditorSession.Footer() {
    val space = LocalWorkspaceSpace.current
    if ((needsSave || state.steps.available) && !space.short) {
        val gap = if (space.footer) 6.dp else rememberThumbZoneBottomPadding()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = LerNetDimens.screenPadding)
                .padding(top = 6.dp, bottom = gap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.steps.available) RouteHistoryKeys(state.steps, !blocked, change = ::change)
            if (needsSave) {
                RouteSaveKey(state.saving, { save() }, Modifier.weight(1f).lernetPrimaryAction())
            } else {
                Text(
                    stringResource(R.string.routes_history_saved), Modifier.weight(1f), color = LightGuide.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun RouteSaveKey(saving: Boolean, save: () -> Unit, modifier: Modifier) {
    val saveLabel = stringResource(if (saving) R.string.saving else R.string.save)
    InstrumentCommand(
        onClick = save, enabled = !saving,
        modifier = modifier.testTag("routes_save").semantics { contentDescription = saveLabel },
    ) {
        Text(saveLabel)
    }
}

@Composable
internal fun RoutesLockedCard(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val groupName = state.routingOwnerGroupName.orEmpty()
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
    ) {
        if (state.routingOwnerGroupId == null && state.fieldErrors.isNotEmpty()) {
            Text(state.fieldErrors.first(), color = MaterialTheme.colorScheme.error)
            InstrumentCommand(
                onClick = { onIntent(RouteEditorIntent.RetryOpen) },
                modifier = Modifier.fillMaxWidth().lernetButton()
            ) { Text(stringResource(R.string.retry)) }
            return@Column
        }
        Text(stringResource(R.string.routes_locked_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.routes_owned_by_group, groupName))
        InstrumentCommand(
            onClick = { onIntent(RouteEditorIntent.OpenOwnerGroup) },
            modifier = Modifier.fillMaxWidth().lernetButton(),
        ) {
            Text(stringResource(R.string.routes_open_group))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteTopBar(
    title: String,
    pick: (() -> Unit)?,
    onBack: () -> Unit,
    backEnabled: Boolean,
    branch: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    InstrumentPageBar(
        title = {
            Column(
                Modifier.heightIn(min = 44.dp)
                    .then(
                        if (pick != null) {
                            Modifier.clickable(
                                enabled = backEnabled,
                                onClickLabel = stringResource(R.string.routes_owner_pick), onClick = pick
                            )
                        } else {
                            Modifier
                        }
                    )
                    .testTag("routes_owner"),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    if (branch == null) stringResource(R.string.routes_owner_label) else title,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val name = branch ?: title.ifBlank { stringResource(R.string.routes_title) }
                    BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                        val density = LocalDensity.current
                        val measure = rememberTextMeasurer()
                        val base = MaterialTheme.typography.titleMedium
                        val size = remember(name, density, maxWidth, base) {
                            val limit = with(density) { maxWidth.roundToPx() }
                            listOf(20, 18, 16).firstOrNull {
                                measure.measure(name, style = base.copy(fontSize = it.sp), softWrap = false, maxLines = 1)
                                    .size.width <= limit
                            } ?: 14
                        }
                        Text(
                            name, style = base.copy(fontSize = size.sp, lineHeight = (size + 4).sp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (pick != null) {
                        Text(
                            " ▾", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        navigationIcon = {
            InstrumentIconKey(
                onClick = onBack, enabled = backEnabled,
                modifier = if (branch == null) Modifier else Modifier.testTag("branch-list-back")
            ) {
                Icon(
                    LerNetSymbols.arrowBack(),
                    contentDescription = stringResource(if (branch == null) R.string.back else R.string.expert_branch_parent)
                )
            }
        },
        actions = actions,
        minimumTitleWidth = 104.dp,
    )
}
