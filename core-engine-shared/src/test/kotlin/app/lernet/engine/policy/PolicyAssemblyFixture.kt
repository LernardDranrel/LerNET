package app.lernet.engine.policy

import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject

abstract class PolicyAssemblyFixture {
    protected fun profile(id: String) = TransferProfile(
        id, id, "JSON",
        listOf(
            TransferOutbound(
                "$id-out", "proxy", "socks",
                """
        {"type":"socks","tag":"proxy","server":"$id.example.invalid","server_port":1080,"password":"private-value"}
                """.trimIndent()
            )
        ),
        "$id-out",
    )
    protected val legacy = TransferBundle(
        scope = "all", groups = listOf(TransferGroup("eu", "Europe", listOf("de", "nl"))),
        profiles = listOf(profile("de"), profile("nl")), rules = emptyList(),
    )
    protected fun domain(value: String) = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf(value))))
    protected fun workspace(policy: NetworkPolicy): PolicyWorkspace = PolicyMigration.migrate(legacy).copy(saved = policy, draft = policy)

    protected fun root(raw: String) = Json.parseToJsonElement(raw).jsonObject
    protected fun rules(config: PolicyAssembledConfig) =
        (root(config.policyJson).getValue("route").jsonObject.getValue("rules") as JsonArray)
            .map { it.jsonObject }
}
