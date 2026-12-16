package app.lernet.routing

import kotlin.math.abs
import kotlinx.serialization.Serializable

data class BoardPart(val x: Float, val y: Float, val width: Float, val height: Float)

data class RouteBoardLane(val rootId: String, val plate: BoardPart)

@Serializable
data class BoardShift(val x: Float, val y: Float) {
    /** Hold the other axis still, including for old free placements outside today's gutter. */
    fun step(dx: Float, dy: Float): BoardShift = BoardShift(
        (x + dx).coerceIn(minOf(x, -RouteBoardLayout.MOUNT_TRAVEL_X), maxOf(x, RouteBoardLayout.MOUNT_TRAVEL_X)),
        (y + dy).coerceIn(minOf(y, -RouteBoardLayout.UP_CLEARANCE), maxOf(y, RouteBoardLayout.MOUNT_TRAVEL_Y)),
    )

    companion object {
        val ZERO = BoardShift(0f, 0f)
    }
}

/** Automatic placement is independent of route evaluation and of the viewport. */
data class RouteBoardLayout(
    val input: BoardPart,
    val rules: Map<String, BoardPart>,
    val outputs: List<BoardPart>,
    val plate: BoardPart,
    val lanes: List<RouteBoardLane> = emptyList(),
    val ruleLanes: Map<String, String> = emptyMap(),
    val inputRailY: Float = 0f,
) {
    private val byRoot = lanes.associateBy(RouteBoardLane::rootId)

    fun laneFor(ruleId: String): RouteBoardLane? =
        ruleLanes[ruleId]?.let(byRoot::get)

    companion object {
        const val RULE_WIDTH = 218f
        const val CHILD_WIDTH = 168f
        const val INPUT_WIDTH = 182f
        const val INPUT_HEIGHT = 61f
        const val OUTPUT_WIDTH = 136f
        const val OUTPUT_HEIGHT = 59f
        fun ruleHeight(width: Float) = width * 408f / 760f

        const val MOUNT_TRAVEL_X = 9f
        const val MOUNT_TRAVEL_Y = 11f

        const val UP_CLEARANCE = 4f

        /**
         * Small adjustments use the existing copper gutters. Mounting a plate must not
         * push its neighbours around. Larger legacy or desktop offsets expand their lane.
         */
        fun withMounts(
            nodes: List<RouteLayoutNode>,
            inputId: String?,
            outputCount: Int,
            compact: Boolean,
            mounted: Map<String, BoardShift>,
            panelHeight: (String, Float) -> Float,
        ): RouteBoardLayout {
            val wide = mounted.filterValues { abs(it.x) > MOUNT_TRAVEL_X || abs(it.y) > MOUNT_TRAVEL_Y }
            val board = arrange(nodes, inputId, outputCount, compact, wide, panelHeight)
            if (wide.size == mounted.size) return board
            return board.copy(
                rules = board.rules.mapValues { (id, part) ->
                    val shift = mounted[id]?.takeIf { id !in wide } ?: return@mapValues part
                    part.copy(x = part.x + shift.x, y = part.y + shift.y.coerceAtLeast(-UP_CLEARANCE))
                }
            )
        }

        fun arrange(
            nodes: List<RouteLayoutNode>,
            inputId: String?,
            outputCount: Int,
            compact: Boolean,
            mounted: Map<String, BoardShift> = emptyMap(),
            panelHeight: (String, Float) -> Float = { _, width -> ruleHeight(width) },
        ): RouteBoardLayout {
            val ordered = nodes.distinctBy(RouteLayoutNode::id).filterNot { it.id == inputId }
            val ids = ordered.mapTo(hashSetOf(), RouteLayoutNode::id)
            val roots = ordered.groupBy { it.parentId?.takeIf(ids::contains) }
            val laneWidth = if (compact) 352f else 452f
            val gap = 23f
            val edge = 18f
            val head = 97f
            val input = BoardPart(edge + 1f, 16f, INPUT_WIDTH, INPUT_HEIGHT)
            val rail = 86f
            val rules = linkedMapOf<String, BoardPart>()
            val owners = linkedMapOf<String, String>()
            val lanes = mutableListOf<RouteBoardLane>()
            var nextLane = edge

            fun addLane(root: RouteLayoutNode) {
                if (root.id in rules) return
                val (local, top) = measureLane(root, roots, rules, head, laneWidth, mounted, panelHeight)
                val leftOverhang = minOf(0f, local.values.minOf(BoardPart::x) - 25f)
                val localRight = maxOf(laneWidth, local.values.maxOf { it.x + it.width } + 19f)
                val usedWidth = localRight - leftOverhang
                local.forEach { (id, part) ->
                    owners[id] = root.id
                    rules[id] = part.copy(x = nextLane + part.x - leftOverhang)
                }
                lanes += RouteBoardLane(root.id, BoardPart(nextLane, head, usedWidth, top - head - 6f))
                nextLane += usedWidth + gap
            }

            roots[null].orEmpty().forEach(::addLane)
            // Invalid or detached draft nodes remain addressable for repair.
            ordered.forEach(::addLane)
            val width = lanes.lastOrNull()?.plate?.let { it.x + it.width + edge } ?: laneWidth + edge * 2f
            val lastLane = lanes.maxOfOrNull { it.plate.y + it.plate.height } ?: input.y + input.height
            val outputY = lastLane + 42f
            val outputColumns = ((width - edge * 2f + 16f) / (OUTPUT_WIDTH + 16f)).toInt().coerceIn(1, 5)
            val outputs = List(outputCount) { index ->
                val column = index % outputColumns
                val row = index / outputColumns
                BoardPart(edge + column * (OUTPUT_WIDTH + 16f), outputY + row * (OUTPUT_HEIGHT + 22f), OUTPUT_WIDTH, OUTPUT_HEIGHT)
            }
            val bottom = outputs.lastOrNull()?.let { it.y + it.height + 22f } ?: lastLane + edge
            return RouteBoardLayout(input, rules, outputs, BoardPart(3f, 3f, width - 6f, bottom - 6f), lanes, owners, rail)
        }

        private fun measureLane(
            root: RouteLayoutNode,
            roots: Map<String?, List<RouteLayoutNode>>,
            rules: Map<String, BoardPart>,
            head: Float,
            laneWidth: Float,
            mounted: Map<String, BoardShift>,
            panelHeight: (String, Float) -> Float,
        ): Pair<Map<String, BoardPart>, Float> {
            val local = linkedMapOf<String, BoardPart>()
            val work = ArrayDeque<Pair<RouteLayoutNode, Int>>().apply { add(root to 0) }
            var automatic = head + 41f
            var top = head + 41f
            while (work.isNotEmpty()) {
                val (node, depth) = work.removeLast()
                if (node.id in rules || node.id in local) continue
                val indentation = (depth * 19f).coerceAtMost(laneWidth - 250f)
                val width = laneWidth - 44f - indentation
                val height = panelHeight(node.id, width)
                val shift = mounted[node.id] ?: BoardShift.ZERO
                val y = maxOf(top, automatic + shift.y)
                local[node.id] = BoardPart(25f + indentation + shift.x, y, width, height)
                top = y + height + 29f
                automatic += height + 29f
                roots[node.id].orEmpty().asReversed().forEach { work.add(it to depth + 1) }
            }
            return local to top
        }

        private data class LegacySlot(
            val node: RouteLayoutNode,
            val x: Float,
            val width: Float,
            val y: Float,
            val root: Boolean = false,
            val nudge: Float = 0f,
        )

        private fun legacyNudge(laneWidth: Float, index: Int) = when {
            laneWidth < CHILD_WIDTH + 24f -> 0f
            index % 2 == 0 -> -12f
            else -> 12f
        }

        /** An imported draft is drawn before validation. Keep its old layout without one JVM frame per generation. */
        private fun legacyPlacer(
            inputId: String?,
            compact: Boolean,
            children: Map<String?, List<RouteLayoutNode>>,
            rules: MutableMap<String, BoardPart>,
        ) = DeepRecursiveFunction<LegacySlot, Float> { slot ->
            val (node, laneX, laneWidth) = slot
            val y = slot.y
            if (node.id in rules || node.id == inputId) return@DeepRecursiveFunction y
            val width = if (slot.root) RULE_WIDTH else CHILD_WIDTH
            val height = ruleHeight(width)
            rules[node.id] = BoardPart(laneX + (laneWidth - width) / 2 + slot.nudge, y, width, height)
            var bottom = y + height
            val descendants = children[node.id].orEmpty()
            val openY = bottom + if (compact) 45f else 49f
            if (!compact && laneWidth >= CHILD_WIDTH * 2 + 32f && descendants.size > 1) {
                var row = openY
                val across = ((laneWidth + 32f) / (CHILD_WIDTH + 32f)).toInt()
                for (line in descendants.chunked(across)) {
                    bottom = line.mapIndexed { i, child ->
                        val childX = laneX + i * (CHILD_WIDTH + 32f)
                        callRecursive(LegacySlot(child, childX, CHILD_WIDTH, row + (i % 2) * 17f))
                    }.max()
                    row = bottom + 49f
                }
            } else {
                var next = openY
                descendants.forEachIndexed { index, child ->
                    bottom = callRecursive(LegacySlot(child, laneX, laneWidth, next, nudge = legacyNudge(laneWidth, index)))
                    next = bottom + 49f
                }
            }
            bottom
        }

        private fun legacyWidths(
            compact: Boolean,
            roots: List<RouteLayoutNode>,
            children: Map<String?, List<RouteLayoutNode>>,
        ) = FloatArray(2) { column ->
            val count = if (compact) {
                1
            } else {
                roots.filterIndexed { i, _ -> i % 2 == column }
                    .maxOfOrNull { children[it.id].orEmpty().size }?.coerceIn(1, 3) ?: 1
            }
            if (count == 1) RULE_WIDTH else CHILD_WIDTH * count + 32f * (count - 1)
        }

        /** Android stored absolute coordinates before 1.3.2. Recover the shift against that layout. */
        fun legacyPlacement(nodes: List<RouteLayoutNode>, inputId: String?, outputCount: Int, compact: Boolean): RouteBoardLayout {
            val children = nodes.distinctBy(RouteLayoutNode::id).groupBy(RouteLayoutNode::parentId)
            val roots = children[inputId].orEmpty()
            val side = if (compact) 36f else 42f
            val gutter = if (compact) 63f else 64f
            val widths = legacyWidths(compact, roots, children)
            val starts = floatArrayOf(side, side + widths[0] + gutter)
            val nextY = floatArrayOf(143f, 137f)
            val rules = linkedMapOf<String, BoardPart>()
            val place = legacyPlacer(inputId, compact, children, rules)
            roots.forEachIndexed { index, node ->
                val column = index % 2
                val bottom = place(LegacySlot(node, starts[column], widths[column], nextY[column], root = true))
                nextY[column] = bottom + if (compact) 58f else 57f
            }
            // A damaged draft may contain an orphaned cycle. Its parts stay visible for repair.
            nodes.filter { it.id != inputId }.forEach { node ->
                if (node.id !in rules) {
                    val column = if (nextY[0] <= nextY[1]) 0 else 1
                    nextY[column] = place(LegacySlot(node, starts[column], widths[column], nextY[column], root = true)) + 58f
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
                val x = if (count == 1) {
                    (width - OUTPUT_WIDTH) / 2
                } else {
                    side + index % outputColumns * ((available - OUTPUT_WIDTH) / (count - 1))
                }
                BoardPart(x, firstOutputY + row * (OUTPUT_HEIGHT + 35f), OUTPUT_WIDTH, OUTPUT_HEIGHT)
            }
            val finished = outputs.lastOrNull()?.let { it.y + it.height + 56f } ?: (nextY.max() + 30f)
            return RouteBoardLayout(
                BoardPart((width - INPUT_WIDTH) / 2 - 12f, 31f, INPUT_WIDTH, INPUT_HEIGHT),
                rules, outputs, BoardPart(3f, 3f, width - 6f, finished - 6f)
            )
        }
    }
}
