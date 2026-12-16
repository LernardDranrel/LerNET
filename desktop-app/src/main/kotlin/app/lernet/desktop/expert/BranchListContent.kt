package app.lernet.desktop.expert

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import app.lernet.routing.policy.PolicyNode

internal class BranchListContent(
    val target: (PolicyNode) -> String,
    val inactive: (PolicyNode) -> String?,
    val badges: @Composable (PolicyNode) -> Unit,
    val extras: LazyListScope.((PolicyNode?) -> Unit) -> Unit,
)
