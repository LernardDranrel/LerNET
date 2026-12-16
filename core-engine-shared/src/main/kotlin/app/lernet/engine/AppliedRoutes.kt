package app.lernet.engine

import app.lernet.config.model.Profile
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RouteCompiler
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray

/** Kept only in the private session journal. No second copy of the source credentials or rule text. */
object AppliedRoutes {
    private fun digest(vararg parts: String?): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val size = ByteBuffer.allocate(Int.SIZE_BYTES)
        for (part in parts) {
            val value = part?.toByteArray(Charsets.UTF_8)
            hash.update(size.putInt(0, value?.size ?: -1).array())
            if (value != null) hash.update(value)
        }
        val digits = "0123456789abcdef"
        return buildString(64) {
            for (byte in hash.digest()) {
                append(digits[(byte.toInt() ushr 4) and 15])
                append(digits[byte.toInt() and 15])
            }
        }
    }

    /** Refuse a route-only restart if the selected server or its DNS changed while editing. */
    fun source(profile: Profile): String? = profile.selectedOutbound()?.let { server ->
        digest(
            "source-1", profile.id, server.id, server.type, server.tag, server.singBoxJson,
            profile.dnsPolicy.name, profile.dnsJson
        )
    }

    /** Compare the executable projection. Positions, names and platform-inactive nodes do not reconnect. */
    fun routing(route: CompiledRoute): String {
        val pipes = route.rules.map { it.pipeName.trim() }.filter(String::isNotEmpty).associateWith { "pipe:$it" }
        return digest("routing-1", route.finalAction.name, JsonArray(RouteCompiler.toSingBoxRules(route, "proxy", pipes)).toString())
    }
}
