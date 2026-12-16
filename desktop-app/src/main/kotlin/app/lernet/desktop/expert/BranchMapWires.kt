package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.lernet.desktop.DesktopWireChange
import app.lernet.desktop.DesktopWirePlan
import app.lernet.desktop.ExistingWire
import app.lernet.desktop.ExistingWirePicker
import app.lernet.desktop.InspectedWire
import app.lernet.desktop.WireInputPicker

internal typealias BoardPaths = Map<Pair<String, String>, List<Offset>>

@Composable
internal fun rememberBoardWires(
    model: BranchMapModel,
    view: BranchMapView,
    tools: BranchMapTools,
    selectedKey: String,
    paths: BoardPaths,
): BranchMapWires {
    val tree = model.tree
    val focusId = view.focusId
    val wireTools = tools.wireTools
    val wiring = remember(tree.scope, focusId, selectedKey, wireTools?.draft, wireTools?.channels, tools.layoutEnabled) {
        mutableStateOf<DesktopWirePlan?>(null)
    }
    val plan = wiring.value
    val currentPlan = rememberUpdatedState(plan)
    val reviewWire = rememberUpdatedState(wireTools?.review)
    val connected = remember(plan, paths.keys) { plan?.existing?.filterKeys { it in paths }.orEmpty() }
    return BranchMapWires(
        wiring, currentPlan, reviewWire, connected,
        chooseInput = remember(plan) { mutableStateOf(plan?.choices?.isEmpty() == true) },
        candidates = remember(plan, connected) { mutableStateOf<List<ExistingWire>?>(null) },
        inspecting = remember(plan, connected) { mutableStateOf<ExistingWire?>(null) },
    )
}

internal class BranchMapWires(
    mode: MutableState<DesktopWirePlan?>,
    latest: State<DesktopWirePlan?>,
    review: State<((DesktopWireChange) -> Unit)?>,
    val connected: Map<Pair<String, String>, ExistingWire>,
    chooseInput: MutableState<Boolean>,
    candidates: MutableState<List<ExistingWire>?>,
    inspecting: MutableState<ExistingWire?>,
) {
    var wiring by mode
    var chooseInput by chooseInput
    var candidates by candidates
    var inspecting by inspecting
    private val currentPlan by latest
    private val reviewWire by review
    val plan = wiring
    val selectedWire = this.inspecting
    val inspection = if (plan == null || selectedWire == null) {
        null
    } else {
        InspectedWire(
            selectedWire,
            clear = { if (this.inspecting === selectedWire) this.inspecting = null },
            disconnect = {
                if (this.inspecting === selectedWire && currentPlan === plan && wiring === plan) {
                    plan.disconnect(selectedWire)?.let { reviewWire?.invoke(it) }
                }
            },
        )
    }

    fun join(key: String) {
        val change = plan?.request(key) ?: return
        if (wiring === plan && currentPlan === plan) reviewWire?.invoke(change)
    }

    @Composable
    fun Dialogs(onWiring: (Boolean, InspectedWire?) -> Unit) {
        if (plan != null) {
            DisposableEffect(plan, selectedWire) {
                onWiring(true, inspection)
                onDispose { onWiring(false, null) }
            }
        }
        if (chooseInput && plan != null) {
            WireInputPicker(
                plan, { join(it) },
                if (connected.isEmpty()) {
                    null
                } else {
                    (
                        {
                            chooseInput = false
                            candidates = connected.values.toList()
                        }
                        )
                }
            ) {
                chooseInput = false
                if (plan.choices.isEmpty()) wiring = null
            }
        }
        candidates?.let { options ->
            ExistingWirePicker(options, { wire ->
                if (candidates === options && currentPlan === plan) {
                    candidates = null
                    inspecting = wire
                }
            }, { if (candidates === options) candidates = null })
        }
    }
}
