package app.lernet.engine.policy

import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.DnsDependency
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.PolicyExits.Resolution
import app.lernet.engine.text.UserText
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyDestinationAddress
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.ProgramRule
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.routing.policy.canonicalChannelPath
import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Pure adapter. Policy generations contain no TUN, listener, service or mutable platform state. */
object PolicyConfigAssembler {
    const val DIRECT_TAG = "direct"
    const val BOOTSTRAP_DNS_TAG = "dns-bootstrap"
    const val DIRECT_DNS_TAG = "dns-direct"
    const val IPV6_TUN_ADDRESS = "fdfe:dcba:9876::1/126"
    internal val DNS_ACTION_FIELDS = setOf(
        "action", "server", "strategy", "disable_cache", "disable_optimistic_cache", "rewrite_ttl", "timeout",
        "client_subnet", "remove_client_subnet", "method", "no_drop", "rcode", "answer", "ns", "extra",
        "race", "speculative", "tag",
    )

    fun assemble(
        workspace: PolicyWorkspace,
        platform: EnginePlatform,
        options: PolicyAssemblyOptions = PolicyAssemblyOptions(),
    ): PolicyAssembledConfig = assemble(
        workspace,
        PolicyProgramCompiler.compile(
            workspace.saved, PolicyMigration.inventory(workspace.legacy),
            if (platform == EnginePlatform.WINDOWS) RoutePlatform.WINDOWS else RoutePlatform.ANDROID,
        ),
        platform, options,
    )

    fun assemble(
        workspace: PolicyWorkspace,
        program: PolicyProgram,
        platform: EnginePlatform,
        options: PolicyAssemblyOptions = PolicyAssemblyOptions(),
    ): PolicyAssembledConfig {
        if (!program.isValid) return invalid(program, program.errors.map { it.message })
        return try {
            PolicyWorkspaceCodec.validate(workspace)
            require(program.revision == workspace.saved.revision) { "Версия программы не совпадает с сохранённой схемой" }
            val underlayInterface = options.underlayInterface
            require(underlayInterface == null || underlayInterface.isNotBlank() && underlayInterface.none { it.isISOControl() }) {
                "Некорректное имя физического адаптера"
            }
            val endpoint = HealthEndpoint.saved(options.probeUrl)
                ?: throw AssemblyProblem("Нужен адрес HTTPS без логина, пароля и фрагмента")
            Builder(workspace, program, platform, options).build(endpoint.url)
        } catch (failure: AssemblyProblem) {
            invalid(program, listOf(UserText.of(failure, "Не удалось собрать схему")))
        } catch (_: Exception) {
            // JSON parsers can include raw credentials in their exception text.
            invalid(program, listOf("Не удалось собрать схему: проверь формат конфигов и параметры выхода"))
        }
    }

    private fun invalid(program: PolicyProgram, errors: List<String>) =
        PolicyAssembledConfig(PolicyDocuments("", "", "", ""), program, emptyList(), errors)

