package app.lernet.routing.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyDraftMergeTest {
    @Test fun rapidFolderSelectionAndSwapDoNotOverwriteEachOther() {
        val base = NetworkPolicy()
        val selection = base.copy(folderPolicies = listOf(FolderPolicy("f", selection = FolderSelection.LOWEST_LATENCY)))
        val swap = base.copy(folderPolicies = listOf(FolderPolicy("f", autoSwap = true)))
        val merged = PolicyDraftMerge.merge(base, swap, PolicyDraftMerge.merge(base, selection, base))
        assertEquals(FolderSelection.LOWEST_LATENCY, merged.folderPolicies.single().selection)
        assertTrue(merged.folderPolicies.single().autoSwap)
    }

    @Test fun ruleEditPreservesConcurrentLayoutAndUnrelatedRule() {
        val a = PolicyNode("a", title = "old")
        val base = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes = listOf(a)))
        val edited = base.copy(device = base.device.copy(nodes = listOf(a.copy(title = "new"))))
        val current = base.copy(
            device = base.device.copy(nodes = listOf(a, PolicyNode("b")), positions = mapOf("a" to PolicyCanvasPoint(400f, 100f)))
        )
        val result = PolicyDraftMerge.merge(base, edited, current)
        assertEquals("new", result.device.nodes.first().title)
        assertEquals("b", result.device.nodes.last().id)
        assertEquals(current.device.positions, result.device.positions)
    }

    @Test(expected = IllegalArgumentException::class)
    fun sameRuleConflictRejectsOldEditor() {
        val a = PolicyNode("a", title = "old")
        val base = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes = listOf(a)))
        PolicyDraftMerge.merge(
            base, base.copy(device = base.device.copy(nodes = listOf(a.copy(title = "mine")))),
            base.copy(device = base.device.copy(nodes = listOf(a.copy(title = "newer"))))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun deletedRuleIsNotResurrectedByStaleEditor() {
        val a = PolicyNode("a")
        val base = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes = listOf(a)))
        PolicyDraftMerge.merge(
            base, base.copy(device = base.device.copy(nodes = listOf(a.copy(title = "changed")))),
            base.copy(device = base.device.copy(nodes = emptyList()))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun parentRemovalRejectsConcurrentNewChild() {
        val parent = PolicyNode("parent")
        val base = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes = listOf(parent)))
        val edited = base.copy(device = base.device.copy(nodes = emptyList()))
        val current = base.copy(device = base.device.copy(nodes = listOf(parent, PolicyNode("child", parentId = "parent"))))
        PolicyDraftMerge.merge(base, edited, current)
    }

    @Test fun removedRuleCannotLeaveConcurrentCanvasPositionAndOtherPositionsSurvive() {
        val a = PolicyNode("a")
        val b = PolicyNode("b")
        val base = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes = listOf(a, b)))
        val edited = base.copy(device = base.device.copy(nodes = listOf(b)))
        val current = base.copy(
            device = base.device.copy(
                positions = mapOf(
                    "a" to PolicyCanvasPoint(20f, 50f), "b" to PolicyCanvasPoint(200f, 60f),
                )
            )
        )
        val result = PolicyDraftMerge.merge(base, edited, current)
        assertEquals(listOf(b), result.device.nodes)
        assertEquals(mapOf("b" to PolicyCanvasPoint(200f, 60f)), result.device.positions)
    }

    @Test fun deletingAnExitChannelAndAddingAnInputCannotBothSucceedInEitherOrder() {
        val scope = PolicyScope.Folder("base")
        val channel = PolicyChannel("vpn", "VPN", scope)
        val base = NetworkPolicy(trees = listOf(PolicyTree(scope)), channels = listOf(channel))
        val deleted = PolicyEditing.deleteChannel(base, channel.id)
        val target = PolicyTarget.Channel(channel.id)
        val node = PolicyNode("first", target = target)
        val fromFolder = base.trees.single()
        val inputs = listOf(
            base.copy(device = base.device.copy(defaultTarget = target)),
            base.copy(device = base.device.copy(nodes = listOf(node))),
            base.copy(trees = listOf(fromFolder.copy(defaultTarget = target))),
            base.copy(trees = listOf(fromFolder.copy(nodes = listOf(node.copy(enabled = false))))),
            base.copy(trees = listOf(PolicyTree(PolicyScope.Profile("new"), listOf(node.copy(detached = true)))) + base.trees),
            base.copy(channels = base.channels + PolicyChannel("child", "Child", scope, target)),
        )
        inputs.forEachIndexed { index, linked ->
            listOf(linked to deleted, deleted to linked).forEach { (edit, current) ->
                val error = assertThrows("input $index", IllegalArgumentException::class.java) {
                    PolicyDraftMerge.merge(base, edit, current)
                }
                assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("канал", ignoreCase = true))
            }
        }
    }

    @Test fun deletingAnUnlinkedChannelAlsoCleansNewPinsOnBoardsNotOpenInTheEditor() {
        val owner = PolicyScope.Profile("a")
        val channel = PolicyChannel("shared", "Shared", owner)
        val key = PolicyCanvasKeys.channel(channel.id)
        val late = mapOf(key to PolicyCanvasPoint(20f, 90f))
        val independent = mapOf(PolicyCanvasKeys.node(key) to PolicyCanvasPoint(5f, 11f))
        val tree = PolicyTree(owner, nodes = listOf(PolicyNode(key)))
        val base = NetworkPolicy(trees = listOf(tree), channels = listOf(channel))
        val deleted = PolicyEditing.deleteChannel(base, channel.id)
        val moved = base.copy(
            device = base.device.copy(positions = late),
            trees = listOf(tree.copy(positions = late + independent), PolicyTree(PolicyScope.Folder("new"), positions = late))
        )
        listOf(deleted to moved, moved to deleted).forEach { (change, current) ->
            val merged = PolicyDraftMerge.merge(base, change, current)
            assertTrue(merged.channels.isEmpty())
            assertTrue(merged.device.positions.isEmpty())
            assertEquals(independent, merged.trees.first().positions)
            assertTrue(merged.trees.last().positions.isEmpty())
        }
    }

    @Test fun mergeDoesNotCollapseUnrelatedEntriesWhenTheConcurrentDraftHasDuplicateKeys() {
        val base = NetworkPolicy()
        val current = base.copy(device = base.device.copy(nodes = listOf(PolicyNode("a"), PolicyNode("a", title = "B"))))
        val changed = base.copy(dns = PolicyDnsSettings(PolicyDnsMode.CUSTOM, "9.9.9.9"))
        assertThrows(IllegalArgumentException::class.java) { PolicyDraftMerge.merge(base, changed, current) }
    }

    @Test fun persistenceRetryWithTheSameValueIsIdempotent() {
        val base = NetworkPolicy()
        val next = base.copy(dns = PolicyDnsSettings(PolicyDnsMode.CUSTOM, "9.9.9.9"))
        assertEquals(next, PolicyDraftMerge.merge(base, next, next))
    }
}
