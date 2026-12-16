package app.lernet.engine.policy

import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.PolicyProgram

data class PolicyPhysicalExit(
    val tag: String,
    val profileId: String,
    val channelPath: List<String>,
    val lifecycle: ExitLifecyclePolicy,
    val folderId: String? = null,
) {
    val folderIds: Set<String> get() = folderId?.let(::setOf).orEmpty()
    val key: ExpertExitKey get() = ExpertExitKey(profileId, channelPath.lastOrNull(), channelPath, folderId)
}

data class PolicyFolderExit(
    val tag: String,
    val folderId: String,
    val channelPath: List<String>,
    val candidateTags: List<String>,
    val preferredTag: String?,
    val policy: FolderPolicy,
    val lifecycle: ExitLifecyclePolicy,
)

/** Config strings contain credentials. Diagnostics deliberately never stringify their contents. */
class PolicyDocuments(
    val json: String,
    val ingressJson: String,
    val policyJson: String,
    val exitManifestJson: String,
) {
    override fun toString() = "PolicyDocuments"
}

class PolicyAssembledConfig(
    private val documents: PolicyDocuments,
    val program: PolicyProgram,
    val exits: List<PolicyPhysicalExit>,
    val errors: List<String>,
    val notes: List<String> = emptyList(),
    val folders: List<PolicyFolderExit> = emptyList(),
    val probeUrl: String = HealthEndpoint.DEFAULT,
) {
    val json: String get() = documents.json
    val ingressJson: String get() = documents.ingressJson
    val policyJson: String get() = documents.policyJson
    val exitManifestJson: String get() = documents.exitManifestJson
    val manifestJson: String get() = exitManifestJson
    val isValid: Boolean get() = errors.isEmpty()
    val exitTags: Map<ExpertExitKey, String> get() = exits.associate { it.key to it.tag }
    val dnsSafetyErrors: List<String> get() = errors.filter { it.startsWith("DNS:") }
    override fun toString(): String = "PolicyAssembledConfig(revision=${program.revision}, exits=${exits.size}, errors=${errors.size})"
}
