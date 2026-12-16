package app.lernet.engine

import app.lernet.engine.net.AllowedAppsGuard
import app.lernet.engine.text.CoreFailureWords
import app.lernet.engine.text.CoreFailureWords.Kind

object EngineErrorMapper {
    fun map(raw: String): ConnectionCause {
        val detail = raw.trim().ifBlank { "unknown" }
        val lower = detail.lowercase()
        return when {
            AllowedAppsGuard.MARKER in lower -> ConnectionCause.InvalidConfig(listOf(AllowedAppsGuard.USER_MESSAGE))
            isPermission(lower) -> ConnectionCause.VpnPermissionDenied
            isRevoked(lower) -> ConnectionCause.ServiceRevoked
            isConfig(lower) -> ConnectionCause.InvalidConfig(listOf(detail))
            else -> transportFailure(detail)
        }
    }

    private fun isConfig(lower: String): Boolean =
        "decode config" in lower ||
            "unknown transport" in lower ||
            "parse config" in lower ||
            "invalid config" in lower ||
            "check config" in lower ||
            "legacy dns" in lower ||
            "legacy inbound" in lower ||
            "legacy special outbound" in lower

    private fun isPermission(lower: String): Boolean =
        "missing vpn permission" in lower || "need permission" in lower

    private fun isRevoked(lower: String): Boolean =
        "revoked" in lower ||
            "vpn service destroyed" in lower ||
            "not prepared" in lower ||
            "protect returned false" in lower ||
            "protect=false" in lower ||
            "missing in tun" in lower ||
            ("protect(" in lower && "failed → failed" in lower)

    private fun transportFailure(detail: String): ConnectionCause = when (CoreFailureWords.classify(detail)) {
        Kind.TLS -> ConnectionCause.TlsFailure(detail)
        Kind.HANDSHAKE -> ConnectionCause.HandshakeFailure(detail)
        Kind.RESET -> ConnectionCause.ConnectionReset(detail)
        Kind.TIMEOUT -> ConnectionCause.DialTimeout(extractTimeoutSeconds(detail.lowercase()))
        Kind.DIAL -> ConnectionCause.DialFailure(detail)
        Kind.OTHER -> ConnectionCause.EngineStartFailed(detail)
    }

    private fun extractTimeoutSeconds(lower: String): Int {
        val match = Regex("""(\d+)\s*s""").find(lower)
        return match?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 120) ?: 10
    }
}
