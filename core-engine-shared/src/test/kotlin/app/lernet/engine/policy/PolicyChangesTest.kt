package app.lernet.engine.policy

import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.DestinationRedirect
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.routing.policy.UnavailableFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyChangesTest {
    private val rule = PolicyNode(
        "a", title = "Видео", protected = true, target = PolicyTarget.Profile("server"),
        conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.PORT, listOf("443"))))
    )
    private val base = NetworkPolicy(revision = 8, device = PolicyTree(PolicyScope.Device, listOf(rule), PolicyTarget.Block))
    private fun PolicyChanges.lines() = entries.joinToString { it.subject + " " + it.details.joinToString() }

    @Test fun layoutAndRenamingDoNotRaiseAlarmOrImplyPacketChanges() {
        val renamed = rule.copy(title = "Звонки")
        val changed = base.copy(
            revision = 9,
            device = base.device.copy(
                nodes = listOf(renamed),
                positions = mapOf("a" to PolicyCanvasPoint(88f, 20f))
            )
        )
        val diff = PolicyChanges.compare(base, changed)
        assertTrue(diff.presentationOnly)
        assertEquals(0, diff.attention)
        assertTrue(diff.lines().contains("Видео → Звонки"))
        assertTrue(diff.lines().contains("расположение"))
        assertTrue(PolicyChanges.compare(base, base.copy(revision = 15)).entries.isEmpty())
    }

    @Test fun removalOfGuardAndDirectFallbackShowBothDirectionsWithoutRawSecrets() {
        val token = "private-example-token"
        val hostile = "https://private.example/$token"
        val altered = rule.copy(
            title = hostile, protected = false,
            target = PolicyTarget.Profile("server", fallback = UnavailableFallback.DIRECT),
            conditions = RuleConditions(
                blocks = listOf(
                    ConditionBlock(ConditionKind.DOMAIN, listOf(hostile)), ConditionBlock(ConditionKind.PORT, listOf("8443")),
                )
            ),
            redirect = DestinationRedirect(hostile, 9555)
        )
        val next = base.copy(device = base.device.copy(nodes = listOf(altered), defaultTarget = PolicyTarget.Direct))
        val diff = PolicyChanges.compare(base, next, profile = { hostile })
        assertEquals(2, diff.attention)
        val lines = diff.lines()
        listOf("443", "8443", "9555", "Убрана защита", "запрет → напрямую").forEach { assertTrue(lines, it in lines) }
        assertFalse(token in lines + diff.toString() + diff.entries.toString())
        assertFalse(diff.presentationOnly)
    }

    @Test fun insertingAnUnrelatedRuleDoesNotLookLikeReorderingUnchangedSiblings() {
        val child = rule.copy(id = "child", parentId = "parent")
        val a = rule.copy(id = "parent", title = "Работа", protected = false)
        val b = a.copy(id = "b", title = "Игры", sortIndex = 1)
        fun policy(vararg nodes: PolicyNode) = base.copy(device = base.device.copy(nodes = nodes.toList()))
        val initial = policy(a, b, child)
        val inserted = policy(a.copy(id = "added", sortIndex = -1), a.copy(sortIndex = 1), b.copy(sortIndex = 2), child)
        val diff = PolicyChanges.compare(initial, inserted)
        assertEquals(1, diff.entries.count { !it.presentationOnly })
        assertEquals(0, diff.attention)
        val reordered = PolicyChanges.compare(initial, policy(b.copy(sortIndex = -1), a, child))
        assertTrue("Очерёдность" in reordered.lines())
        assertTrue(reordered.attention > 0)
        val disabled = PolicyChanges.compare(initial, policy(a.copy(enabled = false), b, child))
        assertEquals(1, disabled.attention)
        assertTrue("Выключено" in disabled.lines())
    }

    @Test fun reviewIncludesDnsHealthChannelAndBothLifecycleOwners() {
        val lifecycle = ExitLifecyclePolicy(coldStart = true, maxPendingFlows = 33)
        val a = base.copy(folderPolicies = listOf(FolderPolicy("dir", autoSwap = true)))
        val b = base.copy(
            dns = PolicyDnsSettings(PolicyDnsMode.CUSTOM, "9.9.9.9"),
            health = PolicyHealthSettings(activeTimeoutMs = 7_000, failedChecksBeforeRecovery = 4),
            channels = listOf(PolicyChannel("ch", "Общий", PolicyScope.Device, PolicyTarget.Profile("p"), lifecycle)),
            folderPolicies = listOf(FolderPolicy("dir", preferredProfileId = "p", lifecycle = lifecycle)),
            profilePolicies = listOf(ProfileExitPolicy("p", lifecycle)),
        )
        val diff = PolicyChanges.compare(a, b, profile = { "Север" }, folder = { "База" })
        val text = diff.lines()
        listOf("Север", "База", "Общий", "9.9.9.9", "Автосмена", "Очередь", "7 с", "Сбоев").forEach {
            assertTrue(text, it in text)
        }
        assertEquals(5, diff.entries.size)
        assertTrue(diff.entries.first().reviewProtection)
    }

    @Test fun invalidParentCycleAndLargeLayoutAreReviewableBeforeValidation() {
        val items = (0 until 1_000).map { rule.copy(id = "n$it", parentId = "n${(it + 1) % 1_000}") }
        val a = base.copy(device = base.device.copy(nodes = items))
        val b = base.copy(device = base.device.copy(nodes = items.map { it.copy(enabled = false) }))
        val diff = PolicyChanges.compare(a, b)
        assertEquals(1_000, diff.attention)
        assertTrue(diff.entries.all { it.matches("Выключено") })
    }
}
