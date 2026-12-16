package app.lernet.routing

object RouteTree {
    /** Parent id for nodes that are not in the compiled tree. */
    const val ORPHAN = "orphan"
    const val MAX_DEPTH = 64

    /** A deliberately detached branch is valid. Losing its parent reference or a cycle is not. */
    fun <T> hierarchyError(nodes: List<T>, idOf: (T) -> String, parentOf: (T) -> String?): FieldError? {
        val parents = HashMap<String, String?>()
        for (node in nodes) {
            val id = idOf(node)
            if (id.isBlank() || id == ORPHAN || id in parents) {
                return FieldError(
                    id, "id", "Пустой, служебный или повторный идентификатор правила"
                )
            }
            parents[id] = parentOf(node)
        }
        return checkAncestry(parents)
    }

    private fun checkAncestry(parents: Map<String, String?>): FieldError? {
        val depths = HashMap<String, Int>()
        for (start in parents.keys) {
            if (start in depths) continue
            val chain = linkedSetOf<String>()
            var cursor: String? = start
            while (cursor != null && cursor != ORPHAN && cursor !in depths) {
                if (!chain.add(cursor)) return FieldError(cursor, "parent", "В правилах есть цикл")
                if (cursor !in parents) return FieldError(start, "parent", "Родительское правило отсутствует")
                if (chain.size > MAX_DEPTH) break
                cursor = parents[cursor]
            }
            var depth = depths[cursor] ?: 0
            if (depth + chain.size > MAX_DEPTH) {
                return FieldError(
                    start, "parent", "В схеме больше $MAX_DEPTH уровней. Сократите вложенность правил."
                )
            }
            chain.toList().asReversed().forEach { depths[it] = ++depth }
        }
        return null
    }

    /** Covers detached trees too. A malformed imported cycle cannot loop or include the root itself. */
    fun <T> descendants(nodes: List<T>, id: String, idOf: (T) -> String, parentOf: (T) -> String?): Set<String> {
        val children = nodes.groupBy(parentOf, idOf)
        val result = linkedSetOf<String>()
        val pending = ArrayDeque(children[id].orEmpty())
        while (pending.isNotEmpty()) {
            val child = pending.removeFirst()
            if (child != id && result.add(child)) pending.addAll(children[child].orEmpty())
        }
        return result
    }

    fun <T> keepAttached(nodes: List<T>, idOf: (T) -> String, parentOf: (T) -> String?): List<T> {
        val children = nodes.groupBy(parentOf)
        val pending = ArrayDeque(children[null].orEmpty())
        val attached = HashSet<String>()
        while (pending.isNotEmpty()) {
            val id = idOf(pending.removeFirst())
            if (id != ORPHAN && attached.add(id)) pending.addAll(children[id].orEmpty())
        }
        return nodes.filter { idOf(it) in attached }
    }

    fun keepAttached(nodes: List<RuleNode>): List<RuleNode> =
        keepAttached(nodes, RuleNode::id, RuleNode::parentId)

    fun wouldCycle(parentOf: Map<String, String?>, nodeId: String, newParentId: String?): Boolean {
        if (newParentId == null) return false
        var cursor: String? = newParentId
        val seen = HashSet<String>()
        var cycle = false
        while (cursor != null && !cycle) {
            cycle = cursor == nodeId || !seen.add(cursor)
            cursor = if (cycle) null else parentOf[cursor]
        }
        return cycle
    }

    fun filledKinds(match: RuleMatch): List<MatchKind> = buildList {
        if (match.domains.isNotEmpty()) add(MatchKind.EXACT_DOMAIN)
        if (match.domainSuffixes.isNotEmpty()) add(MatchKind.DOMAIN_SUFFIX)
        if (match.ipCidrs.isNotEmpty()) add(MatchKind.IP_CIDR)
        if (match.geoip.isNotEmpty()) add(MatchKind.GEOIP)
        if (match.apps.isNotEmpty()) add(MatchKind.APP)
    }

    fun leavesInOrder(nodes: List<RuleNode>): List<String> {
        val parents = nodes.mapNotNull { it.parentId }.toSet()
        val order = RouteCompiler.assignTreeOrder(nodes)
        return nodes
            .filter { it.id !in parents }
            .sortedBy { order[it.id] ?: Int.MAX_VALUE }
            .map { it.id }
    }
}