    private class Builder(
        private val workspace: PolicyWorkspace,
        private val program: PolicyProgram,
        private val platform: EnginePlatform,
        private val options: PolicyAssemblyOptions,
    ) {
        private val underlay = options.underlayInterface
        private val notes = linkedSetOf<String>()
        private val exits = PolicyExits(workspace, platform, options, notes)
        private val servers = PolicyDnsServers(platform, options.defaults, exits, workspace.saved.dns, notes)
        private val guardedOwner = program.rules.any {
            (it.protected || it.target.target == PolicyTarget.Block) && ownerPredicate(it.condition)
        }
        private val safeUnknownDns = guardedOwner && platform == EnginePlatform.ANDROID

        fun build(probeUrl: String): PolicyAssembledConfig {
            val rules = routePreamble()
            val dnsRules = PolicyDnsRules(servers, notes, safeUnknownDns)
            for (rule in program.rules) {
                val selected = exits.resolve(rule.target)
                rules += routeRule(rule, selected)
                dnsRules.append(rule, selected)
            }
            val policy = policy(rules, dnsRules.finish())
            val errors = DnsDependency.dangling(policy).map { "DNS: $it" }
            if (errors.isNotEmpty()) return invalid(program, errors)

            platformNotes()
            val ingress = PolicyNativeDocuments.ingress(platform, options.defaults, underlay)
            val combined = JsonObject(policy + mapOf("inbounds" to ingress.getValue("inbounds")))
            val physical = exits.exits
            val folders = exits.selectors
            val schedule = options.probeSchedule ?: ExpertProbeSchedule.fromHealth(workspace.saved.health)
            val manifest = PolicyNativeDocuments.manifest(physical, folders, guardedOwner, schedule, probeUrl)
            val documents = PolicyDocuments(combined.toString(), ingress.toString(), policy.toString(), manifest.toString())
            return PolicyAssembledConfig(documents, program, physical, emptyList(), notes.toList(), folders, probeUrl)
        }

        private fun platformNotes() {
            if (program.inactiveNodeIds.isNotEmpty()) {
                notes += "Ветки другой платформы сохранены, но не исполняются: ${program.inactiveNodeIds.size}."
            }
            if (program.inactiveProtections.isNotEmpty()) {
                notes += "Защита веток другой платформы здесь не действует. " +
                    "Добавь условия приложений текущего устройства: ${program.inactiveProtections.size}."
            }
            if (platform == EnginePlatform.ANDROID && program.unavailableExitProfileIds.isNotEmpty()) {
                notes += ExternalExitProfiles.ANDROID_INTERFACE_UNSUPPORTED
            }
        }

        private fun routePreamble(): MutableList<JsonObject> {
            val rules = mutableListOf<JsonObject>()
            // Reading a ClientHello acknowledges the local TCP handshake before an external
            // route is known. A transparent policy needs no payload to choose its only exit.
            val transparentDirect = program.rules.isNotEmpty() &&
                program.rules.all {
                    it.condition.isEmpty() && it.target.target == PolicyTarget.Direct && !it.protected && it.redirect == null
                }
            if (!transparentDirect) {
                rules += buildJsonObject {
                    put("action", "sniff")
                    put("timeout", ConfigAssembler.SNIFF_TIMEOUT)
                }
            }
            val ownerGuard = if (guardedOwner) {
                buildJsonObject {
                    val key = if (platform == EnginePlatform.ANDROID) "package_name_regex" else "process_path_regex"
                    put(key, JsonArray(listOf(JsonPrimitive(".+"))))
                    put("invert", true)
                    put("action", "reject")
                }
            } else {
                null
            }
            if (ownerGuard != null) {
                if (!safeUnknownDns) rules += ownerGuard
                notes += "Защита приложений включена: соединение блокируется, если не удалось определить его владельца."
            }
            rules += buildJsonObject {
                put("port", 53)
                put("action", "hijack-dns")
            }
            rules += buildJsonObject {
                put("protocol", "dns")
                put("action", "hijack-dns")
            }
            if (safeUnknownDns) rules += requireNotNull(ownerGuard)
            return rules
        }

        private fun policy(rules: List<JsonObject>, dnsRules: List<JsonObject>) = buildJsonObject {
            put("dns", dns(dnsRules))
            put("route", route(rules, dnsRules))
            put("outbounds", exits.compiled)
            putJsonObject("log") {
                put("level", "info")
                put("timestamp", true)
            }
        }

        private fun dns(dnsRules: List<JsonObject>) = buildJsonObject {
            put("servers", servers.servers)
            put("rules", JsonArray(dnsRules))
            put("final", DIRECT_DNS_TAG)
            // Windows can select different upstreams for the same name (NRPT/multiple adapters).
            // The OS keeps its own cache; never mix those answers in a generation-wide cache.
            if (platform == EnginePlatform.WINDOWS ||
                program.rules.any {
                    containsField(it.condition, setOf(ConnectionNetworkSelector.FIELD))
                }
            ) {
                put("disable_cache", true)
            }
            put("timeout", "30s")
            put("reverse_mapping", true)
        }

        private fun route(rules: List<JsonObject>, dnsRules: List<JsonObject>) = buildJsonObject {
            put("auto_detect_interface", platform == EnginePlatform.WINDOWS && underlay == null)
            underlay?.let { put("default_interface", it) }
            if (platform == EnginePlatform.WINDOWS) put("find_process", true)
            if (guardedOwner) put("lernet_owner_guard", if (platform == EnginePlatform.ANDROID) "package" else "process")
            if (safeUnknownDns) put("lernet_unknown_owner_dns_safe", true)
            put("default_domain_resolver", BOOTSTRAP_DNS_TAG)
            put("rules", JsonArray(rules))
            put("final", DIRECT_TAG)
            val sets = PolicyRuleSets.collect(program.rules.map { it.condition } + dnsRules, options.ruleSetDirectory)
            if (sets.isNotEmpty()) put("rule_set", JsonArray(sets))
        }

        private fun routeRule(rule: ProgramRule, resolution: Resolution): JsonObject = buildJsonObject {
            if (rule.protected && exits.mayDialDirect(resolution.tag)) {
                throw AssemblyProblem("Защищённый выход содержит прямой маршрут. Выбери конфиг без прямого выхода.")
            }
            rule.condition.forEach { (key, value) -> put(key, value) }
            put("lernet_node_ids", JsonArray(rule.nodeIds.map(::JsonPrimitive)))
            if (resolution.rejects(rule.protected)) {
                put("action", "reject")
            } else {
                put("action", "route")
                put("outbound", resolution.tag)
                put("lernet_protected", rule.protected)
                put(
                    "lernet_fallback",
                    if (fallbackOf(rule.target.target) == UnavailableFallback.DIRECT && !rule.protected) "direct" else "block"
                )
                rule.redirect?.address?.let { address ->
                    put(
                        "override_address",
                        PolicyDestinationAddress.normalize(address) ?: throw AssemblyProblem("Некорректный адрес перенаправления")
                    )
                }
                rule.redirect?.port?.let { put("override_port", it) }
            }
        }
    }

    private fun fallbackOf(target: PolicyTarget): UnavailableFallback = when (target) {
        is PolicyTarget.Profile -> target.fallback
        is PolicyTarget.Folder -> target.fallback
        PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel -> UnavailableFallback.BLOCK
    }

    fun validProbeUrl(raw: String): Boolean = HealthEndpoint.saved(raw) != null

    fun physicalTag(profileId: String, channelPath: List<String>, folderId: String? = null): String =
        "exit-" + digest(identity(profileId, channelPath) + folderId?.let { "folder:${it.length}:$it" }.orEmpty())

    internal fun identity(id: String, channelPath: List<String>): String =
        (listOf(id) + canonicalChannelPath(channelPath)).joinToString("") { "${it.length}:$it" }

    internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(24)
}

internal fun ownerPredicate(element: JsonElement): Boolean =
    containsField(element, setOf("package_name", "process_name", "process_path"))

internal fun containsField(element: JsonElement, keys: Set<String>): Boolean = when (element) {
    is JsonObject -> element.keys.any { it in keys } || element.values.any { containsField(it, keys) }
    is JsonArray -> element.any { containsField(it, keys) }
    is JsonPrimitive -> false
}
