package app.lernet.config.transfer

import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSchemeTest {
    @Test fun rejectAmbiguousVersionsOrTruncatedTextWithoutReportingAnyInputBytes() {
        val canonical = RouteScheme.vpn("Касса", emptyList(), emptyMap()).encode()
        val invalid = listOf(
            canonical.replace(Regex(""""version":\s*1,"""), ""),
            canonical.replace(""""version": 1""", """"version": 2, "version": 1"""),
            canonical.replace(""""version": 1""", """"version": "1""""),
            canonical.replace(""""title":""", """"unrelated": "fake-secret-do-not-echo", "title":"""),
            "invalid fake-secret-do-not-echo".repeat(12),
        )
        invalid.forEachIndexed { index, text ->
            val failure = assertThrows("unsafe scheme $index", IllegalArgumentException::class.java) { RouteScheme.decode(text) }
            assertFalse(failure.toString().contains("fake-secret"))
            assertNull(failure.cause)
        }
        assertEquals("Касса", RouteScheme.read(("\uFEFF" + canonical).byteInputStream()).title)
        val bytes = canonical.toByteArray()
        bytes[bytes.indexOfFirst { it < 0 }] = 0xff.toByte()
        assertThrows(IllegalArgumentException::class.java) { RouteScheme.read(bytes.inputStream()) }
    }

    @Test fun refuseOrphanCoordinatesAndDanglingChannelsAtPreview() {
        val point = PolicyCanvasPoint(2f, 3f)
        val invalid = RouteScheme.vpn("Повреждено", emptyList(), mapOf("pin:rule:unknown" to point))
        assertThrows(IllegalArgumentException::class.java) { invalid.encode() }
        val source = PolicyScope.Folder("source")
        val missing = PolicyTree(source, defaultTarget = PolicyTarget.Channel("other"))
        assertThrows(IllegalArgumentException::class.java) {
            RouteScheme.expert("База", missing, NetworkPolicy()).encode()
        }
    }

    @Test fun replacingAScopeReplacesItsChannelsButNeverChannelsFromADifferentScope() {
        val a = PolicyScope.Folder("a")
        val b = PolicyScope.Folder("b")
        val original = PolicyChannel("channel-a", "Основной", a, target = PolicyTarget.Direct)
        val old = PolicyChannel("channel-b", "Бывший", b, target = PolicyTarget.Block)
        val tree = PolicyTree(a, defaultTarget = PolicyTarget.Channel(original.id))
        val policy = NetworkPolicy(trees = listOf(tree, PolicyTree(b)), channels = listOf(original, old))
        val inventory = PolicyInventory(emptySet(), mapOf("a" to emptyList(), "b" to emptyList()))
        val next = RouteScheme.expert("Шаблон", tree, policy).forExpertScope(policy, b, inventory)
        assertEquals(listOf(original), next.channels.filter { it.owner == a })
        assertEquals(1, next.channels.count { it.owner == b })
        assertFalse(next.channels.any { it.id == old.id })
        assertEquals(next, RouteScheme.expert("Шаблон", tree, policy).forExpertScope(next, b, inventory))
    }

    @Test fun packetTransportRangesAndExclusionsSurviveBothSchemeFormats() {
        val conditions = RuleConditions(
            MatchJoin.AND,
            listOf(
                ConditionBlock(ConditionKind.NETWORK, listOf("tcp")),
                ConditionBlock(ConditionKind.PORT, listOf("443", "8443:8445", "!8444")),
            )
        )
        val rule = TransferRule("service", "home", sortIndex = 0, action = "PROXY", blocksJson = ConditionCodec.encode(conditions))
        val vpn = RouteScheme.decode(RouteScheme.vpn("VPN", listOf(rule), emptyMap()).encode())
            .forVpnOwner("grp_office").first.single()
        assertEquals(conditions, ConditionCodec.decodeStrict(vpn.blocksJson))
        assertTrue(vpn.domains.isEmpty() && vpn.ipCidrs.isEmpty())
        val scope = PolicyScope.Folder("a")
        val to = PolicyScope.Folder("b")
        val node = PolicyNode("service", conditions = conditions, target = PolicyTarget.CurrentExit, protected = true)
        val tree = PolicyTree(scope, listOf(node), defaultTarget = PolicyTarget.Block)
        val policy = NetworkPolicy(trees = listOf(tree))
        val inventory = PolicyInventory(emptySet(), mapOf("a" to emptyList(), "b" to emptyList()))
        val imported = RouteScheme.decode(RouteScheme.expert("Сервис", tree, policy).encode())
            .forExpertScope(policy, to, inventory).trees.single { it.scope == to }.nodes.single()
        assertEquals(conditions, imported.conditions)
        assertTrue(imported.protected)
    }

    @Test fun vpnFileAndCopyRemapEveryReferenceButKeepChannelsAndDetachedBranches() {
        val source = listOf(
            TransferRule("a", "office", sortIndex = 0, action = "PROXY", domains = listOf("office.example")),
            TransferRule("b", "office", "a", sortIndex = 1, action = "DIRECT", enabled = false),
            TransferRule("detached", "office", "orphan", sortIndex = 2, action = "BLOCK")
        )
        val position = PolicyCanvasPoint(30f, -10f)
        val document = RouteScheme.vpn(
            "Работа",
            source,
            listOf("node-root", "pin:rule:b", "rule:b", "pipe:Офис").associateWith { position }
        )
        val loaded = document.encode().byteInputStream().use(RouteScheme::read)
        val (rules, board) = loaded.forVpnOwner("grp_new")
        assertEquals(source.size, rules.size)
        assertTrue(rules.all { it.ownerId == "grp_new" && it.id !in source.map { s -> s.id } })
        assertEquals(rules.first().id, rules[1].parentId)
        assertEquals(listOf("office.example"), rules.first().domains)
        assertFalse(rules[1].enabled)
        assertEquals("orphan", rules.last().parentId)
        assertEquals(setOf("node-root", "rule:" + rules[1].id, "pin:rule:" + rules[1].id, "pipe:Офис"), board.keys)
        assertThrows(IllegalArgumentException::class.java) { RouteScheme.decode("{}") }
        assertThrows(IllegalArgumentException::class.java) {
            document.copy(rules = listOf(source.first().copy(ownerId = "grp_scheme", parentId = "a"))).encode()
        }
    }

    @Test fun expertFolderClonesItsChannelsOnceAndRejectsAnUnavailableExit() {
        val from = PolicyScope.Folder("a")
        val to = PolicyScope.Folder("b")
        val channel = PolicyChannel("office", "Офис", from, target = PolicyTarget.Direct)
        val position = PolicyCanvasPoint(87f, 260f)
        val tree = PolicyTree(
            from,
            defaultTarget = PolicyTarget.Channel(channel.id),
            positions = mapOf(PolicyCanvasKeys.channel(channel.id) to position)
        )
        val policy = NetworkPolicy(trees = listOf(tree), channels = listOf(channel))
        val inventory = PolicyInventory(emptySet(), mapOf("a" to emptyList(), "b" to emptyList()))
        val document = RouteScheme.decode(RouteScheme.expert("А", tree, policy).encode())
        val result = document.forExpertScope(policy, to, inventory)
        val copied = result.trees.single { it.scope == to }
        val newChannel = result.channels.single { it.owner == to }
        assertEquals(PolicyTarget.Channel(newChannel.id), copied.defaultTarget)
        assertEquals(position, copied.positions[PolicyCanvasKeys.channel(newChannel.id)])
        assertEquals(2, document.forExpertScope(result, to, inventory).channels.size)
        assertEquals(policy.trees.single(), result.trees.single { it.scope == from })
        assertThrows(IllegalArgumentException::class.java) {
            document.copy(tree = tree.copy(defaultTarget = PolicyTarget.Profile("missing"))).forExpertScope(policy, to, inventory)
        }
    }
}
