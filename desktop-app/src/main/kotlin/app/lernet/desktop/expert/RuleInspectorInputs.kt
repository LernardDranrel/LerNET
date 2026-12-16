package app.lernet.desktop.expert

import app.lernet.routing.policy.PolicyNode

internal class InspectedRule(
    val node: PolicyNode?,
    val branches: DesktopRuleBranches,
    val status: String?,
    val destination: String,
)

internal class RuleInspectorActions(
    val focusId: String?,
    val go: (String?) -> Unit,
    val onEdit: () -> Unit,
    val onAdd: (() -> Unit)?,
)
