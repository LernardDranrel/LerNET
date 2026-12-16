package app.lernet.routing.policy

import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyEditingTest {
    private val current = PolicyScope.Device
    private val scope = PolicyScope.Profile("vpn")
    private val service = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("private.example"))))
    private val assigned = PolicyTarget.Profile("vpn", routeScope = null)
    private val otherwise = PolicyNode("tail", target = assigned, otherwise = true)
    private val device = PolicyTree(current, listOf(otherwise), assigned)
    private val link = PolicyChannel("vpn-cable", "Office", current, PolicyTarget.Block)

    @Test fun movingOutOfProtectionPreservesTheLockAndMovingInClosesADirectFallback() {
        val secure = PolicyNode("restricted", conditions = service, target = PolicyTarget.Block, protected = true)
        val tree = device.copy(nodes = listOf(secure, otherwise))
        val inside = PolicyNode("item", "restricted", conditions = service, target = assigned)
        val removed = PolicyEditing.moveBranch(tree, inside, null)
        assertTrue(removed.protected)
        assertEquals(assigned, removed.target)
        val outside = inside.copy(
            parentId = null, detached = true,
            target = assigned.copy(fallback = UnavailableFallback.DIRECT)
        )
        val placed = PolicyEditing.moveBranch(tree, outside, secure.id)
        assertFalse(placed.detached)
        assertFalse(placed.protected)
        assertEquals(assigned, placed.target)
        assertSame(otherwise, PolicyEditing.moveBranch(tree, otherwise, secure.id))
    }

    @Test fun changingAnInactiveChildNeverRedirectsThePhysicalOtherwise() {
        for (inactive in listOf(PolicyNode("off", enabled = false), PolicyNode("parked", detached = true))) {
            val child = inactive.copy(parentId = otherwise.id, target = PolicyTarget.Block, conditions = service)
            val added = PolicyBranchEditing.putNode(device, child)
            assertEquals(otherwise, added.nodes.first { it.id == otherwise.id })
            assertEquals(listOf(child), added.nodes.filter { it.parentId == otherwise.id })
            assertEquals(assigned, added.defaultTarget)
            val attached = PolicyBranchEditing.putNode(added, child.copy(enabled = true, detached = false))
            assertEquals(assigned, attached.nodes.single { it.parentId == otherwise.id && it.otherwise }.target)
            val removed = PolicyBranchEditing.removeNode(attached, child.id)
            for (platform in RoutePlatform.entries) {
                val inventory = PolicyInventory(setOf("vpn"), emptyMap())
                for (tree in listOf(added, removed)) {
                    val program = PolicyProgramCompiler.compile(NetworkPolicy(device = tree), inventory, platform)
                    assertTrue(program.errors.toString(), program.isValid)
                    val path = PolicyFlowMatcher.preview(program, PolicySimulationInput(domain = "private.example"))
                    assertEquals(assigned, path.target?.target)
                }
            }
        }
    }

    @Test fun movingAnOtherwiseCannotModifyTheProposedParentAsASideEffect() {
        val other = PolicyNode("parent", conditions = service, target = assigned)
        val before = device.copy(nodes = listOf(other, otherwise.copy(sortIndex = 1)))
        val after = PolicyBranchEditing.putNode(before, otherwise.copy(parentId = other.id, enabled = false, detached = true))
        assertEquals(before, after)
    }

    @Test fun linkedExitsMaterialiseTheirOwnersOnceAndKeepExistingOrdering() {
        val original = NetworkPolicy(trees = listOf(PolicyTree(PolicyScope.Folder("unchanged"))))
        val owner = PolicyScope.Folder("new")
        val simple = PolicyEditing.putChannel(original, link.copy(owner = owner, target = assigned))
        assertEquals(listOf(PolicyScope.Folder("unchanged"), owner), simple.trees.map { it.scope })
        val created = PolicyEditing.putChannel(original, link.copy(owner = owner, target = assigned.copy(routeScope = scope)))
        assertEquals(original.device, created.device)
        assertEquals(listOf(PolicyScope.Folder("unchanged"), PolicyScope.Folder("new"), scope), created.trees.map { it.scope })
        assertEquals(PolicyTarget.CurrentExit, created.trees.last().defaultTarget)
        val more = PolicyEditing.putChannel(created, link.copy(id = "another"))
        val renamed = PolicyEditing.putChannel(more, created.channels.first().copy(name = "Work"))
        assertEquals(listOf("Work", "Office"), renamed.channels.map { it.name })
        assertSame(more.trees, renamed.trees)
    }

    @Test fun aProtectedLinkedTreeKeepsItsChannelsClosedToDirectAndRejectsAnIndirectLoop() {
        val otherScope = PolicyScope.Folder("other")
        val ownerTarget = PolicyTarget.Profile("vpn", routeScope = scope)
        val node = PolicyNode("guard", conditions = service, target = ownerTarget, protected = true)
        val local = link.copy(owner = scope, target = PolicyTarget.Folder("other"))
        val source = PolicyTree(scope, defaultTarget = PolicyTarget.Channel(link.id))
        val next = PolicyTree(otherScope, defaultTarget = PolicyTarget.CurrentExit)
        val policy = NetworkPolicy(device = PolicyTree(current, listOf(node)), trees = listOf(source, next), channels = listOf(local))
        val options = PolicyLinkRules(policy, otherScope)
        assertFalse(options.mayEnter(scope))
        assertFalse(options.mayEnter(otherScope))
        assertTrue(options.mayEnter(PolicyScope.Profile("third")))
        assertTrue(options.protected)
        assertTrue(PolicyChannelLinks(policy, link.id).protected)
        val discarded = policy.copy(device = PolicyTree(current, listOf(node.copy(detached = true))))
        assertFalse(PolicyLinkRules(discarded, otherScope).protected)
        assertFalse(PolicyChannelLinks(discarded, link.id).protected)
    }

    @Test fun indirectSourcesProtectTheirTerminalAndNeverOfferACycle() {
        val upstream = link.copy(id = "another", target = PolicyTarget.Channel(link.id))
        val middle = link.copy(id = "middle", target = PolicyTarget.Channel(upstream.id))
        val parent = PolicyNode("parent", conditions = service, target = PolicyTarget.Block, protected = true)
        val source = PolicyNode("child", parent.id, target = PolicyTarget.Channel(middle.id), otherwise = true)
        val policy = NetworkPolicy(device = PolicyTree(current, listOf(parent, source)), channels = listOf(link, upstream, middle))
        val wiring = PolicyChannelLinks(policy, link.id)
        assertEquals(upstream, wiring.inputs.single().channel)
        assertTrue(wiring.protected)
        for (id in listOf(link.id, upstream.id, middle.id)) {
            assertFalse(wiring.mayTarget(id))
            assertSame(policy, PolicyEditing.deleteChannel(policy, id))
        }
        assertTrue(wiring.mayTarget("unused"))
        val disabled = policy.copy(device = policy.device.copy(nodes = listOf(parent.copy(enabled = false), source)))
        val inactive = PolicyChannelLinks(disabled, middle.id)
        assertTrue(inactive.inputs.single().inactive)
        assertTrue(inactive.inputs.single().protected)
        assertFalse(inactive.protected)
        assertSame(disabled, PolicyEditing.deleteChannel(disabled, middle.id))
    }

    @Test fun mirroredDefaultIsCountedOnceAndUnmirroredDefaultStillPreventsDeletion() {
        val channel = PolicyTarget.Channel(link.id)
        val tail = otherwise.copy(target = channel)
        val tree = device.copy(nodes = listOf(tail), defaultTarget = channel)
        for (nodes in listOf(listOf(tail), emptyList(), listOf(otherwise))) {
            val policy = NetworkPolicy(device = tree.copy(nodes = nodes), channels = listOf(link))
            assertEquals(1, PolicyChannelLinks(policy, link.id).inputs.size)
            assertSame(policy, PolicyEditing.deleteChannel(policy, link.id))
        }
        val nested = PolicyBranchEditing.putNode(tree, PolicyNode("child", tail.id, conditions = service))
        val wired = NetworkPolicy(device = nested, channels = listOf(link))
        assertEquals(1, PolicyChannelLinks(wired, link.id).inputs.size)
        assertNotNull(PolicyChannelLinks(wired, link.id).inputs.single().branch)
    }
}
