package app.lernet.config.repo

import app.lernet.config.transfer.TransferPoint
import app.lernet.config.transfer.TransferRule
import app.lernet.routing.ConditionCodec
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleMatch

private fun TransferRule.match() = RuleMatch(
    apps = apps,
    domains = domains,
    domainSuffixes = domainSuffixes,
    ipCidrs = ipCidrs,
    geoip = geoip,
    processes = processes,
)

/** Android stores joins in blocksJson; older desktop rules can carry only flat fields + join. */
internal fun TransferRule.androidConditionsJson(): String {
    if (blocksJson.isNotBlank()) return blocksJson
    val conditions = ConditionCodec.fromMatch(match())
    if (conditions.blocks.isEmpty()) return ""
    val requestedJoin = MatchJoin.entries.firstOrNull { it.name.equals(join, ignoreCase = true) }
        ?: conditions.join
    return ConditionCodec.encode(conditions.copy(join = requestedJoin))
}

fun RuleNodeRecord.toTransferRule(position: TransferPoint? = null) = TransferRule(
    id = this.id, ownerId = this.profileId, parentId = this.parentId,
    enabled = this.enabled, sortIndex = this.sortIndex, action = this.action,
    pipeName = this.pipeName, title = this.title, apps = this.apps,
    join = if (blocksJson.isBlank()) "AND" else ConditionCodec.decodeStrict(blocksJson).join.name,
    processes = this.processes,
    domains = this.domains, domainSuffixes = this.domainSuffixes,
    ipCidrs = this.ipCidrs, geoip = this.geoip, blocksJson = this.blocksJson,
    position = position,
)

fun TransferRule.toRuleRecord() = RuleNodeRecord(
    id, ownerId, parentId, enabled, sortIndex, action.uppercase(),
    apps, domains, domainSuffixes, ipCidrs, geoip, pipeName, androidConditionsJson(), title, processes
)
