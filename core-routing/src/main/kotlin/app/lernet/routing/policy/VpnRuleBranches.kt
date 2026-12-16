package app.lernet.routing.policy

/** Read-only target for the branch editor. VPN edits go to the original rule by ID. */
fun vpnBranchTarget(action: String, pipeName: String): PolicyTarget = when {
    action.equals("direct", true) -> PolicyTarget.Direct
    action.equals("block", true) -> PolicyTarget.Block
    pipeName.isNotBlank() -> PolicyTarget.Channel(pipeName)
    else -> PolicyTarget.CurrentExit
}

fun vpnOwnerScope(ownerId: String): PolicyScope = if (ownerId.startsWith("grp_")) {
    PolicyScope.Folder(ownerId.removePrefix("grp_"))
} else {
    PolicyScope.Profile(ownerId)
}
