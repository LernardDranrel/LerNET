package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.policy.HandshakeKey
import java.security.MessageDigest
import kotlinx.serialization.Serializable

data class BoostMember(val profileId: String, val outbound: NormalizedOutbound)

/** A folder explicitly selected for this connection, with its currently saved settings. */
data class BoostRequest(
    val folderId: String,
    val settings: FolderBoost,
    val countries: Map<String, String>,
    val primaryId: String,
    val members: List<BoostMember>,
)

@Serializable
data class BoostPause(val folderId: String, val reason: String)

@Serializable
data class BoostCandidate(
    val profileId: String,
    val tag: String,
    val country: String?,
    val fingerprint: String,
    val handshake: HandshakeKey?,
)

@Serializable
data class BoostServiceRoute(val service: BoostService, val selector: String)

/** Tags are unique to the assembled connection, so a delayed switch cannot address a new selector. */
@Serializable
data class BoostPlan(
    val folderId: String,
    val routes: List<BoostServiceRoute>,
    val candidates: List<BoostCandidate>,
    val blockedTag: String,
    val preferSameCountry: Boolean,
) {
    val primary: BoostCandidate get() = candidates.first()
}

internal fun boostFingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
