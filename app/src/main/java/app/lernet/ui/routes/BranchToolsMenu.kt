package app.lernet.ui.routes

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

@Composable
internal fun BranchWorkspaceSession.ToolsMenu(toList: Boolean, tools: BranchTools) {
    val close = { menus.sessionTools = false }
    Box {
        InstrumentIconKey({ menus.sessionTools = true }, Modifier.testTag("branch-workspace-menu")) {
            KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды схемы")
        }
        InstrumentMenu(menus.sessionTools, close) {
            tools.history {
                close()
                pick.clear()
            }
            InstrumentMenuItem(
                { Text(stringResource(R.string.expert_branch_search)) },
                {
                    close()
                    menus.search = true
                }, Modifier.testTag("branch-search")
            )
            InstrumentMenuItem({ Text("Тест пути") }, {
                close()
                menus.probing = true
            }, Modifier.testTag("pcb-probe-open"))
            tools.onTransfer?.let { transfer ->
                InstrumentMenuItem({ Text("Перенос схемы") }, {
                    close()
                    transfer()
                }, Modifier.testTag("branch-transfer"))
            }
            InstrumentMenuItem({ Text(stringResource(R.string.expert_branch_path_title)) }, {
                close()
                menus.path = true
            }, Modifier.testTag("branch-path"))
            if (toList) {
                InstrumentMenuItem({ Text("Масштаб и положение") }, {
                    close()
                    menus.cameraMenu = true
                })
            }
            InstrumentMenuItem({ Text(stringResource(R.string.branch_map_edit_default)) }, {
                close()
                actions.onEdit(null)
            })
            InstrumentMenuItem({ Text(stringResource(R.string.canvas_help)) }, {
                close()
                tools.onHelp()
            })
            if (parent != null && tools.onLeave != null) {
                InstrumentMenuItem({ Text(stringResource(R.string.routes_close_editor)) }, {
                    close()
                    tools.onLeave()
                })
            }
        }
    }
}
