package app.lernet.config.transfer

import app.lernet.routing.policy.*
import org.junit.Assert.*
import org.junit.Test

class RouteSchemeTest {
    @Test fun vpnFileAndCopyRemapEveryReferenceButKeepChannelsAndDetachedBranches() {
        val source = listOf(TransferRule("a", "office", sortIndex = 0, action = "PROXY", domains = listOf("office.example")),
            TransferRule("b", "office", "a", sortIndex = 1, action = "DIRECT", enabled = false),
            TransferRule("detached", "office", "orphan", sortIndex = 2, action = "BLOCK"))
        val position = PolicyCanvasPoint(30f, -10f)
        val document = RouteScheme.vpn("Работа", source, listOf("node-root", "pin:rule:b", "rule:b", "pipe:Офис").associateWith { position })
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
        assertThrows(IllegalArgumentException::class.java) { document.copy(rules = listOf(source.first().copy(ownerId = "grp_scheme", parentId = "a"))).encode() }
    }

    @Test fun expertFolderClonesItsChannelsOnceAndRejectsAnUnavailableExit() {
        val from = PolicyScope.Folder("a")
        val to = PolicyScope.Folder("b")
        val channel = PolicyChannel("office", "Офис", from, target = PolicyTarget.Direct)
        val position = PolicyCanvasPoint(87f, 260f)
        val tree = PolicyTree(from, defaultTarget = PolicyTarget.Channel(channel.id), positions = mapOf(PolicyCanvasKeys.channel(channel.id) to position))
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
