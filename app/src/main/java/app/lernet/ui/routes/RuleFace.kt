package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.toRuleNode
import app.lernet.routing.ConditionKind
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RoutePlatformRules

internal fun androidInactiveRuleIds(nodes: List<RuleNodeRecord>): Set<String> =
    RoutePlatformRules.inactiveNodeIds(nodes.map { it.toRuleNode() }, RoutePlatform.ANDROID)

@Composable
internal fun ruleHeadline(node: RuleNodeRecord): String {
    val privateLabel = stringResource(R.string.field_geo_private)
    val token = RulePreview.firstToken(node.shownConditions())
    val first = token?.let { (kind, raw) -> shownValue(kind, raw, privateLabel) }
    return RulePreview.displayTitle(
        node.title,
        node.isElseRule(),
        stringResource(R.string.rule_else_name),
        stringResource(R.string.rule_fallback_name),
        first,
    )
}

@Composable
internal fun shownValue(kind: ConditionKind, raw: String, privateLabel: String): String {
    val plain = RulePreview.plain(kind, raw, privateLabel)
    if (plain.isEmpty()) return ""
    if (!PatternSign.negated(raw)) return plain
    return stringResource(R.string.field_geo_negated, plain)
}
