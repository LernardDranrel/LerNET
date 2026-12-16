package app.lernet.routing

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object RouteCompiler {
    private val geoCode = Regex("""^!?([a-zA-Z]{2}|private)$""")

    /**
     * Depth-first by [RuleNode.sortIndex], then id. Canvas coordinates are not an input.
     * A node with children is a structural fork. Only leaf actions are emitted; ancestor constraints are AND-ed.
     * Sibling priority is [RuleNode.sortIndex]. Specificity does not reorder rules.
     */
    fun compile(input: List<RuleNode>, platform: RoutePlatform? = null): CompiledRoute {
        RouteTree.hierarchyError(input, RuleNode::id, RuleNode::parentId)?.let {
            return CompiledRoute(emptyList(), RouteAction.PROXY, listOf(it))
        }
        // Validate the same conditions that will be emitted, not stale legacy mirror fields.
        val normalized = input.map { node ->
            node.conditions?.let { node.copy(match = ConditionCodec.project(it)) } ?: node
        }
        val available = withoutDisabledDescendants(RouteTree.keepAttached(normalized))
        val inactive = platform?.let { RoutePlatformRules.inactiveNodeIds(available, it) }.orEmpty()
        val result = compileAvailable(available.filterNot { it.id in inactive }, inactive.isNotEmpty())
        return result.copy(inactiveNodeIds = inactive)
    }

    /** Retain disabled siblings for fallback validation, but their descendants cannot execute. */
    private fun withoutDisabledDescendants(nodes: List<RuleNode>): List<RuleNode> {
        val children = nodes.groupBy { it.parentId }
        val descendants = HashSet<String>()
        val pending = ArrayDeque<String>()
        nodes.filterNot { it.enabled }.forEach { node ->
            children[node.id].orEmpty().forEach { pending.add(it.id) }
        }
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (descendants.add(id)) children[id].orEmpty().forEach { pending.add(it.id) }
        }
        return nodes.filterNot { it.id in descendants }
    }

    private fun compileAvailable(input: List<RuleNode>, platformFiltered: Boolean): CompiledRoute {
        if (platformFiltered && input.isEmpty()) {
            return CompiledRoute(emptyList(), RouteAction.PROXY, emptyList())
        }
        val nested = RouteTerminal.childErrors(input)
        val nodes = if (nested.isEmpty()) RouteTree.keepAttached(input) else emptyList()
        val enabled = nodes.filter { it.enabled }
        val errors = when {
            nested.isNotEmpty() -> nested
            nodes.isEmpty() -> listOf(FieldError(null, "tree", "Дерево маршрутов пусто"))
            enabled.isEmpty() -> listOf(FieldError(null, "tree", "Нет включённых правил"))
            else -> enabled.flatMap(::validate) + RouteElse.errors(nodes) + RouteElse.blankRules(enabled)
        }
        if (errors.isNotEmpty()) {
            return CompiledRoute(emptyList(), RouteAction.PROXY, errors)
        }
        val ordered = orderedLeaves(enabled)
        val tail = ordered.lastOrNull()?.takeIf { isDefaultTail(it) }
        val finalAction = tail?.action ?: RouteAction.PROXY
        val emitted = if (tail == null) ordered else ordered.dropLast(1)
        return CompiledRoute(emitted, finalAction, emptyList(), finalNodeId = tail?.nodeId)
    }

    /** Depth-first, siblings by sortIndex. A node with children is never itself a leaf. */
    private fun orderedLeaves(nodes: List<RuleNode>): List<CompiledRule> {
        val byParent = nodes.groupBy { it.parentId }.mapValues { (_, kids) ->
            kids.sortedWith(compareBy<RuleNode> { it.sortIndex }.thenBy { it.id })
        }
        val out = mutableListOf<CompiledRule>()
        fun walk(node: RuleNode, ancestors: List<RuleNode>) {
            val path = ancestors + node
            val kids = byParent[node.id].orEmpty()
            if (kids.isEmpty()) {
                out += pathRule(path, out.size)
            } else {
                kids.forEach { child -> walk(child, path) }
            }
        }
        byParent[null].orEmpty().forEach { walk(it, emptyList()) }
        return out
    }

    private fun pathRule(path: List<RuleNode>, index: Int): CompiledRule {
        val leaf = path.last()
        val match = mergedMatch(path)
        val folded = path.size > 1
        return CompiledRule(
            nodeId = leaf.id,
            specificity = specificityOf(match, index),
            match = match,
            action = leaf.action,
            pipeName = leaf.pipeName,
            conditions = if (folded) null else leaf.conditions,
            body = if (folded) pathBody(path) else null,
        )
    }

    private fun pathBody(path: List<RuleNode>): JsonObject? {
        val parts = path.mapNotNull { constraintOf(it) }
        if (parts.isEmpty()) return null
        return ConditionJson.andAll(parts)
    }

    private fun constraintOf(node: RuleNode): JsonObject? {
        val json = node.conditions?.let(ConditionJson::of) ?: legacyMatch(node.match)
        return json.takeIf { it.isNotEmpty() }
    }

    private fun mergedMatch(path: List<RuleNode>): RuleMatch {
        val parts = path.map { node -> node.conditions?.let(ConditionCodec::project) ?: node.match }
        return RuleMatch(
            apps = parts.flatMap { it.apps },
            domains = parts.flatMap { it.domains },
            domainSuffixes = parts.flatMap { it.domainSuffixes },
            ipCidrs = parts.flatMap { it.ipCidrs },
            geoip = parts.flatMap { it.geoip },
            processes = parts.flatMap { it.processes },
        )
    }

    private fun isDefaultTail(rule: CompiledRule): Boolean {
        val emptyBody = (rule.body ?: rule.conditions?.let(ConditionJson::of)).isNullOrEmpty()
        val namedElse = rule.action == RouteAction.PROXY && rule.pipeName.isNotBlank()
        return rule.match.isCatchAll() && emptyBody && !namedElse
    }

    fun toSingBoxRules(
        compiled: CompiledRoute,
        proxyTag: String,
        pipeTags: Map<String, String> = emptyMap(),
    ): List<JsonObject> = compiled.rules.map { rule ->
        withAction(condition(rule), rule, proxyTag, pipeTags)
    }

    internal fun condition(rule: CompiledRule): JsonObject =
        rule.body ?: rule.conditions?.let(ConditionJson::of) ?: legacyMatch(rule.match)

    private fun legacyMatch(match: RuleMatch): JsonObject = ConditionJson.of(ConditionCodec.fromMatch(match))

    private fun withAction(
        body: JsonObject,
        rule: CompiledRule,
        proxyTag: String,
        pipeTags: Map<String, String>,
    ): JsonObject {
        val action = buildJsonObject {
            when (rule.action) {
                RouteAction.PROXY -> put("outbound", proxyOutbound(rule, proxyTag, pipeTags))
                RouteAction.DIRECT -> put("outbound", "direct")
                RouteAction.BLOCK -> put("action", "reject")
            }
        }
        return JsonObject(body.toMap() + action.toMap())
    }

    private fun proxyOutbound(rule: CompiledRule, proxyTag: String, pipeTags: Map<String, String>): String {
        val pipe = rule.pipeName.trim()
        if (pipe.isEmpty()) return proxyTag
        return pipeTags[pipe] ?: proxyTag
    }

    fun specificityOf(node: RuleNode, treeOrder: Int): Specificity =
        specificityOf(node.conditions?.let(ConditionCodec::project) ?: node.match, treeOrder)

    fun specificityOf(match: RuleMatch, treeOrder: Int): Specificity = when {
        match.domains.isNotEmpty() ->
            Specificity(MatchKind.EXACT_DOMAIN, 0, treeOrder)
        match.domainSuffixes.isNotEmpty() ->
            Specificity(MatchKind.DOMAIN_SUFFIX, 0, treeOrder)
        match.ipCidrs.isNotEmpty() ->
            Specificity(MatchKind.IP_CIDR, match.ipCidrs.maxOf { prefixLength(it) }, treeOrder)
        match.geoip.isNotEmpty() ->
            Specificity(MatchKind.GEOIP, 0, treeOrder)
        match.apps.isNotEmpty() ->
            Specificity(MatchKind.APP, 0, treeOrder)
        match.processes.isNotEmpty() ->
            Specificity(MatchKind.APP, 0, treeOrder)
        else ->
            Specificity(MatchKind.CATCH_ALL, 0, treeOrder)
    }

    fun prefixLength(cidr: String): Int = cidr.substringAfterLast("/", "0").toIntOrNull() ?: 0

    /** Field validation shared with the device policy; it does not require a legacy otherwise sibling. */
    fun validateConditions(nodeId: String, conditions: RuleConditions): List<FieldError> {
        val match = ConditionCodec.project(conditions)
        val node = RuleNode(nodeId, null, true, 0, match, RouteAction.PROXY, conditions = conditions)
        return validate(node)
    }

    fun assignTreeOrder(nodes: List<RuleNode>): Map<String, Int> {
        val byParent = nodes.groupBy { it.parentId }.mapValues { (_, children) ->
            children.sortedWith(compareBy<RuleNode> { it.sortIndex }.thenBy { it.id })
        }
        val order = linkedMapOf<String, Int>()
        var cursor = 0
        val pending = ArrayDeque(byParent[null].orEmpty())
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            if (node.id in order) continue
            order[node.id] = cursor++
            byParent[node.id].orEmpty().asReversed().forEach(pending::addFirst)
        }
        nodes.forEach { node ->
            if (node.id !in order) {
                order[node.id] = cursor
                cursor += 1
            }
        }
        return order
    }

    private fun validate(node: RuleNode): List<FieldError> {
        val errors = mutableListOf<FieldError>()
        if (node.conditions?.blocks?.any { !it.filled() } == true) {
            errors += FieldError(node.id, "match", "Заполните все блоки условий правила")
        }
        val blocks = node.conditions?.blocks ?: ConditionCodec.fromMatch(node.match).blocks
        blocks.forEach { block -> errors += blockErrors(node.id, block) }
        node.match.ipCidrs.forEach { value ->
            if ('/' !in value || AddressPrefix.parse(value) == null) {
                errors += FieldError(node.id, "ip_cidr", "Некорректный CIDR: '$value'")
            }
        }
        node.match.geoip.forEach { value ->
            errors += geoError(node.id, value)
        }
        node.match.apps.forEach { value ->
            if (RoutePatterns.token(ConditionKind.APP, value) == null) {
                errors += FieldError(node.id, "app", "Укажите имя пакета Android, например org.example.app")
            }
        }
        return errors
    }

    private fun blockErrors(id: String, block: ConditionBlock): List<FieldError> = buildList {
        when (block.kind) {
            ConditionKind.DOMAIN -> if (block.values.any { DomainPatterns.canonical(it) == null }) {
                add(FieldError(id, "domain", "Укажите домен без пути и порта. Для поддоменов добавьте в начале «*.»."))
            }
            ConditionKind.PORT -> if (block.values.any { DestinationPorts.parse(it) == null }) {
                add(FieldError(id, "port", "Укажите порт от 1 до 65535 или возрастающий диапазон"))
            }
            ConditionKind.NETWORK -> if (block.values.any { !TransportNetwork.valid(it) }) {
                add(FieldError(id, "network", "Выберите TCP, UDP или ICMP"))
            }
            ConditionKind.PROCESS -> if (block.values.any {
                    RoutePatterns.token(ConditionKind.PROCESS, it, block.processFiles) == null
                }
            ) {
                val message = if (block.processFiles) {
                    "Нужно имя процесса или полный путь Windows без маски"
                } else {
                    "Укажите только имя файла. Для полного пути выберите режим «Путь»."
                }
                add(FieldError(id, "process_name", message))
            }
            else -> Unit
        }
    }

    private fun geoError(nodeId: String, value: String): List<FieldError> {
        if (!geoCode.matches(value)) {
            return listOf(FieldError(nodeId, "geoip", "Ожидался код страны ISO: '$value'"))
        }
        val code = PatternSign.body(value)
        if (code.equals("private", ignoreCase = true) || GeoRuleSets.isBundled(code)) {
            return emptyList()
        }
        return listOf(FieldError(nodeId, "geoip", "Нет набора адресов для страны: $code"))
    }
}

fun never(value: Any): Nothing = error("unhandled: $value")
