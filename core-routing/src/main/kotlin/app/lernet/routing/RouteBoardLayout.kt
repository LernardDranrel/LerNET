package app.lernet.routing

data class BoardPart(val x: Float, val y: Float, val width: Float, val height: Float)

/** Automatic placement is independent of route evaluation and of the viewport. */
data class RouteBoardLayout(
    val input: BoardPart,
    val rules: Map<String, BoardPart>,
    val outputs: List<BoardPart>,
    val plate: BoardPart,
) {
    companion object {
        const val RULE_WIDTH = 218f
        const val CHILD_WIDTH = 168f
        const val INPUT_WIDTH = 182f
        const val INPUT_HEIGHT = 61f
        const val OUTPUT_WIDTH = 136f
        const val OUTPUT_HEIGHT = 59f
        fun ruleHeight(width: Float) = width * 408f / 760f

        fun arrange(nodes: List<RouteLayoutNode>, inputId: String?, outputCount: Int, compact: Boolean): RouteBoardLayout {
            val children = nodes.distinctBy(RouteLayoutNode::id).groupBy(RouteLayoutNode::parentId)
            val roots = children[inputId].orEmpty()
            val side = if (compact) 36f else 42f
            val gutter = if (compact) 63f else 64f
            val pairWidth = CHILD_WIDTH * 2 + 32f
            val widths = FloatArray(2) { column ->
                val count = if (compact) 1 else roots.filterIndexed { i, _ -> i % 2 == column }
                    .maxOfOrNull { children[it.id].orEmpty().size }?.coerceIn(1, 3) ?: 1
                if (count == 1) RULE_WIDTH else CHILD_WIDTH * count + 32f * (count - 1)
            }
            val starts = floatArrayOf(side, side + widths[0] + gutter)
            val nextY = floatArrayOf(143f, 137f)
            val rules = linkedMapOf<String, BoardPart>()
            fun place(node: RouteLayoutNode, laneX: Float, laneWidth: Float, y: Float, depth: Int, nudge: Float = 0f): Float {
                if (node.id in rules || node.id == inputId) return y
                val width = if (depth == 0) RULE_WIDTH else CHILD_WIDTH
                val height = ruleHeight(width)
                rules[node.id] = BoardPart(laneX + (laneWidth - width) / 2 + nudge, y, width, height)
                var bottom = y + height
                val descendants = children[node.id].orEmpty()
                if (descendants.isEmpty()) return bottom
                val openY = bottom + if (compact) 45f else 49f
                if (!compact && laneWidth >= pairWidth && descendants.size > 1) {
                    var row = openY
                    val across = ((laneWidth + 32f) / (CHILD_WIDTH + 32f)).toInt()
                    for (line in descendants.chunked(across)) {
                        bottom = line.mapIndexed { i, child ->
                            place(child, laneX + i * (CHILD_WIDTH + 32f), CHILD_WIDTH, row + (i % 2) * 17f, depth + 1)
                        }.max()
                        row = bottom + 49f
                    }
                } else {
                    var next = openY
                    descendants.forEachIndexed { index, child ->
                        val shift = if (laneWidth < CHILD_WIDTH + 24f) 0f else if (index % 2 == 0) -12f else 12f
                        bottom = place(child, laneX, laneWidth, next, depth + 1, shift)
                        next = bottom + 49f
                    }
                }
                return bottom
            }
            roots.forEachIndexed { index, node ->
                val column = index % 2
                val bottom = place(node, starts[column], widths[column], nextY[column], depth = 0)
                nextY[column] = bottom + if (compact) 58f else 57f
            }
            // A damaged draft may contain an orphaned cycle. Its parts stay visible for repair.
            nodes.filter { it.id != inputId }.forEach { node ->
                if (node.id !in rules) {
                    val column = if (nextY[0] <= nextY[1]) 0 else 1
                    nextY[column] = place(node, starts[column], widths[column], nextY[column], depth = 0) + 58f
                }
            }
            val secondLane = rules.values.any { it.x >= starts[1] } || roots.size > 1
            val width = if (secondLane) starts[1] + widths[1] + side else widths[0] + side * 2
            val firstOutputY = maxOf(nextY.max(), 143f) + 14f
            val outputColumns = ((width - 2 * side + 16f) / (OUTPUT_WIDTH + 16f)).toInt().coerceIn(1, 3)
            val outputs = List(outputCount) { index ->
                val row = index / outputColumns
                val count = minOf(outputColumns, outputCount - row * outputColumns)
                val available = width - 2 * side
                val x = if (count == 1) (width - OUTPUT_WIDTH) / 2 else {
                    side + index % outputColumns * ((available - OUTPUT_WIDTH) / (count - 1))
                }
                BoardPart(x, firstOutputY + row * (OUTPUT_HEIGHT + 35f), OUTPUT_WIDTH, OUTPUT_HEIGHT)
            }
            val finished = outputs.lastOrNull()?.let { it.y + it.height + 56f } ?: (nextY.max() + 30f)
            return RouteBoardLayout(BoardPart((width - INPUT_WIDTH) / 2 - 12f, 31f, INPUT_WIDTH, INPUT_HEIGHT),
                rules, outputs, BoardPart(3f, 3f, width - 6f, finished - 6f))
        }
    }
}
