package app.lernet.ui.routes

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import app.lernet.ui.controls.ConditionDirectory

internal class SelectionFrame(
    val bounds: Rect,
    val viewport: IntSize,
    val nearby: Collection<Rect>,
    val placement: Map<PcbDirection, () -> Unit>,
)

internal class SelectedBranch(
    val title: String,
    val condition: String?,
    val directory: ConditionDirectory? = null,
)

internal class SelectionActions(
    val onOpenBranch: (() -> Unit)?,
    val onAdd: (() -> Unit)?,
    val onEdit: () -> Unit,
)

internal class SelectionMenus(
    val menuOpen: Boolean,
    val setMenuOpen: (Boolean) -> Unit,
    val positioning: Boolean,
    val setPositioning: (Boolean) -> Unit,
)
