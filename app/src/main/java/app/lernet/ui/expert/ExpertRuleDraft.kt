package app.lernet.ui.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.DestinationEdit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ExpertRuleDraft(
    editedState: MutableState<PolicyNode>,
    addressState: MutableState<String>,
    portState: MutableState<String>,
    redirectEnabledState: MutableState<Boolean>,
    errorsState: MutableState<List<String>>,
    busyState: MutableState<Boolean>,
) {
    var edited by editedState
    var address by addressState
    var port by portState
    var redirectEnabled by redirectEnabledState
    var errors by errorsState
    var busy by busyState

    val redirect get() = DestinationEdit(redirectEnabled, address, port)

    fun changed(initial: PolicyNode) = edited != initial ||
        redirectEnabled != (initial.redirect != null) ||
        address != initial.redirect?.address.orEmpty() ||
        port != initial.redirect?.port?.toString().orEmpty()

    fun redirectTo(value: DestinationEdit) {
        if (busy) return
        redirectEnabled = value.enabled
        address = value.address
        port = value.port
    }

    private fun normalized() = edited.copy(
        title = edited.title.trim(),
        conditions = edited.conditions.copy(
            blocks = edited.conditions.blocks.map { block ->
                block.copy(
                    values = block.values.map(String::trim)
                        .filter(String::isNotEmpty).distinct(),
                )
            },
        ),
        redirect = redirect.redirect(),
    )

    fun submit(
        ui: CoroutineScope,
        context: ExpertRuleContext,
        missingCondition: String,
        onCommit: suspend (PolicyNode, NetworkPolicy) -> String?,
        onDismiss: () -> Unit,
    ) {
        if (busy) return
        val issue = redirect.error
        if (issue != null) {
            errors = listOf(issue)
            return
        }
        val clean = normalized()
        if (context.requiresCondition(clean)) {
            errors = listOf(missingCondition)
            return
        }
        busy = true
        ui.launch {
            try {
                val (candidate, problems) = withContext(Dispatchers.Default) { context.compile(clean) }
                if (problems.isNotEmpty()) {
                    errors = problems
                } else {
                    val failure = onCommit(clean, candidate)
                    if (failure == null) onDismiss() else errors = listOf(failure)
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun rememberExpertRuleDraft(
    scope: PolicyScope,
    initial: PolicyNode,
    formMemory: ExpertFormMemory,
): ExpertRuleDraft = ExpertRuleDraft(
    formMemory.rememberField(scope, initial.id) { initial },
    formMemory.rememberField(scope, initial.id) { initial.redirect?.address.orEmpty() },
    formMemory.rememberField(scope, initial.id) { initial.redirect?.port?.toString().orEmpty() },
    formMemory.rememberField(scope, initial.id) { initial.redirect != null },
    remember(initial.id) { mutableStateOf(emptyList<String>()) },
    remember(initial.id) { mutableStateOf(false) },
)
