package app.lernet.ui.routes

/** Automatic coordinates are disposable. Pins and detached branches survive hiding a card. */
internal fun RouteEditorUiState.place(intent: RouteEditorIntent.Canvas): RouteEditorUiState = when (intent) {
    is RouteEditorIntent.PinNode -> pin(intent.key, intent.point)
    is RouteEditorIntent.ClearPins -> clearPins(intent)
    is RouteEditorIntent.SetLayout -> withAutomaticLayout(intent.layout)
    is RouteEditorIntent.SelectCanvas -> copy(canvasSelection = intent.id, selectedEdge = null)
    is RouteEditorIntent.SetOrphansOpen -> copy(orphansOpen = intent.open)
}

private fun RouteEditorUiState.pin(key: String, point: CanvasPoint): RouteEditorUiState {
    val exists = key == CanvasIds.ROOT ||
        nodes.any { CanvasIds.rule(it.id) == key } ||
        CanvasGraph.pipeNames(nodes, extraPipes).any { CanvasIds.pipe(it) == key }
    if (!exists || routesLocked || saving || !point.isValid()) return this
    return copy(layout = layout + (CanvasIds.pin(key) to point), saved = false)
}

private fun RouteEditorUiState.clearPins(intent: RouteEditorIntent.ClearPins): RouteEditorUiState {
    if (routesLocked || saving || ownerId != intent.owner || RoutePins(layout).stored != intent.pins) return this
    return copy(layout = layout - intent.pins.keys, saved = false)
}

private fun RouteEditorUiState.withAutomaticLayout(positions: Map<String, CanvasPoint>): RouteEditorUiState {
    val validIds = buildSet {
        add(CanvasIds.AXIS)
        add(CanvasIds.ROOT)
        add(CanvasIds.SYSTEM)
        nodes.forEach { add(CanvasIds.rule(it.id)) }
        CanvasGraph.pipeNames(nodes, extraPipes).forEach { add(CanvasIds.pipe(it)) }
    }
    val savedPipes = layout.filterKeys { id -> CanvasIds.isPipe(id) && CanvasIds.pipeKey(id) in extraPipes }
    val parked = layout.filterKeys { CanvasIds.isRule(it) && it in validIds && it !in positions }
    val pins = RoutePins(layout).stored.filterKeys { it.removePrefix(CanvasIds.pin("")) in validIds }
    return copy(layout = parked + savedPipes + positions.filterKeys { it in validIds } + pins)
}

internal fun Map<String, CanvasPoint>.withoutRules(ids: Set<String>): Map<String, CanvasPoint> =
    if (ids.isEmpty()) {
        this
    } else {
        filterKeys { key ->
            val raw = key.removePrefix("pin:")
            !CanvasIds.isRule(raw) || CanvasIds.ruleKey(raw) !in ids
        }
    }
