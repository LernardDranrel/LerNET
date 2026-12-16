package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import app.lernet.R
import app.lernet.ui.controls.BoardWirePorts

/** Source is the selected rule. Tap two pads or draw a lead from the source to a destination. */
@Composable
internal fun PcbWirePorts(
    cards: Map<String, Rect>,
    plan: PcbWirePlan,
    viewport: IntSize,
    onJoin: (CanvasLink) -> Unit,
) {
    val resources = LocalResources.current
    val inputs = remember(plan, resources) { plan.targets.mapValues { resources.getString(R.string.wire_in, it.value) } }
    BoardWirePorts(cards, plan.source, stringResource(R.string.wire_out, plan.title), inputs, viewport) { target ->
        onJoin(CanvasLink(plan.source, target))
    }
}
