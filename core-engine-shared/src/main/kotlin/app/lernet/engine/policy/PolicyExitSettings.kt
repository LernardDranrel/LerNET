package app.lernet.engine.policy

import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy

/** One lookup order for the native manifest and the Kotlin admission clock. */
internal class PolicyExitSettings(policy: NetworkPolicy) {
    private val channels = policy.channels.associateBy { it.id }
    private val folders = policy.folderPolicies.associateBy { it.folderId }
    private val profiles = policy.profilePolicies.associateBy { it.profileId }

    fun folder(id: String): FolderPolicy = folders[id] ?: FolderPolicy(id)

    fun lifecycle(channelId: String?, folderId: String?, profileId: String?): ExitLifecyclePolicy = when {
        channelId != null -> channels[channelId]?.lifecycle
        folderId != null -> folders[folderId]?.lifecycle
        else -> profiles[profileId]?.lifecycle
    } ?: ExitLifecyclePolicy()
}
