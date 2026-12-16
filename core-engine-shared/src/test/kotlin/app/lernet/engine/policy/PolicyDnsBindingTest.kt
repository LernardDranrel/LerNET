package app.lernet.engine.policy

import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyDnsBindingTest : PolicyAssemblyFixture() {
    @Test
    fun `Expert system DNS ignores legacy public default on both platforms`() {
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(
                workspace(NetworkPolicy()),
                platform,
                PolicyAssemblyOptions(defaults = EngineDefaults(directDnsServer = "9.9.9.9")),
            )
            assertTrue(config.errors.toString(), config.isValid)
            val dns = root(config.policyJson).getValue("dns").jsonObject
            val servers = (dns.getValue("servers") as JsonArray).map { it.jsonObject }
            assertEquals(setOf("local"), servers.map { it.getValue("type").jsonPrimitive.content }.toSet())
            assertFalse(servers.any { it.containsKey("server") })
            assertEquals(PolicyConfigAssembler.DIRECT_DNS_TAG, dns.getValue("final").jsonPrimitive.content)
            assertFalse(config.policyJson.contains("9.9.9.9"))
            val inbound = (root(config.ingressJson).getValue("inbounds") as JsonArray).single().jsonObject
            if (platform == EnginePlatform.WINDOWS) {
                assertEquals("disabled", inbound.getValue("dns_mode").jsonPrimitive.content)
                assertTrue(servers.all { it["lernet_preserve_destination"]?.jsonPrimitive?.content == "true" })
                assertEquals("true", dns.getValue("disable_cache").jsonPrimitive.content)
            } else {
                assertFalse(config.policyJson.contains("lernet_preserve_destination"))
            }
        }
    }

    @Test
    fun `custom business DNS is explicit and never changes service bootstrap DNS`() {
        val policy = NetworkPolicy(
            dns = PolicyDnsSettings(
                PolicyDnsMode.CUSTOM, "10.0.0.53"
            )
        )
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(policy), platform)
            assertTrue(config.errors.toString(), config.isValid)
            val servers = (root(config.policyJson).getValue("dns").jsonObject.getValue("servers") as JsonArray)
                .map { it.jsonObject }.associateBy { it.getValue("tag").jsonPrimitive.content }
            assertEquals("10.0.0.53", servers.getValue(PolicyConfigAssembler.DIRECT_DNS_TAG).getValue("server").jsonPrimitive.content)
            assertEquals("local", servers.getValue(PolicyConfigAssembler.BOOTSTRAP_DNS_TAG).getValue("type").jsonPrimitive.content)
            assertFalse(servers.getValue(PolicyConfigAssembler.BOOTSTRAP_DNS_TAG).containsKey("server"))
        }
    }

    @Test
    fun `custom direct DNS cannot become the resolver for a protected VPN branch`() {
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode(
                        "protected", conditions = domain("private.example"),
                        target = PolicyTarget.Profile("de"), protected = true
                    )
                )
            ),
            dns = PolicyDnsSettings(PolicyDnsMode.CUSTOM, "10.0.0.53"),
        )
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(policy), platform)
            assertTrue(config.errors.toString(), config.isValid)
            val dns = root(config.policyJson).getValue("dns").jsonObject
            val protectedRule = (dns.getValue("rules") as JsonArray).first().jsonObject
            val selectedTag = protectedRule.getValue("server").jsonPrimitive.content
            assertNotEquals(PolicyConfigAssembler.DIRECT_DNS_TAG, selectedTag)
            assertNotEquals(PolicyConfigAssembler.BOOTSTRAP_DNS_TAG, selectedTag)
            val selected = (dns.getValue("servers") as JsonArray).map { it.jsonObject }
                .single { it["tag"]?.jsonPrimitive?.content == selectedTag }
            assertTrue(selected.containsKey("detour"))
        }
    }

    @Test fun generatedTunnelDnsFollowsTheChosenNetworkExitWithCustomOutboundTags() {
        val selected = PolicyNode(
            "travel",
            conditions = RuleConditions(
                blocks = listOf(
                    ConditionBlock(
                        ConditionKind.CONNECTION_NETWORK, connection = ConnectionNetworkSelector("cellular", simSlot = 2)
                    )
                )
            ),
            target = PolicyTarget.Profile("nl")
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(selected), PolicyTarget.Profile("de")))
        val profiles = legacy.profiles.map { profile ->
            val tagged = profile.outbounds.single().let {
                it.copy(tag = profile.id, singBoxJson = it.singBoxJson.replace("\"proxy\"", "\"${profile.id}\""))
            }
            profile.copy(dnsPolicy = "TUNNEL", outbounds = listOf(tagged))
        }
        val workspace = workspace(policy).copy(legacy = legacy.copy(profiles = profiles))
        for (platform in EnginePlatform.entries) {
            val built = PolicyConfigAssembler.assemble(workspace, platform)
            assertTrue(built.errors.toString(), built.isValid)
            val detours = root(built.policyJson).getValue("dns").jsonObject.getValue("servers").jsonArray
                .mapNotNull { it.jsonObject["detour"]?.jsonPrimitive?.content }.toSet()
            assertTrue(detours.containsAll(built.exits.map { it.tag }))
        }
    }

    @Test
    fun `protected DNS resolver detours through exit and unavailable target rejects`() {
        val node = PolicyNode("secret", conditions = domain("secret.example"), target = PolicyTarget.Profile("de"), protected = true)
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node)))
        val config = PolicyConfigAssembler.assemble(workspace(policy), EnginePlatform.ANDROID)
        assertTrue(config.errors.toString(), config.isValid)
        val dns = root(config.policyJson).getValue("dns").jsonObject
        val dnsRule = (dns.getValue("rules") as JsonArray).first().jsonObject
        val serverTag = dnsRule.getValue("server").jsonPrimitive.content
        val server = (dns.getValue("servers") as JsonArray).map { it.jsonObject }.single { it["tag"]?.jsonPrimitive?.content == serverTag }
        assertEquals(config.exits.single().tag, server.getValue("detour").jsonPrimitive.content)
        val unavailable = PolicyConfigAssembler.assemble(
            workspace(policy),
            EnginePlatform.ANDROID,
            PolicyAssemblyOptions(unavailableProfileIds = setOf("de")),
        )
        assertTrue(unavailable.errors.toString(), unavailable.isValid)
        assertEquals("reject", rules(unavailable).first { it["domain"] != null }.getValue("action").jsonPrimitive.content)
        assertFalse(unavailable.exitManifestJson.contains("private-value"))
    }

    @Test
    fun `HTTP protected DNS defaults to TCP and explicit UDP is rejected before publication`() {
        val http = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.HTTP, "HTTP", "proxy.invalid", 8080), "de", "de-out")
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(PolicyNode("secure", target = PolicyTarget.Profile("de"), protected = true))
            )
        )
        val source = workspace(policy).let { it.copy(legacy = it.legacy.copy(profiles = listOf(http, profile("nl")))) }
        val config = PolicyConfigAssembler.assemble(source, EnginePlatform.WINDOWS)
        assertTrue(config.errors.toString(), config.isValid)
        val protectedDns = (root(config.policyJson).getValue("dns").jsonObject.getValue("servers") as JsonArray)
            .map { it.jsonObject }.filter { "detour" in it }
        assertTrue(protectedDns.isNotEmpty())
        assertTrue(protectedDns.all { it.getValue("type").jsonPrimitive.content == "tcp" })
        val explicit = http.copy(
            dnsPolicy = "PROFILE",
            dnsJson = """
            {"servers":[{"type":"udp","tag":"remote","server":"1.1.1.1","detour":"proxy"}],"final":"remote"}
            """.trimIndent()
        )
        val invalid = PolicyConfigAssembler.assemble(
            source.copy(legacy = source.legacy.copy(profiles = listOf(explicit, profile("nl")))),
            EnginePlatform.WINDOWS
        )
        assertFalse(invalid.isValid)
        assertTrue(invalid.dnsSafetyErrors.single().contains("только TCP"))
        assertTrue(invalid.policyJson.isEmpty())
    }

    @Test
    fun `Windows system profile DNS is supported but explicit DHCP binding remains rejected`() {
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(PolicyNode("profile", target = PolicyTarget.Profile("de")))
            )
        )
        listOf(
            """{"servers":[{"type":"local","tag":"system"}],"final":"system"}""",
            """{"servers":[{"type":"udp","tag":"remote","server":"1.1.1.1"},{"type":"dhcp","tag":"system","interface":"Wi-Fi"}],
                "rules":[{"domain_suffix":["company.example"],"server":"system"}],"final":"remote"}""",
            """{"servers":[{"type":"https","tag":"remote","server":"dns.example","domain_resolver":"system"},
                {"type":"local","tag":"system"}],"final":"remote"}""",
        ).forEach { raw ->
            val source = workspace(policy).let {
                it.copy(
                    legacy = it.legacy.copy(
                        profiles = listOf(
                            profile("de").copy(
                                dnsPolicy = "PROFILE", dnsJson = raw
                            ),
                            profile("nl")
                        )
                    )
                )
            }
            val config = PolicyConfigAssembler.assemble(source, EnginePlatform.WINDOWS)
            if (raw.contains("dhcp")) {
                assertFalse(config.isValid)
                assertTrue(config.dnsSafetyErrors.single().contains("DHCP"))
                assertTrue(config.policyJson.isEmpty())
            } else {
                assertTrue(config.errors.toString(), config.isValid)
                assertTrue(config.policyJson.contains("lernet_preserve_destination"))
                val ingress = (root(config.ingressJson).getValue("inbounds") as JsonArray).single().jsonObject
                assertEquals("disabled", ingress.getValue("dns_mode").jsonPrimitive.content)
            }
        }
    }

    @Test
    fun `Windows profile DNS helpers use original network without public substitution`() {
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(PolicyNode("profile", target = PolicyTarget.Profile("de")))
            )
        )
        listOf(
            """{"servers":[{"type":"https","tag":"remote","server":"dns.example"}],"final":"remote"}""",
            """{"servers":[{"type":"udp","tag":"remote","server":"1.1.1.1"},{"type":"local","tag":"local"}],"final":"remote"}""",
        ).forEach { raw ->
            val source = workspace(policy).let {
                it.copy(
                    legacy = it.legacy.copy(
                        profiles = listOf(
                            profile("de").copy(
                                dnsPolicy = "PROFILE", dnsJson = raw
                            ),
                            profile("nl")
                        )
                    )
                )
            }
            val config = PolicyConfigAssembler.assemble(source, EnginePlatform.WINDOWS)
            assertTrue(config.errors.toString(), config.isValid)
            val dns = root(config.policyJson).getValue("dns").jsonObject
            val servers = (dns.getValue("servers") as JsonArray).map { it.jsonObject }
            assertFalse(servers.any { it["type"]?.jsonPrimitive?.content == "dhcp" })
            val remote = servers.first {
                it["server"]?.jsonPrimitive?.content in setOf("dns.example", "1.1.1.1") &&
                    it.containsKey("domain_resolver")
            }
            val helper = servers.single { it["tag"] == remote["domain_resolver"] }
            assertEquals("local", helper.getValue("type").jsonPrimitive.content)
            assertFalse(helper.containsKey("server"))
            assertEquals("true", helper.getValue("lernet_preserve_destination").jsonPrimitive.content)
        }
    }

    @Test
    fun `ordinary DNS groups remap ordered member tags and preserve selection settings`() {
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(PolicyNode("profile", target = PolicyTarget.Profile("de")))
            )
        )
        val dns = """{
            "servers":[{"type":"tcp","tag":"first","server":"1.1.1.1"},
                {"type":"tcp","tag":"second","server":"8.8.8.8"},
                {"type":"group","tag":"team","servers":["second","first"],"mode":"fastest","error_ttl":"2m","win_ttl":"5m"}],
            "final":"team"
        }"""
        val source = workspace(policy).let {
            it.copy(
                legacy = it.legacy.copy(
                    profiles = listOf(
                        profile("de").copy(dnsPolicy = "PROFILE", dnsJson = dns), profile("nl")
                    )
                )
            )
        }
        val config = PolicyConfigAssembler.assemble(source, EnginePlatform.WINDOWS)
        assertTrue(config.errors.toString(), config.isValid)
        val servers = (root(config.policyJson).getValue("dns").jsonObject.getValue("servers") as JsonArray)
            .map { it.jsonObject }.associateBy { it.getValue("tag").jsonPrimitive.content }
        val group = servers.values.single { it["type"]?.jsonPrimitive?.content == "group" }
        val memberAddresses = (group.getValue("servers") as JsonArray).map {
            servers.getValue(it.jsonPrimitive.content).getValue("server").jsonPrimitive.content
        }
        assertEquals(listOf("8.8.8.8", "1.1.1.1"), memberAddresses)
        assertEquals("fastest", group.getValue("mode").jsonPrimitive.content)
        assertEquals("2m", group.getValue("error_ttl").jsonPrimitive.content)
        assertEquals("5m", group.getValue("win_ttl").jsonPrimitive.content)
        assertEquals(dns, source.legacy.profiles.first().dnsJson)
    }

    @Test
    fun `DNS groups reject missing members and mixed resolver cycles before publication`() {
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(PolicyNode("profile", target = PolicyTarget.Profile("de")))
            )
        )
        listOf(
            """{"servers":[{"type":"group","tag":"team","servers":["missing"]}],"final":"team"}""",
            """{"servers":[{"type":"group","tag":"team","servers":["team"]}],"final":"team"}""",
            """{"servers":[{"type":"group","tag":"team","servers":["remote"]},
                {"type":"https","tag":"remote","server":"dns.example","domain_resolver":"team"}],"final":"team"}""",
        ).forEach { dns ->
            val source = workspace(policy).let {
                it.copy(
                    legacy = it.legacy.copy(
                        profiles = listOf(
                            profile("de").copy(dnsPolicy = "PROFILE", dnsJson = dns), profile("nl")
                        )
                    )
                )
            }
            val config = PolicyConfigAssembler.assemble(source, EnginePlatform.WINDOWS)
            assertFalse(config.isValid)
            assertTrue(config.dnsSafetyErrors.single().contains("групп"))
            assertTrue(config.policyJson.isEmpty())
        }
    }

    @Test
    fun `profile DNS rules keep scoped priority and protected local overrides cannot leak`() {
        val dns = """{"servers":[{"type":"udp","tag":"remote","server":"9.9.9.9","detour":"proxy"},
            {"type":"local","tag":"os"}],"final":"remote",
            "rules":[{"domain":["inside.example"],"server":"os"}]}
        """.trimIndent()
        val bundle = legacy.copy(
            profiles = legacy.profiles.map {
                if (it.id == "de") it.copy(dnsPolicy = "PROFILE", dnsJson = dns) else it
            }
        )
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode("secret", conditions = domain("*.example"), target = PolicyTarget.Profile("de"), protected = true),
                )
            )
        )
        val config = PolicyConfigAssembler.assemble(workspace(policy).copy(legacy = bundle), EnginePlatform.ANDROID)
        assertTrue(config.errors.toString(), config.isValid)
        val dnsRoot = root(config.policyJson).getValue("dns").jsonObject
        val override = (dnsRoot.getValue("rules") as JsonArray).first().jsonObject
        assertEquals("and", override.getValue("mode").jsonPrimitive.content)
        assertTrue(override.toString().contains("inside.example"))
        val serverTag = override.getValue("server").jsonPrimitive.content
        val server = (dnsRoot.getValue("servers") as JsonArray).map { it.jsonObject }.single {
            it["tag"]?.jsonPrimitive?.content == serverTag
        }
        assertEquals("udp", server.getValue("type").jsonPrimitive.content)
        assertEquals(config.exits.single().tag, server.getValue("detour").jsonPrimitive.content)
    }

    @Test
    fun `dynamic folder does not silently choose different candidate DNS policy`() {
        val dns = """{"servers":[{"type":"udp","tag":"custom","server":"9.9.9.9"}],"final":"custom"}"""
        val bundle = legacy.copy(
            profiles = legacy.profiles.map {
                if (it.id == "de") it.copy(dnsPolicy = "PROFILE", dnsJson = dns) else it
            }
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Folder("eu", routeScope = null)))
        val config = PolicyConfigAssembler.assemble(workspace(policy).copy(legacy = bundle), EnginePlatform.WINDOWS)
        assertFalse(config.isValid)
        assertTrue(config.errors.single().startsWith("DNS:"))
        assertTrue(config.policyJson.isEmpty())
    }

    @Test
    fun `modern profile DNS query matcher does not inherit legacy ipv4 strategy from normalization`() {
        val dns = """{"servers":[{"type":"udp","tag":"remote","server":"9.9.9.9","detour":"proxy"}],
            "final":"remote","rules":[{"query_type":"AAAA","action":"reject"}]}
        """.trimIndent()
        val bundle = legacy.copy(
            profiles = legacy.profiles.map {
                if (it.id == "de") it.copy(dnsPolicy = "PROFILE", dnsJson = dns) else it
            }
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile("de")))
        val config = PolicyConfigAssembler.assemble(workspace(policy).copy(legacy = bundle), EnginePlatform.WINDOWS)
        assertTrue(config.errors.toString(), config.isValid)
        val dnsRoot = root(config.policyJson).getValue("dns").jsonObject
        val dnsRules = (dnsRoot.getValue("rules") as JsonArray).map { it.jsonObject }
        assertTrue(dnsRules.any { it["query_type"]?.jsonPrimitive?.content == "AAAA" })
        assertFalse(dnsRules.any { it.containsKey("strategy") })
    }
}
