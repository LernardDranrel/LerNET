package app.lernet.config.transfer

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.config.subscription.SubscriptionRefresh
import kotlinx.serialization.json.JsonPrimitive

/**
 * Retained only until the user either imports or cancels. No file names, URLs, profile labels, host
 * names, or configuration text on the review surface or in its string representation.
 */
class ArchiveReview private constructor(
    private val source: TransferBundle,
    private val policy: PolicyWorkspace?,
    private val localSubscriptions: Set<String>,
    val hasLibrary: Boolean,
    val matchingExits: Int,
    val repeatedExits: Int,
) {
    val folders = source.groups.size
    val profiles = source.profiles.size
    val rules = source.rules.size
    val templates = policy?.templateChoices?.size ?: 0
    val workspace = policy != null
    val hasFolderSelection = source.selectedFolderId != null
    val boosted = source.groups.count { it.connection.boost.enabled }
    private val addresses = source.subscriptionAddresses()
    val alreadyLinked = addresses.count { it in localSubscriptions }
    val availableSubscriptions = addresses.size - alreadyLinked
    val unencrypted = addresses.count { it.startsWith("http://", true) }
    val empty = !workspace && profiles == 0 && folders == 0

    /** Never merge an incoming subscription into an existing folder. An independent copy stays local. */
    fun accepted(restoreSubscriptions: Boolean, replace: Boolean = false): TransferBundle =
        when {
            !restoreSubscriptions -> source.detachSubscriptions(addresses)
            replace -> source
            else -> source.detachSubscriptions(localSubscriptions)
        }

    fun acceptedText(restoreSubscriptions: Boolean, replace: Boolean = false): String {
        val bundle = accepted(restoreSubscriptions, replace)
        return if (policy != null) PolicyWorkspaceCodec.encode(policy.copy(legacy = bundle)) else TransferCodec.encode(bundle)
    }

    override fun toString() = "ArchiveReview(profiles=$profiles, folders=$folders, rules=$rules, templates=$templates)"

    companion object {
        fun recognizes(raw: String): Boolean {
            if (!raw.trimStart('\uFEFF', ' ', '\r', '\n', '\t').startsWith('{') ||
                !(raw.contains(TransferBundle.FORMAT) || raw.contains(PolicyWorkspace.FORMAT))
            ) {
                return false
            }
            return runCatching {
                (TransferCodec.header(raw)["format"] as? JsonPrimitive)?.content in setOf(TransferBundle.FORMAT, PolicyWorkspace.FORMAT)
            }.getOrDefault(false)
        }

        fun read(
            raw: String,
            selected: List<NormalizedOutbound?>,
            localSubscriptions: Set<String>,
        ): ArchiveReview {
            val header = TransferCodec.header(raw)
            val policy = if ((header["format"] as? JsonPrimitive)?.content == PolicyWorkspace.FORMAT) {
                PolicyWorkspaceCodec.decode(raw.removePrefix("\uFEFF"))
            } else {
                null
            }
            val source = policy?.legacy ?: TransferCodec.decode(header)
            fun signature(outbound: NormalizedOutbound) =
                outbound.type to SubscriptionRefresh.hashOf(listOf(outbound))
            val known = selected.filterNotNull().mapTo(hashSetOf(), ::signature)
            val seen = hashSetOf<Pair<String, String>>()
            var matches = 0
            var repeats = 0
            source.profiles.forEach { profile ->
                val out = profile.outbounds.first { it.id == profile.selectedOutboundId }
                val key = signature(NormalizedOutbound(out.id, out.tag, out.type, out.singBoxJson))
                if (key in known) matches++
                if (!seen.add(key)) repeats++
            }
            return ArchiveReview(source, policy, localSubscriptions.toSet(), selected.isNotEmpty(), matches, repeats)
        }
    }
}

fun TransferBundle.subscriptionAddresses(): Set<String> =
    (profiles.asSequence().map { it.subscriptionUrl } + groups.asSequence().map { it.subscriptionUrl })
        .filterNotNull().filter(String::isNotBlank).toSet()

/** Also run on the transaction snapshot, in case another import finished while review was open. */
fun TransferBundle.detachSubscriptions(addresses: Set<String>): TransferBundle {
    if (addresses.isEmpty()) return this
    return copy(
        profiles = profiles.map { if (it.subscriptionUrl in addresses) it.copy(subscriptionUrl = null) else it },
        groups = groups.map { if (it.subscriptionUrl in addresses) it.copy(subscriptionUrl = null) else it },
    )
}
