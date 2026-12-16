package app.lernet.desktop

import app.lernet.engine.AppliedRoutes
import app.lernet.engine.RunMode
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import java.security.MessageDigest
import java.util.HexFormat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A prompt belongs to the exact launch and the already saved revision. It cannot revive a stopped VPN. */
internal class WindowsRouteApply private constructor(
    override val source: WindowsSimpleConnection,
    override val saved: StoredState,
    val profileName: String,
    override val ready: Boolean,
) : WindowsRestart {
    companion object {
        private fun fingerprint(state: StoredState, owner: String, profileId: String): String? {
            val rules = state.rules.filter { it.profileId == owner }
            val tree = DesktopRouteTree.executableRules(rules, "else-$profileId")
            val compiled = RouteCompiler.compile(tree, RoutePlatform.WINDOWS)
            return if (compiled.isValid) AppliedRoutes.routing(compiled) else null
        }

        /** Exclude visual settings, the board layout and unrelated profiles from the launch comparison. */
        private fun StoredState.inputs(profile: StoredProfile) = copy(
            profiles = profiles.filter {
                it.id == profile.id || (selectedFolderId != null && it.groupId == selectedFolderId)
            }.map { it.copy(name = "", canvasLayout = null) },
            groups = groups.filter { it.id == profile.groupId }.map { it.copy(name = "", canvasLayout = null) },
            rulePositions = emptyMap(), rules = emptyList(), journalMaxMb = 0, autostart = false, edgeAlert = false,
            reduceMotion = false, interfaceScale = 0, quickAttempts = 0, backoffCapSeconds = 0,
        )

        /** Only what was actually installed may return unattended. Never put credentials in the receipt. */
        fun resumeDigest(state: StoredState, mode: RunMode): String? {
            val profile = state.profiles.singleOrNull { it.id == state.selectedProfileId } ?: return null
            val owner = profile.groupId?.let { "grp_$it" } ?: profile.id
            val rules = fingerprint(state, owner, profile.id) ?: return null
            val digest = MessageDigest.getInstance("SHA-256")
            val inputs = state.inputs(profile).copy(
                defaultDnsPolicy = if (profile.dnsPolicy == "SYSTEM") state.defaultDnsPolicy else "",
                xmuxConcurrency = "",
            )
            listOf(mode.name, Json.encodeToString(inputs), rules).forEach {
                digest.update(it.toByteArray(Charsets.UTF_8))
                digest.update(0)
            }
            return HexFormat.of().formatHex(digest.digest())
        }

        fun offer(source: WindowsSimpleConnection, saved: StoredState, owner: String): WindowsRouteApply? {
            val before = source.desiredSnapshot
            val prior = before.profiles.singleOrNull { it.id == source.profileId } ?: return null
            val profile = saved.profiles.singleOrNull { it.id == source.profileId } ?: return null
            if (saved.selectedProfileId != profile.id ||
                before.selectedProfileId != prior.id ||
                (profile.groupId?.let { "grp_$it" } ?: profile.id) != owner
            ) {
                return null
            }
            val oldOwner = prior.groupId?.let { "grp_$it" } ?: prior.id
            val now = fingerprint(saved, owner, profile.id) ?: return null
            if (now == fingerprint(before, oldOwner, profile.id)) return null
            return WindowsRouteApply(source, saved, profile.name, before.inputs(prior) == saved.inputs(profile))
        }
    }
}
