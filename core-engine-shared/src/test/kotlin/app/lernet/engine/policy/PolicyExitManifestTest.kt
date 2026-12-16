package app.lernet.engine.policy

import app.lernet.engine.compile.EnginePlatform
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.ProfileExitPolicy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyExitManifestTest : PolicyAssemblyFixture() {
    @Test
    fun `shared channel uses same physical outbound while another identity isolates it`() {
        val nodes = listOf(
            PolicyNode("a", conditions = domain("a.example"), target = PolicyTarget.Channel("first")),
            PolicyNode("b", sortIndex = 1, conditions = domain("b.example"), target = PolicyTarget.Channel("first")),
            PolicyNode("c", sortIndex = 2, conditions = domain("c.example"), target = PolicyTarget.Channel("second")),
        )
        val first = PolicyChannel(
            "first", "Same name", PolicyScope.Device,
            PolicyTarget.Profile("de"), ExitLifecyclePolicy(coldStart = true)
        )
        val config = PolicyConfigAssembler.assemble(
            workspace(NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes), channels = listOf(first, first.copy(id = "second")))),
            EnginePlatform.ANDROID,
        )
        assertTrue(config.errors.toString(), config.isValid)
        assertEquals(2, config.exits.size)
        val routed = rules(config).filter { it["domain"] != null }
        assertEquals(routed[0]["outbound"], routed[1]["outbound"])
        assertNotEquals(routed[0]["outbound"], routed[2]["outbound"])
        assertTrue(config.exits.all { it.lifecycle.coldStart })
    }

    @Test
    fun `ancestor channels converge into one final channel exit and lifecycle on both platforms`() {
        val finalLifecycle = ExitLifecyclePolicy(coldStart = true, idleTimeoutMs = 42_000)
        val nodes = listOf(
            PolicyNode("a", conditions = domain("a.example"), target = PolicyTarget.Channel("ancestor-a")),
            PolicyNode("b", sortIndex = 1, conditions = domain("b.example"), target = PolicyTarget.Channel("ancestor-b")),
        )
        val shared = PolicyChannel("shared", "Shared", PolicyScope.Device, PolicyTarget.Profile("de"), finalLifecycle)
        val channels = listOf(
            PolicyChannel("ancestor-a", "First", PolicyScope.Device, PolicyTarget.Channel(shared.id)),
            PolicyChannel("ancestor-b", "Second", PolicyScope.Device, PolicyTarget.Channel(shared.id)),
            shared,
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes), channels = channels)
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(policy), platform)
            assertTrue(config.errors.toString(), config.isValid)
            val exit = config.exits.single()
            assertEquals(listOf(shared.id), exit.channelPath)
            assertEquals(finalLifecycle, exit.lifecycle)
            assertEquals(ExpertExitKey("de", shared.id), exit.key)
            val routed = rules(config).filter { (it["lernet_node_ids"] as? JsonArray)?.isNotEmpty() == true }
            assertEquals(2, routed.size)
            assertEquals(
                setOf(exit.tag),
                routed.map { it.getValue("outbound").jsonPrimitive.content }.toSet()
            )
            assertEquals(
                listOf(listOf("ancestor-a", shared.id), listOf("ancestor-b", shared.id)),
                config.program.rules.filter { it.nodeIds.isNotEmpty() }.map { it.target.channelPath }
            )
            val manifestExit = (root(config.exitManifestJson).getValue("exits") as JsonArray).single().jsonObject
            assertEquals(JsonArray(listOf(JsonPrimitive(shared.id))), manifestExit.getValue("channel_path"))
            assertEquals(
                PolicyConfigAssembler.physicalTag("de", listOf("ancestor-a", shared.id)),
                PolicyConfigAssembler.physicalTag("de", listOf("ancestor-b", shared.id))
            )
        }
    }

    @Test
    fun `same channel name in distinct owners remains distinct physical exits`() {
        val scope = PolicyScope.Profile("de")
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode("device", conditions = domain("a.example"), target = PolicyTarget.Channel("device-channel")),
                    PolicyNode("profile", sortIndex = 1, conditions = domain("b.example"), target = PolicyTarget.Profile("de", scope))
                )
            ),
            trees = listOf(PolicyTree(scope, defaultTarget = PolicyTarget.Channel("profile-channel"))),
            channels = listOf(
                PolicyChannel("device-channel", "Shared", PolicyScope.Device, PolicyTarget.Profile("de")),
                PolicyChannel("profile-channel", "Shared", scope, PolicyTarget.CurrentExit)
            ),
        )
        val config = PolicyConfigAssembler.assemble(workspace(policy), EnginePlatform.WINDOWS)
        assertTrue(config.errors.toString(), config.isValid)
        assertEquals(2, config.exits.size)
        assertEquals(2, config.exits.map { it.tag }.distinct().size)
        assertEquals(setOf("device-channel", "profile-channel"), config.exits.map { it.key.channelId }.toSet())
    }

    @Test
    fun `shared current exit retains terminal profile and folder identity`() {
        val scope = PolicyScope.Folder("eu")
        val nodes = listOf(
            PolicyNode("de", conditions = domain("de.example"), target = PolicyTarget.Profile("de", scope)),
            PolicyNode("nl", sortIndex = 1, conditions = domain("nl.example"), target = PolicyTarget.Profile("nl", scope)),
            PolicyNode("folder", sortIndex = 2, conditions = domain("folder.example"), target = PolicyTarget.Folder("eu", scope)),
        )
        val shared = PolicyChannel("shared", "Shared", scope, lifecycle = ExitLifecyclePolicy(coldStart = true))
        val policy = NetworkPolicy(
            device = PolicyTree(PolicyScope.Device, nodes),
            trees = listOf(PolicyTree(scope, defaultTarget = PolicyTarget.Channel(shared.id))),
            channels = listOf(shared),
        )
        val config = PolicyConfigAssembler.assemble(workspace(policy), EnginePlatform.WINDOWS)
        assertTrue(config.errors.toString(), config.isValid)
        assertEquals(4, config.exits.size)
        assertEquals(4, config.exits.map { it.tag }.distinct().size)
        assertTrue(config.exits.all { it.channelPath == listOf(shared.id) && it.lifecycle == shared.lifecycle })
        assertEquals(
            setOf(
                ExpertExitKey("de", shared.id), ExpertExitKey("nl", shared.id),
                ExpertExitKey("de", shared.id, folderId = "eu"), ExpertExitKey("nl", shared.id, folderId = "eu")
            ),
            config.exitTags.keys
        )
        assertEquals(listOf(shared.id), config.folders.single().channelPath)
        assertNotEquals(
            PolicyConfigAssembler.physicalTag("de", listOf(shared.id), "eu"),
            PolicyConfigAssembler.physicalTag("de", listOf(shared.id), "another-folder")
        )
    }

    @Test
    fun `folder first flow gate retains all candidates and real selection policy`() {
        val tree = PolicyTree(PolicyScope.Folder("eu"), defaultTarget = PolicyTarget.CurrentExit)
        val policy = NetworkPolicy(
            device = PolicyTree(PolicyScope.Device, listOf(PolicyNode("folder", target = PolicyTarget.Folder("eu")))),
            trees = listOf(tree),
            folderPolicies = listOf(FolderPolicy("eu", FolderSelection.STABLE, "nl", autoSwap = true)),
        )
        val config = PolicyConfigAssembler.assemble(workspace(policy), EnginePlatform.WINDOWS)
        assertTrue(config.errors.toString(), config.isValid)
        assertEquals(2, config.exits.size)
        val folder = config.folders.single()
        assertEquals(2, folder.candidateTags.size)
        val manifest = (root(config.exitManifestJson).getValue("folders") as JsonArray).single().jsonObject
        assertEquals("preferred", manifest.getValue("selection").jsonPrimitive.content)
        // «Самый быстрый» removed: stable strategy, backups still checked always.
        assertEquals("stable", manifest.getValue("strategy").jsonPrimitive.content)
        assertTrue("min_gain_ms" !in manifest)
        assertEquals("true", manifest.getValue("backup_checks").jsonPrimitive.content)
        assertEquals("true", manifest.getValue("auto_swap").jsonPrimitive.content)
        assertTrue(rules(config).any { it["outbound"]?.jsonPrimitive?.content == folder.tag })
    }

    @Test
    fun `ordinary profile and folder lifecycle settings have separate physical identities`() {
        val standaloneLife = ExitLifecyclePolicy(coldStart = true, idleTimeoutMs = 60_000)
        val folderLife = ExitLifecyclePolicy(coldStart = false, idleTimeoutMs = 120_000)
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode("standalone", conditions = domain("a.example"), target = PolicyTarget.Profile("de")),
                    PolicyNode(
                        "folder", sortIndex = 1, conditions = domain("b.example"),
                        target = PolicyTarget.Folder("eu", routeScope = null)
                    ),
                )
            ),
            profilePolicies = listOf(ProfileExitPolicy("de", standaloneLife)),
            folderPolicies = listOf(FolderPolicy("eu", lifecycle = folderLife)),
        )
        val schedule = ExpertProbeSchedule(2_000, 6_000, 3_000, 30_000, 3)
        val config = PolicyConfigAssembler.assemble(
            workspace(policy),
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(probeSchedule = schedule),
        )
        assertTrue(config.errors.toString(), config.isValid)
        val exits = config.exits.filter { it.profileId == "de" }
        assertEquals(2, exits.size)
        assertNotEquals(exits[0].key, exits[1].key)
        assertEquals(standaloneLife, exits.single { it.folderId == null }.lifecycle)
        assertEquals(folderLife, exits.single { it.folderId == "eu" }.lifecycle)
        val folderManifest = (root(config.exitManifestJson).getValue("folders") as JsonArray).single().jsonObject
        assertEquals("3000", folderManifest.getValue("active_probe_timeout_ms").jsonPrimitive.content)
        assertEquals("2000", folderManifest.getValue("probe_min_interval_ms").jsonPrimitive.content)
        assertEquals("3", folderManifest.getValue("failed_checks_before_recovery").jsonPrimitive.content)
        for (platform in listOf(EnginePlatform.ANDROID, EnginePlatform.WINDOWS)) {
            val ordinary = PolicyConfigAssembler.assemble(workspace(policy.copy(folderPolicies = emptyList())), platform)
            assertTrue(ordinary.errors.toString(), ordinary.isValid)
            val actual = ordinary.exits.filter { it.profileId == "de" }
            assertEquals(standaloneLife, actual.single { it.folderId == null }.lifecycle)
            assertEquals(FolderPolicy("eu").lifecycle, actual.single { it.folderId == "eu" }.lifecycle)
        }
    }

    @Test
    fun `saved active health config reaches standalone gates and folders while explicit schedule overrides it`() {
        val health = PolicyHealthSettings(2_000, 5_000, 3_000, 3)
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode("standalone", conditions = domain("a.example"), target = PolicyTarget.Profile("de")),
                    PolicyNode("folder", sortIndex = 1, conditions = domain("b.example"), target = PolicyTarget.Folder("eu", null))
                )
            ),
            health = health,
        )
        EnginePlatform.entries.forEach { platform ->
            val config = PolicyConfigAssembler.assemble(workspace(policy), platform)
            assertTrue(config.errors.toString(), config.isValid)
            assertTrue(config.exits.any { it.folderId == null })
            val manifest = root(config.exitManifestJson)
            val expected = root(
                """{"probe_min_interval_ms":2000,"probe_max_interval_ms":5000,
                    "active_probe_timeout_ms":3000,"failed_checks_before_recovery":3}
                """.trimIndent()
            )
            assertEquals(expected, manifest.getValue("health"))
            val folder = (manifest.getValue("folders") as JsonArray).single().jsonObject
            expected.forEach { (key, value) -> assertEquals(value, folder.getValue(key)) }
            assertEquals("30000", folder.getValue("probe_timeout_ms").jsonPrimitive.content)
        }
        val override = ExpertProbeSchedule(1_000, 4_000, 2_000, 30_000, 4)
        val config = PolicyConfigAssembler.assemble(
            workspace(policy),
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(probeSchedule = override),
        )
        assertTrue(config.errors.toString(), config.isValid)
        val manifest = root(config.exitManifestJson)
        val actual = manifest.getValue("health").jsonObject
        assertEquals("1000", actual.getValue("probe_min_interval_ms").jsonPrimitive.content)
        assertEquals("4000", actual.getValue("probe_max_interval_ms").jsonPrimitive.content)
        assertEquals("2000", actual.getValue("active_probe_timeout_ms").jsonPrimitive.content)
        assertEquals("4", actual.getValue("failed_checks_before_recovery").jsonPrimitive.content)
        val folder = (manifest.getValue("folders") as JsonArray).single().jsonObject
        actual.forEach { (key, value) -> assertEquals(value, folder.getValue(key)) }
        assertEquals(health, policy.health)
    }

    @Test
    fun `custom HTTPS health URL reaches native manifest and credentials in URL are rejected`() {
        val valid = PolicyConfigAssembler.assemble(
            workspace(NetworkPolicy()),
            EnginePlatform.WINDOWS,
            PolicyAssemblyOptions(probeUrl = "https://health.example/status?small=1"),
        )
        assertTrue(valid.errors.toString(), valid.isValid)
        assertEquals("https://health.example/status?small=1", root(valid.exitManifestJson).getValue("probe_url").jsonPrimitive.content)
        assertEquals(valid.probeUrl, root(valid.exitManifestJson).getValue("probe_url").jsonPrimitive.content)
        assertFalse(valid.toString().contains("health.example"))
        val mobile = PolicyConfigAssembler.assemble(
            workspace(NetworkPolicy()),
            EnginePlatform.ANDROID,
            PolicyAssemblyOptions(probeUrl = "https://пример.рф:8443/path"),
        )
        assertTrue(mobile.errors.toString(), mobile.isValid)
        assertEquals("https://xn--e1afmkfd.xn--p1ai:8443/path", mobile.probeUrl)
        assertEquals(mobile.probeUrl, root(mobile.exitManifestJson).getValue("probe_url").jsonPrimitive.content)
        listOf("http://health.example", "https://user:password@health.example", "https://health.example/#fragment").forEach { url ->
            val invalid = PolicyConfigAssembler.assemble(
                workspace(NetworkPolicy()),
                EnginePlatform.WINDOWS,
                PolicyAssemblyOptions(probeUrl = url),
            )
            assertFalse(invalid.isValid)
            assertFalse(invalid.errors.toString().contains("password"))
        }
    }
}
