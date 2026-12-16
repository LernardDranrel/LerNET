package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.RoutePresentation
import app.lernet.ui.controls.rememberDialogDecision

@Composable
internal fun BranchFrame.Toolbar(
    effectiveView: RoutePresentation,
    graphProblem: String?,
    narrow: Boolean,
    alignBoard: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (searchOpen) {
            InstrumentIconKey(::closeSearch, Modifier.testTag("branch-search-close")) {
                KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), description = "Закрыть поиск правил")
            }
            val shownQuery = query
            val decision = rememberDialogDecision(branches to shownQuery)
            MapSearch(branches, Modifier.weight(1f), shownQuery, { query = it }) { node ->
                if (searchOpen && query == shownQuery && decision.close()) {
                    closeSearch()
                    go(branches.path(node.id).dropLast(1).lastOrNull()?.id, node.id)
                    savedView = RoutePresentation.MAP.name
                    openInspector()
                }
            }
        } else {
            MapBreadcrumbs(branches.path(actualFocus), { changeFocus(it) }, Modifier.weight(1f))
            val next = if (effectiveView == RoutePresentation.MAP) RoutePresentation.LIST else RoutePresentation.MAP
            MapButton(
                next.title,
                { savedView = next.name }, enabled = graphProblem == null, modifier = Modifier.testTag(next.tag)
            )
            Commands(effectiveView, graphProblem, narrow, alignBoard)
            chrome.scopePicker()
        }
    }
}

@Composable
private fun BranchFrame.Commands(
    effectiveView: RoutePresentation,
    graphProblem: String?,
    narrow: Boolean,
    alignBoard: () -> Unit,
) {
    Box {
        InstrumentIconKey({ mapMenu = true }, Modifier.testTag("branch-workspace-menu")) {
            KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды схемы")
        }
        InstrumentMenu(mapMenu, { mapMenu = false }) {
            InstrumentMenuItem(
                { Text("Найти правило") },
                {
                    mapMenu = false
                    searchOpen = true
                }, Modifier.testTag("branch-search")
            )
            if (graphProblem == null) {
                InstrumentMenuItem(
                    { Text("Тест пути") },
                    {
                        mapMenu = false
                        probing = true
                    }, Modifier.testTag("pcb-probe-open")
                )
            }
            val parent = branches.byId[actualFocus]
            InstrumentMenuItem(
                { Text("Добавить правило") }, {
                    mapMenu = false
                    commands.add(parent)
                },
                enabled = commands.canAdd(parent)
            )
            if (effectiveView == RoutePresentation.MAP) {
                CameraItems()
            } else {
                InstrumentMenuItem(
                    text = { Text("Выровнять схему") },
                    enabled = tree.positions.isNotEmpty() && layoutEnabled,
                    onClick = {
                        mapMenu = false
                        alignBoard()
                    }
                )
            }
            if (narrow && inspectorHost == null) {
                InstrumentMenuItem(
                    { Text("Свойства") },
                    {
                        mapMenu = false
                        openInspector()
                    }
                )
            }
            chrome.menuItems { mapMenu = false }
        }
    }
}

@Composable
private fun BranchFrame.CameraItems() {
    InstrumentMenuItem({ Text("Масштаб и положение") }, {
        mapMenu = false
        cameraMenu = true
    })
    if (actualFocus != null) {
        InstrumentMenuItem(
            { Text("Вся схема") },
            {
                mapMenu = false
                changeFocus(null)
            }
        )
    }
    val expandable = branches.visible(actualFocus, expandableIds.toSet())
        .mapNotNull { it.id.takeIf(branches.children::containsKey) }
    if (expandable.isNotEmpty()) {
        val opened = !collapsedOrigin && expandedIds.containsAll(expandable)
        InstrumentMenuItem({ Text(if (opened) "Свернуть всё" else "Раскрыть всё") }, {
            mapMenu = false
            expandedIds = if (opened) emptyList() else expandable
            collapsedOrigin = false
            if (opened) selection.onSelect(branches.byId[actualFocus])
            cameraRequest++
        })
    }
}
