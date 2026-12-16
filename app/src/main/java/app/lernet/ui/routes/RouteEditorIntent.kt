package app.lernet.ui.routes

import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteStep

sealed class RouteEditorIntent {
    sealed class Document : RouteEditorIntent()
    sealed class Tree : RouteEditorIntent()
    sealed class Wire : RouteEditorIntent()
    sealed class Canvas : RouteEditorIntent()
    sealed class Sheet : RouteEditorIntent()

    data class AddChild(val parentId: String?, val elseRule: Boolean = false) : Tree()

    data class RequestDelete(val id: String) : Tree()

    class Answer internal constructor(val question: RouteQuestion, val choice: RouteAnswer) : RouteEditorIntent()

    data class Toggle(val id: String) : Tree()

    data class Move(val id: String, val delta: Int) : Tree()

    data class Update(val node: RuleNodeRecord) : Tree()

    data class Duplicate(val id: String) : Tree()

    data class Edit(val id: String) : Sheet()

    data object CloseEditor : Sheet()
    data object CancelEditor : Sheet()

    /** Validate the fields before closing the sheet. */
    data object DoneEditor : Sheet()

    data class History(val step: RouteStep) : RouteEditorIntent()

    data object Save : Document()
    data class SaveAndOpen(val owner: String) : Document()

    data object RepairElse : Tree()

    data class Reparent(val id: String, val parentId: String?) : Tree()

    data class PinNode(val key: String, val point: CanvasPoint) : Canvas()
    data class ClearPins(val owner: String?, val pins: Map<String, CanvasPoint>) : Canvas()
    data class SetLayout(val layout: Map<String, CanvasPoint>) : Canvas()

    data class Join(val link: CanvasLink) : Wire()
    data class AddPipe(val name: String) : Wire()

    data class RemovePipe(val name: String) : Wire()

    data class ReorderSiblings(val parentId: String?, val orderedIds: List<String>) : Tree()

    data class SelectCanvas(val id: String?) : Canvas()

    data class SelectEdge(val edge: SchemaEdge?) : Wire()

    data class RequestBreakEdge(val edge: SchemaEdge, val requireSelection: Boolean = false) : Wire()

    data object OpenOwnerGroup : Document()
    data object RetryOpen : Document()

    data class Detach(val id: String) : Wire()

    data class SetOrphansOpen(val open: Boolean) : Canvas()

    data class PlaceOrphan(val id: String, val parentId: String?, val displaced: String? = null) : Tree()

    data class RequestOutcome(val id: String, val choice: OutcomeChoice) : Wire()
}

enum class OutcomeChoice {
    AUTO,
    NAMED,
    FORK,
    DIRECT,
    BLOCK,
}

data class PendingOutcome(val nodeId: String, val choice: OutcomeChoice, val children: Int, val channel: String)

sealed class RouteEditorEvent {
    data object Leave : RouteEditorEvent()

    data class OpenOwner(val owner: String) : RouteEditorEvent()
}
