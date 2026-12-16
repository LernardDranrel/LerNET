package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.ui.controls.RoutePresentation

internal typealias BranchView = RoutePresentation

@Stable
internal class BranchNavigation(initial: BranchView) {
    var view by mutableStateOf(initial)
    var parentId by mutableStateOf<String?>(null)
    var selectedId by mutableStateOf<String?>(null)
    var revealId by mutableStateOf<String?>(null)

    fun level(id: String?, index: RuleBranchIndex) {
        parentId = id
        selectedId = index.children(id).firstOrNull()?.id ?: id
        revealId = null
    }

    fun reveal(parent: String?, child: String) {
        parentId = parent
        selectedId = child
        revealId = child
    }

    fun back(index: RuleBranchIndex): Boolean {
        val previous = parentId ?: return false
        reveal(index.parentId(previous), previous)
        return true
    }
}

private val navigationSaver = listSaver<BranchNavigation, Any?>(
    save = { listOf(it.view.name, it.parentId, it.selectedId, it.revealId) },
    restore = { values ->
        BranchNavigation(BranchView.restore(values[0] as? String)).apply {
            parentId = values[1] as String?
            selectedId = values[2] as String?
            revealId = values[3] as String?
        }
    },
)

@Composable
internal fun rememberBranchNavigation(
    owner: Any,
    initial: BranchView = BranchView.default,
    configure: BranchNavigation.() -> Unit = {},
): BranchNavigation = rememberSaveable(owner, saver = navigationSaver) { BranchNavigation(initial).apply(configure) }
