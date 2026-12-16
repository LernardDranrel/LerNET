package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.desktop.DesktopWirePlan
import app.lernet.desktop.RouteCanvasTransform
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.BoardWirePorts
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PcbConnectionBreak
import app.lernet.ui.controls.PcbPartControls
import app.lernet.ui.controls.pcbEdgeInput

internal class BoardProjection(
    private val frame: BranchMapFrame,
    private val transform: RouteCanvasTransform,
) {
    private val wire = frame.wire
    private val geometry = frame.geometry
    private val density = frame.density
    private val plan = wire.plan
    private val inspection = wire.inspection
    private val selectedWire = wire.selectedWire
    private val adjusting = frame.adjusting
    private val cards = geometry.cards
    private val connected = wire.connected
    private val paths = frame.paths
    private val screenCards = if (plan == null) {
        emptyMap()
    } else {
        cards.mapValues { (_, box) ->
            Rect(transform.project(box.topLeft, density), box.size * (density * transform.zoom))
        }
    }
    private val screenWires = if (plan == null) {
        emptyMap()
    } else {
        connected.values.associateWith { edge ->
            paths.getValue(edge.ends).map { transform.project(it, density) }
        }
    }
    private fun project(rect: Rect) = Rect(transform.project(rect.topLeft, density), rect.size * (density * transform.zoom))

    @Composable
    fun wireInput(): Modifier = if (plan == null) {
        Modifier
    } else {
        Modifier.pcbEdgeInput(
            screenCards.values.toList(), screenWires, wire.chooseInput || wire.candidates != null, selectedWire, 42.dp, plan,
        ) { hits ->
            if (hits.size > 1) wire.candidates = hits else wire.inspecting = hits.singleOrNull()
        }
    }

    @Composable
    fun Controls(viewport: IntSize) {
        val active = frame.actionKey
        when {
            plan != null -> Connections(viewport, plan)
            adjusting != null && frame.dragging == null -> Mount(viewport, adjusting)
            adjusting == null && active != null && active == frame.selectedKey -> Selection(viewport, active)
        }
    }

    @Composable
    private fun Connections(viewport: IntSize, plan: DesktopWirePlan) {
        if (inspection != null && selectedWire != null) {
            screenWires[selectedWire]?.let { path ->
                PcbConnectionBreak(path, 42.dp, inspection.disconnect) {
                    KeyIcon(KeyGlyph.Close, description = "Отсоединить", tint = LightGuide.problem)
                }
            }
        } else {
            BoardWirePorts(
                screenCards, plan.key, plan.label, plan.inputs,
                viewport, wire::join
            )
        }
    }

    @Composable
    private fun Mount(viewport: IntSize, adjusting: String) {
        val box = cards.getValue(adjusting)
        PcbPartControls(
            project(box), viewport, 5, false,
            Modifier.testTag("pcb-position-keys"), cards.values.filter { it != box }.map(::project)
        ) {
            for (arrow in MountArrow.entries) {
                InstrumentIconKey(
                    { frame.nudge(adjusting, arrow.delta) },
                    Modifier.size(42.dp).testTag("pcb-position-" + arrow.name.lowercase()),
                    enabled = frame.step(adjusting, arrow.delta) != geometry.storedOffset(adjusting)
                ) {
                    KeyIcon(KeyGlyph.Next, Modifier.rotate(arrow.rotation), arrow.title)
                }
            }
            InstrumentIconKey({ frame.placement = null }, Modifier.size(42.dp).testTag("pcb-position-close")) {
                KeyIcon(KeyGlyph.Close, description = "Закрыть настройку положения")
            }
        }
    }

    @Composable
    private fun Selection(viewport: IntSize, active: String) {
        val selectionActions = frame.tools.selectionActions ?: return
        val onEditPart = frame.actions.onEditPart
        val wireTools = frame.wireTools
        val layoutEnabled = frame.layoutEnabled
        val branches = frame.branches
        cards[active]?.let { box ->
            val node = if (active == PolicyCanvasKeys.ROOT) null else branches.byId[PolicyCanvasKeys.nodeId(active)]
            val addPart = frame.actions.onAddPart(node)
            val close = { frame.menuOpen = false }
            PcbPartControls(
                project(box),
                viewport,
                1 + (if (onEditPart != null) 1 else 0) + (if (addPart != null) 1 else 0), frame.menuOpen,
                Modifier.testTag("branch-map-selection"), cards.values.filter { it != box }.map(::project)
            ) {
                if (onEditPart != null) {
                    InstrumentIconKey(
                        { onEditPart(node) },
                        Modifier.size(42.dp).testTag("branch-map-edit").semantics { contentDescription = "Редактировать" }
                    ) {
                        Text("✎")
                    }
                }
                if (addPart != null) {
                    InstrumentIconKey(addPart, Modifier.size(42.dp).testTag("branch-map-add")) {
                        KeyIcon(KeyGlyph.Add, description = "Добавить дочернее правило")
                    }
                }
                Box {
                    InstrumentIconKey({ frame.menuOpen = true }, Modifier.size(42.dp).testTag("branch-map-actions")) {
                        KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды платы")
                    }
                    InstrumentMenu(frame.menuOpen, close) {
                        if (layoutEnabled) {
                            InstrumentMenuItem(
                                { Text("Положение на плате · Ctrl + стрелки") },
                                {
                                    close()
                                    frame.placement = active
                                }, Modifier.testTag("pcb-position-open"),
                            )
                        }
                        if (wireTools != null && layoutEnabled) {
                            InstrumentMenuItem(
                                { Text("Соединить…") },
                                {
                                    close()
                                    frame.placement = null
                                    wire.wiring = DesktopWirePlan(wireTools.draft, wireTools.channels, node?.id)
                                }, Modifier.testTag("pcb-wire-mode"),
                            )
                        }
                        selectionActions(node, close)
                    }
                }
            }
        }
    }
}

private enum class MountArrow(val title: String, val rotation: Float, val delta: Offset) {
    LEFT("Сдвинуть влево", 180f, Offset(-8f, 0f)),
    UP("Сдвинуть вверх", -90f, Offset(0f, -8f)),
    DOWN("Сдвинуть вниз", 90f, Offset(0f, 8f)),
    RIGHT("Сдвинуть вправо", 0f, Offset(8f, 0f)),
}
