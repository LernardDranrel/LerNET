package app.lernet.ui.controls

import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildSchemeNavigationTest {
    private val device = PolicyScope.Device
    private val profile = PolicyScope.Profile("server")
    private val folder = PolicyScope.Folder("base")
    private val gone = PolicyScope.Profile("deleted")
    private val owners = PolicyOwners(listOf(PolicyOwner(folder, "База"), PolicyOwner(profile, "Связь", folder)), listOf(gone))

    @Test fun historicalOwnersRemainReadableButCannotBeOfferedAsCurrentExits() {
        assertTrue(gone in owners.scopes)
        val policy = NetworkPolicy()
        val targets = owners.targets(policy, device, PolicyLinkRules(policy, device))
        assertTrue(targets.none { (it.first as? PolicyTarget.Profile)?.id == gone.id })
        assertTrue(owners.childScopes(PolicyTarget.Profile(gone.id)).isEmpty())
        assertEquals(listOf(profile, folder), owners.childScopes(PolicyTarget.Profile(profile.id)))
    }

    @Test fun followingChannelsRequiresOneLiveOwnerOneTreeAndAnUnambiguousTerminal() {
        val parent = PolicyNode("a", target = PolicyTarget.Channel("a"))
        val first = PolicyChannel("a", "Первый", device, PolicyTarget.Channel("b"))
        val second = PolicyChannel("b", "Второй", device, PolicyTarget.Profile(profile.id, routeScope = folder))
        val tree = PolicyTree(device, listOf(parent))
        val valid = NetworkPolicy(device = tree, trees = listOf(PolicyTree(folder)), channels = listOf(first, second))
        fun link(test: NetworkPolicy) = owners.childScheme(test, test.device, parent)
        assertEquals(folder, link(valid))
        assertNull(link(valid.copy(trees = emptyList())))
        assertNull(link(valid.copy(channels = listOf(first, second, second))))
        assertNull(link(valid.copy(channels = listOf(first, second.copy(owner = profile)))))
        assertNull(link(valid.copy(channels = listOf(first, second.copy(target = first.target)))))
        assertNull(link(valid.copy(device = tree.copy(nodes = listOf(parent, PolicyNode("b", parentId = "a"))))))
        assertNull(link(valid.copy(channels = listOf(first, second.copy(target = PolicyTarget.Profile(gone.id, folder))))))
    }

    @Test fun aRepeatedBackCommandCannotPopTwoLevelsOrReturnToAnUnrelatedScope() {
        val history = SchemeTrail()
        val first = SchemeVisit(device, "work", folder, true)
        val second = SchemeVisit(folder, "video", profile, false)
        history.follow(first)
        history.follow(second)
        assertNull(history.parent(folder))
        assertEquals(second, history.parent(profile))
        assertTrue(history.back(second))
        assertFalse(history.back(second))
        assertEquals(second, history.returning)
        history.arrived(folder)
        assertNull(history.returning)
        assertEquals(first, history.parent(folder))
        history.clear()
        assertFalse(history.back(first))
    }
}
