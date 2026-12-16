package app.lernet.desktop

import app.lernet.config.model.DnsPolicy
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.ProfileDns
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleMatch
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.StateFlow

internal class LaunchListeners(
    val userProxy: LocalProxyAccess,
    val appProxy: LocalProxyAccess,
    val mode: RunMode,
)

/** Use the same compiler for the editor and the launch. Only a launch installs the control listener and Boost. */
internal class DesktopAssembly(
    private val directory: Path,
    private val coreApi: LocalCoreApi,
    private val state: StateFlow<DesktopUiState>,
    private val runningProfileId: () -> String?,
) {
    fun preview(
        profileId: String? = state.value.saved.selectedProfileId,
        source: StoredState = state.value.saved,
    ) = assemble(source, source.profiles.firstOrNull { it.id == profileId })

    fun previewDraft(source: StoredState, draft: StoredProfile) = review(source, draft, null)

    fun review(source: StoredState, draft: StoredProfile, approvedProxy: LocalProxyAccess?) =
        assemble(source, draft, userProxy = approvedProxy)

    fun launch(source: StoredState, id: String?, listeners: LaunchListeners, allowBoost: Boolean) =
        assemble(
            source,
            source.profiles.firstOrNull { it.id == id },
            userProxy = listeners.userProxy,
            appProxy = listeners.appProxy,
            sessionMode = listeners.mode,
            allowBoost = allowBoost,
        )

    internal fun routePreview(saved: StoredState, owner: String, rules: List<StoredRule>): String? {
        val group = owner.removePrefix("grp_").takeIf { owner.startsWith("grp_") }
        val example = if (group != null) {
            val members = saved.profiles.filter { it.groupId == group }
            val live = runningProfileId()
            members.firstOrNull { it.id == live } ?: members.firstOrNull { it.id == saved.selectedProfileId }
                ?: members.firstOrNull()
        } else {
            saved.profiles.firstOrNull { it.id == owner }?.copy(groupId = null)
        }
        // Personal rules are dormant until a member leaves its folder. Validate that draft
        // in the intended standalone context, never against the effective folder rules.
        if (example == null) {
            val nodes = DesktopRouteTree.executableRules(rules, "else-$owner")
            return RouteCompiler.compile(nodes, RoutePlatform.WINDOWS).errors.firstOrNull()?.message
        }
        val changed = saved.copy(rules = saved.rules.filterNot { it.profileId == owner } + rules)
        val assembled = assemble(changed, example)
        val message = assembled.errors.firstOrNull() ?: return null
        return if (group == null) message else "${example.name} · $message"
    }

    private fun assemble(
        saved: StoredState,
        profile: StoredProfile?,
        userProxy: LocalProxyAccess? = null,
        appProxy: LocalProxyAccess? = null,
        sessionMode: RunMode? = null,
        allowBoost: Boolean = false,
    ): AssembledConfig {
        if (profile == null) return AssembledConfig("", "", listOf("Выберите конфиг"))
        val outbound = profile.selectedOutbound
            ?: return AssembledConfig("", "", listOf("В конфиге нет подходящего сервера"))
        val rules = DesktopRouteTree.executableRules(routingRules(saved, profile), "else-${profile.id}")
        val compiled = RouteCompiler.compile(rules, RoutePlatform.WINDOWS)
        val ruleSetDir = directory.resolve("rule-set")
        val boost = if (allowBoost) boostRequest(saved, profile) else null
        val assembled = ConfigAssembler.assemble(
            outbound = outbound,
            compiledRoute = compiled,
            mode = sessionMode ?: DesktopRunMode.effective(profile.modeOverride ?: saved.mode, WindowsElevation.isElevated),
            logLevel = saved.logLevel,
            dns = ProfileDns(
                profile.dnsJson,
                runCatching {
                    DnsPolicy.valueOf(if (profile.dnsPolicy == "SYSTEM") saved.defaultDnsPolicy else profile.dnsPolicy)
                }.getOrDefault(DnsPolicy.DEFAULT),
            ),
            options = AssemblyOptions(
                ruleSetDirectory = ruleSetDir.toString(),
                defaults = saved.engineDefaults(),
                platform = EnginePlatform.WINDOWS,
                userProxy = userProxy,
                appProxy = appProxy,
                boost = boost,
            ),
        )
        return if (assembled.isValid) {
            assembled.copy(
                json = coreApi.inject(assembled.json, includeControl = appProxy != null),
                guardedSiteJson = assembled.guardedSiteJson?.let(coreApi::inject)
            )
        } else {
            assembled
        }
    }

    private fun boostRequest(saved: StoredState, profile: StoredProfile): BoostRequest? = saved.groups.firstOrNull {
        it.id == saved.selectedFolderId && it.id == profile.groupId && it.connection.boost.enabled
    }?.let { folder ->
        val cassettes = saved.profiles.filter { it.groupId == folder.id }
        val members = cassettes.mapNotNull { member ->
            member.selectedOutbound?.let { BoostMember(member.id, it) }
        }
        BoostRequest(
            folder.id, folder.connection.boost, folder.connection.countries, profile.id, members,
            directory.resolve("boost-routes").toString(), folderMemberIds = cassettes.mapTo(linkedSetOf()) { it.id }
        )
    }

    private fun ruleMatch(rule: StoredRule) = RuleMatch(
        apps = rule.apps,
        domains = rule.domains,
        domainSuffixes = rule.domainSuffixes,
        ipCidrs = rule.cidrs,
        geoip = rule.countries,
        processes = rule.processes,
    )

    private fun routingRules(saved: StoredState, profile: StoredProfile): List<StoredRule> {
        val groupOwner = profile.groupId?.let { "grp_$it" }
        return saved.rules.filter { it.profileId == (groupOwner ?: profile.id) }
    }

    fun prepareRuleSets(saved: StoredState) {
        val profile = saved.profiles.firstOrNull { it.id == saved.selectedProfileId } ?: return
        val rules = routingRules(saved, profile)
        val inactive = DesktopRouteTree.platformInactiveIds(rules)
        val tokens = rules.filterNot { it.id in inactive }.flatMap { rule ->
            rule.countries + ConditionCodec.decode(rule.blocksJson, ruleMatch(rule)).blocks
                .filter { it.kind == ConditionKind.GEOIP }.flatMap { it.values }
        }
        val rulesPath = directory.resolve("rule-set")
        GeoRuleSets.tags(tokens).forEach { tag ->
            val target = rulesPath.resolve("$tag.srs")
            if (Files.exists(target)) return@forEach
            Files.createDirectories(rulesPath)
            val source = javaClass.getResourceAsStream("/rule-set/$tag.srs")
                ?: error("Нет файла страны: $tag")
            source.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        }
    }
}
