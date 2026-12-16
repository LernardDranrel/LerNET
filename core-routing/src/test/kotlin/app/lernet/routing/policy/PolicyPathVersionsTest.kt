package app.lernet.routing.policy

import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyPathVersionsTest {
    private val platform = RoutePlatform.ANDROID
    private val known = PolicyInventory(setOf("earlier"), emptyMap())
    private val empty = PolicyInventory(emptySet(), emptyMap())
    private val live = NetworkPolicy(
        revision = 3,
        device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile("earlier"))
    )
    private val saved = NetworkPolicy(revision = 4)
    private val condition = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.PORT, listOf("443"))))
    private val draft = saved.copy(
        device = saved.device.copy(
            nodes = listOf(
                PolicyNode("service", conditions = condition, target = PolicyTarget.Block)
            )
        )
    )
    private val programmed = PolicyProgramCompiler.compile(live, known, platform)
    private val facts = PolicySimulationInput(network = "tcp", destinationPort = 443)

    @Test fun activeSavedAndDraftUseSeparateOrdersEvenIfTheLibraryHasAlreadyChanged() {
        var reads = 0
        val versions = PolicyPathVersions(live, saved, draft, programmed, platform) {
            reads++
            empty
        }
        assertTrue(versions.hasAcknowledgement)
        assertEquals(PolicyStage.RUNNING, versions.current)
        assertEquals(PolicyTarget.Profile("earlier"), versions.calculate(versions.current, facts).target?.target)
        assertEquals(0, reads)
        val rows = versions.compare(facts)
        assertEquals(listOf(PolicyStage.RUNNING, PolicyStage.SAVED, PolicyStage.DRAFT), rows.map { it.stage })
        assertEquals(listOf(3L, 4L, 4L), rows.map { it.revision })
        assertEquals(PolicyTarget.Direct, rows[1].preview.target?.target)
        assertEquals(PolicyTarget.Block, rows[2].preview.target?.target)
        assertEquals(false, rows[1].sameDecision(rows[2]))
        assertEquals(1, reads)
        val missing = versions.compare(facts.copy(destinationPort = null))
        assertEquals(PolicyPreviewConfidence.INCOMPLETE, missing.last().preview.confidence)
        assertNull(missing.first().sameDecision(missing.last()))
        assertEquals(1, reads)
    }

    @Test fun staleProgramIsNeverSubstitutedAndIdenticalSnapshotsAreCollapsed() {
        val versions = PolicyPathVersions(live, live, live, programmed.copy(revision = 2), platform) { empty }
        assertEquals(listOf(PolicyStage.RUNNING), versions.stages)
        assertFalse(versions.hasAcknowledgement)
        assertEquals(PolicyPreviewConfidence.INVALID, versions.calculate(versions.current, facts).confidence)
        val cold = PolicyPathVersions(null, saved, draft, programmed, platform) { empty }
        assertEquals(listOf(PolicyStage.SAVED, PolicyStage.DRAFT), cold.stages)
        assertEquals(PolicyStage.SAVED, cold.current)
        val path = cold.compare(facts.copy(destinationPort = 80))
        assertEquals(true, path[0].sameDecision(path[1]))
    }
}
