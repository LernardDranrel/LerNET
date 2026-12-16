@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.DesktopPaneWidths
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey

@Composable
internal fun ColumnScope.Pages(
    frame: ExpertDesktopFrame,
    panes: DesktopPaneWidths,
    pageStates: SaveableStateHolder,
) {
    with(frame) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = panes.contentPadding, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (page != ExpertPage.ROUTES && page != ExpertPage.APP_SETTINGS && state.workspaceReady) {
                    Text(page.title, color = ExpertColors.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                }
                if (needsDraftBar) DraftActions(state, validation, onIntent) { confirmation = it }
                Notices()
                if (!state.workspaceReady && page != ExpertPage.PROTECTION) {
                    Waiting(Modifier.weight(1f).fillMaxWidth())
                } else {
                    pageStates.SaveableStateProvider("${state.selectedTemplateId}/${page.name}") {
                        Page(Modifier.weight(1f))
                    }
                }
            }
            if (panes.canDockLibrary || !libraryOpen) {
                Box(Modifier.align(Alignment.BottomCenter)) { chrome.notices(!panes.dockLibrary) }
            }
        }
    }
}

@Composable
private fun ExpertDesktopFrame.Notices() {
    if (state.workspaceReady) {
        (state.error ?: state.historyClearIssue)?.let { ExpertMessage("Операция не завершена", it, error = true) }
    }
    state.notice?.let { ExpertMessage("Состояние сети", it) }
    if (state.busy) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text("Ждём ответа ядра…", color = ExpertColors.muted)
        }
    }
}

@Composable
private fun ExpertDesktopFrame.Waiting(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        ExpertScrollableColumn(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            spacing = 12,
        ) {
            if (state.workspaceError == null) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                Text("Читаем настройки и конфиги…", color = ExpertColors.muted)
            } else {
                ExpertMessage("Рабочая область не загрузилась", state.workspaceError, error = true)
                InstrumentKey(onClick = { onIntent(ExpertIntent.Refresh) }) { Text("Повторить") }
                InstrumentAuxKey(
                    onClick = { openPage(ExpertPage.PROTECTION) },
                    modifier = Modifier.testTag("guard_without_workspace")
                ) { Text("Проверить защиту Windows") }
            }
        }
    }
}

@Composable
private fun ExpertDesktopFrame.Page(modifier: Modifier) {
    when (page) {
        ExpertPage.OVERVIEW -> ExpertLiveOverview(
            state, onIntent, modifier, { confirmation = it }, openPage = openPage,
            editRule = { id ->
                requestedDeviceRule = id
                openPage(ExpertPage.ROUTES)
            },
        )
        ExpertPage.ROUTES -> Column(
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                InstrumentAuxKey(
                    { openPage(ExpertPage.PREVIEW) },
                    Modifier.testTag("expert_route_preview")
                ) { Text("Проверка пути") }
            }
            ExpertRoutes(
                state, onIntent, Modifier.weight(1f),
                requestedDeviceRule = requestedDeviceRule, onRuleOpened = { requestedDeviceRule = null }
            )
        }
        ExpertPage.PREVIEW -> ExpertRoutePreview(
            state, modifier, onIntent, {
                openPage(ExpertPage.ROUTES)
            }, recordedFlow = recordedFlow,
            showRecordedPath = recordedPathOnly, requestToken = previewRequest,
        )
        ExpertPage.EXITS -> ExpertExits(
            state, onIntent, modifier, library,
            ExitNavigation(
                inspectObject = inspectObject,
                onInspected = { inspectObject = null },
                openRoutes = { openPage(ExpertPage.ROUTES) },
                onSimulate = ::inspectConnection,
            )
        )
        ExpertPage.EVENTS -> ExpertEvents(
            state, modifier,
            openPreview = { inspectConnection(null, false) },
            simulate = { inspectConnection(it, false) },
            showPath = { inspectConnection(it, true) },
        )
        ExpertPage.PROTECTION -> ExpertProtectionPage(state, onIntent, modifier) {
            confirmation = it
        }
        ExpertPage.APP_SETTINGS -> chrome.appSettings?.invoke(modifier.fillMaxWidth())
    }
}
