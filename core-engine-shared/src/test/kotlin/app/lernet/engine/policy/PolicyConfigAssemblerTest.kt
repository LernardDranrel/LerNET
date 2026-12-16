package app.lernet.engine.policy

import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.config.transfer.TransferOutbound
import app.lernet.engine.compile.EnginePlatform
import app.lernet.routing.policy.DestinationRedirect
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyConfigAssemblerTest : PolicyAssemblyFixture() {
    @Test
    fun `visible otherwise keeps empty Direct transparent on both platforms`() {
        val policy = NetworkPolicy(device = PolicyBranchEditing.displayTree(PolicyTree(PolicyScope.Device)))
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(policy), platform)
            assertTrue(config.errors.toString(), config.isValid)
            assertFalse(rules(config).any { it["action"]?.jsonPrimitive?.content == "sniff" })
            assertTrue(rules(config).filter { it.containsKey("outbound") }.all { it["outbound"]?.jsonPrimitive?.content == "direct" })
        }
    }

    @Test
    fun `nested otherwise emits the same ordered routing trace and preserved physical exit on both platforms`() {
        var tree = PolicyBranchEditing.displayTree(PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile("de")))
        val outer = tree.nodes.single()
        tree = PolicyBranchEditing.putNode(tree, PolicyNode("local", outer.id, conditions = domain("local.example")))
        val remainder = tree.nodes.single { it.otherwise && it.parentId == outer.id }
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(NetworkPolicy(device = tree)), platform)
            assertTrue(config.errors.toString(), config.isValid)
            val traced = rules(config).filter { (it["lernet_node_ids"] as? JsonArray)?.isNotEmpty() == true }
            assertEquals(2, traced.size)
            assertEquals(JsonArray(listOf(JsonPrimitive(outer.id), JsonPrimitive("local"))), traced[0]["lernet_node_ids"])
            assertEquals("direct", traced[0]["outbound"]?.jsonPrimitive?.content)
            assertEquals(JsonArray(listOf(JsonPrimitive(outer.id), JsonPrimitive(remainder.id))), traced[1]["lernet_node_ids"])
            assertEquals(config.exits.single().tag, traced[1]["outbound"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `empty policy captures IPv4 and IPv6 but direct remains default on both platforms`() {
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(NetworkPolicy()), platform)
            assertTrue(config.errors.toString(), config.isValid)
            assertFalse(root(config.policyJson).containsKey("inbounds"))
            assertFalse(root(config.policyJson).containsKey("experimental"))
            val inbound = (root(config.ingressJson).getValue("inbounds") as JsonArray).single().jsonObject
            assertEquals(2, (inbound.getValue("address") as JsonArray).size)
            assertEquals("direct", rules(config).last().getValue("outbound").jsonPrimitive.content)
            assertFalse(rules(config).any { it["action"]?.jsonPrimitive?.content == "sniff" })
            assertFalse(rules(config).any { it.containsKey("ip_is_private") })
            assertEquals(platform == EnginePlatform.WINDOWS, inbound.getValue("strict_route").jsonPrimitive.content.toBoolean())
        }
    }

    @Test
    fun `profile tags do not collide and diagnostics never include credentials`() {
        val nodes = listOf(
            PolicyNode("one", conditions = domain("one.example"), target = PolicyTarget.Profile("de")),
            PolicyNode("two", sortIndex = 1, conditions = domain("two.example"), target = PolicyTarget.Profile("nl")),
        )
        val config = PolicyConfigAssembler.assemble(
            workspace(NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes))), EnginePlatform.WINDOWS
        )
        assertTrue(config.errors.toString(), config.isValid)
        assertTrue(rules(config).any { it["action"]?.jsonPrimitive?.content == "sniff" })
        assertEquals(2, config.exits.size)
        assertNotEquals(config.exits[0].tag, config.exits[1].tag)
        assertTrue(config.policyJson.contains("private-value"))
        assertFalse(config.toString().contains("private-value"))
        assertFalse(config.exitManifestJson.contains("private-value"))
    }

    @Test
    fun `explicit direct fallback is emitted only for unprotected routing and redirect belongs to rule`() {
        val node = PolicyNode(
            "redirect", conditions = domain("old.example"), target = PolicyTarget.Profile("de", fallback = UnavailableFallback.DIRECT),
            redirect = DestinationRedirect("new.example", 8443),
        )
        val config = PolicyConfigAssembler.assemble(
            workspace(NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node)))), EnginePlatform.WINDOWS
        )
        assertTrue(config.errors.toString(), config.isValid)
        val rule = rules(config).first { it["domain"] != null }
        assertEquals("direct", rule.getValue("lernet_fallback").jsonPrimitive.content)
        assertEquals("new.example", rule.getValue("override_address").jsonPrimitive.content)
        assertEquals("8443", rule.getValue("override_port").jsonPrimitive.content)
    }

    @Test
    fun `physical underlay defaults are dynamic and explicit profile interface stays bound`() {
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile("de")))
        val config = PolicyConfigAssembler.assemble(
            workspace(policy),
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(underlayInterface = "Wi-Fi"),
        )
        assertTrue(config.errors.toString(), config.isValid)
        val policyRoot = root(config.policyJson)
        assertTrue((policyRoot.getValue("outbounds") as JsonArray).all { !it.jsonObject.containsKey("bind_interface") })
        assertTrue(
            (policyRoot.getValue("dns").jsonObject.getValue("servers") as JsonArray).all {
                !it.jsonObject.containsKey("bind_interface")
            }
        )
        assertEquals("false", policyRoot.getValue("route").jsonObject.getValue("auto_detect_interface").jsonPrimitive.content)
        assertEquals("Wi-Fi", policyRoot.getValue("route").jsonObject.getValue("default_interface").jsonPrimitive.content)
        val ingressRoute = root(config.ingressJson).getValue("route").jsonObject
        assertEquals("Wi-Fi", ingressRoute.getValue("default_interface").jsonPrimitive.content)
        assertEquals("false", ingressRoute.getValue("auto_detect_interface").jsonPrimitive.content)
        val source = profile("de").let { profile ->
            profile.copy(
                outbounds = profile.outbounds.map { outbound ->
                    outbound.copy(
                        singBoxJson = JsonObject(
                            root(outbound.singBoxJson) +
                                ("bind_interface" to JsonPrimitive("Corporate VPN"))
                        ).toString()
                    )
                }
            )
        }
        val corporateWorkspace = workspace(policy).let { it.copy(legacy = it.legacy.copy(profiles = listOf(source, profile("nl")))) }
        val corporate = PolicyConfigAssembler.assemble(
            corporateWorkspace,
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(underlayInterface = "Wi-Fi"),
        )
        assertTrue(corporate.errors.toString(), corporate.isValid)
        val proxy = (root(corporate.policyJson).getValue("outbounds") as JsonArray).first {
            it.jsonObject["type"]?.jsonPrimitive?.content == "socks"
        }
        assertEquals("Corporate VPN", proxy.jsonObject.getValue("bind_interface").jsonPrimitive.content)
    }

    @Test
    fun `Windows ordinary direct preserves original destination routes without changing DNS bootstrap or profile sockets`() {
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(PolicyNode("profile", conditions = domain("one.example"), target = PolicyTarget.Profile("de")))
            )
        )
        val windows = PolicyConfigAssembler.assemble(
            workspace(policy),
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(underlayInterface = "Wi-Fi"),
        )
        assertTrue(windows.errors.toString(), windows.isValid)
        val outbounds = (root(windows.policyJson).getValue("outbounds") as JsonArray).map { it.jsonObject }
        assertEquals(
            listOf("direct"),
            outbounds.filter { it["lernet_system_route"]?.jsonPrimitive?.content == "true" }
                .map { it.getValue("tag").jsonPrimitive.content }
        )
        val bootstrap = (root(windows.policyJson).getValue("dns").jsonObject.getValue("servers") as JsonArray).first {
            it.jsonObject["tag"]?.jsonPrimitive?.content == PolicyConfigAssembler.BOOTSTRAP_DNS_TAG
        }.jsonObject
        assertFalse(bootstrap.containsKey("detour"))
        assertEquals("local", bootstrap.getValue("type").jsonPrimitive.content)
        assertFalse(bootstrap.containsKey("server"))
        val android = PolicyConfigAssembler.assemble(workspace(policy), EnginePlatform.ANDROID)
        assertTrue(android.errors.toString(), android.isValid)
        assertFalse(android.policyJson.contains("lernet_system_route"))
    }

    @Test
    fun `verified Windows interface is protected while Android retains it and blocks its branch`() {
        val corporate = ExternalExitProfiles.build(
            ExternalExitRequest(
                ExternalExitKind.CORPORATE_INTERFACE, "Corporate",
                binding =
                VerifiedInterfaceBinding("12345678-1234-5678-9abc-1234567890ab", "Corporate VPN", 17)
            ),
            "de", "de-out"
        )
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode(
                        "corporate", conditions = domain("company.example"),
                        target = PolicyTarget.Profile("de"), protected = true
                    )
                )
            )
        )
        val source = workspace(policy).let { it.copy(legacy = it.legacy.copy(profiles = listOf(corporate, profile("nl")))) }
        val windows = PolicyConfigAssembler.assemble(
            source,
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(underlayInterface = "Wi-Fi"),
        )
        assertTrue(windows.errors.toString(), windows.isValid)
        assertTrue(windows.policyJson.contains("lernet_interface"))
        assertEquals("route", rules(windows).first { "domain" in it }.getValue("action").jsonPrimitive.content)
        val android = PolicyConfigAssembler.assemble(source, EnginePlatform.ANDROID)
        assertTrue(android.errors.toString(), android.isValid)
        assertTrue("corporate" in android.program.inactiveNodeIds)
        assertTrue("de" in android.program.unavailableExitProfileIds)
        assertEquals("reject", rules(android).first { "domain" in it }.getValue("action").jsonPrimitive.content)
        assertFalse(android.policyJson.contains("lernet_interface"))
        assertTrue(android.notes.contains(ExternalExitProfiles.ANDROID_INTERFACE_UNSUPPORTED))
        assertEquals(corporate, source.legacy.profiles.first())
    }

    @Test
    fun `profile selected direct outbound cannot masquerade as a protected tunnel`() {
        val bundle = legacy.copy(
            profiles = legacy.profiles.map { candidate ->
                if (candidate.id == "de") {
                    candidate.copy(
                        outbounds = listOf(
                            TransferOutbound(
                                "de-out", "proxy", "direct",
                                """{"type":"direct","tag":"proxy"}"""
                            )
                        )
                    )
                } else {
                    candidate
                }
            }
        )
        val node = PolicyNode("protected", target = PolicyTarget.Profile("de"), protected = true)
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node)))
        val config = PolicyConfigAssembler.assemble(workspace(policy).copy(legacy = bundle), EnginePlatform.WINDOWS)
        assertFalse(config.isValid)
        assertTrue(config.errors.single().contains("прямой"))
        assertTrue(config.policyJson.isBlank())
    }
}
