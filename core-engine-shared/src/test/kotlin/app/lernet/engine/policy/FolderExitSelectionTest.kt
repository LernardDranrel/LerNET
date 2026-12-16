package app.lernet.engine.policy

import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderExitSelectionTest {
    private val members = listOf("de", "nl")
    private val policy = FolderPolicy("folder", autoSwap = true, freshnessMs = 1_000)

    @Test
    fun `recovery cannot reselect failed current exit from its previous successful sample`() {
        val samples = listOf(ExitHealthSample("de", 0, 10), ExitHealthSample("nl", 0, 20))
        val decision = FolderExitSelection.select(policy, members, samples, 1, "de", recovering = true)
        assertEquals(FolderExitDecision.Selected("nl"), decision)
        val onlyCurrent = FolderExitSelection.select(policy, listOf("de"), samples, 1, "de", recovering = true)
        assertEquals(FolderExitDecision.CheckRequired(listOf("de")), onlyCurrent)
    }

    @Test fun `missing or stale HTTPS result requires check instead of selecting reachable endpoint`() {
        assertEquals(FolderExitDecision.CheckRequired(members), FolderExitSelection.select(policy, members, emptyList(), 0))
        val stale = listOf(ExitHealthSample("de", 0, 10), ExitHealthSample("nl", 0, null))
        assertEquals(FolderExitDecision.CheckRequired(members), FolderExitSelection.select(policy, members, stale, 1_001))
    }

    @Test fun `preferred failover and stable keep healthy current — legacy fastest acts like stable`() {
        val samples = listOf(ExitHealthSample("de", 0, 100), ExitHealthSample("nl", 0, 20))
        assertEquals(FolderExitDecision.Selected("de"), FolderExitSelection.select(policy, members, samples, 1))
        // «Самый быстрый» removed: LOWEST_LATENCY never leaves a healthy exit for speed (same as STABLE).
        val legacyFast = policy.copy(selection = FolderSelection.LOWEST_LATENCY)
        assertEquals(FolderExitDecision.Selected("de"), FolderExitSelection.select(legacyFast, members, samples, 1, "de"))
        assertEquals(
            FolderExitDecision.Selected("de"),
            FolderExitSelection.select(policy.copy(selection = FolderSelection.STABLE), members, samples, 1, "de")
        )
        assertEquals(FolderExitDecision.Selected("de"), FolderExitSelection.select(policy, members, samples, 1, "de"))
        val failed = samples.map { if (it.profileId == "de") it.copy(httpsLatencyMs = null, failedUntilMs = 100) else it }
        assertEquals(FolderExitDecision.Selected("nl"), FolderExitSelection.select(policy, members, failed, 1, "de", true))
    }

    @Test fun latencyIsUsedAtAdmissionAndVerifiedCurrentStaysSelected() {
        val order = policy.copy(selection = FolderSelection.LATENCY_AT_SELECTION)
        val samples = listOf(ExitHealthSample("de", 0, 100), ExitHealthSample("nl", 0, 20))
        assertEquals(FolderExitDecision.Selected("nl"), FolderExitSelection.select(order, members, samples, 1))
        assertEquals(FolderExitDecision.Selected("de"), FolderExitSelection.select(order, members, samples, 1, "de"))
    }

    @Test fun expiredProofOfCurrentExitIsRecheckedBeforeHealthyBackupInEveryMode() {
        val samples = listOf(ExitHealthSample("de", 1_001, 12), ExitHealthSample("nl", 0, 60))
        FolderSelection.entries.forEach { strategy ->
            listOf(true, false).forEach { allow ->
                val options = policy.copy(selection = strategy, autoSwap = allow, preferredProfileId = "de")
                assertEquals(
                    "$strategy • automatic = $allow", FolderExitDecision.CheckRequired(listOf("nl")),
                    FolderExitSelection.select(options, members, samples, 1_002, "nl"),
                )
            }
        }
    }

    @Test fun absentCurrentProofAfterHandoverIsNotAFailure() {
        val samples = listOf(ExitHealthSample("de", 1, 25))
        FolderSelection.entries.forEach { strategy ->
            val options = policy.copy(selection = strategy)
            assertEquals(
                strategy.name, FolderExitDecision.CheckRequired(listOf("nl")),
                FolderExitSelection.select(options, members, samples, 1, "nl"),
            )
        }
    }

    @Test fun `disabled auto swap retries current without using neighbor`() {
        val samples = listOf(ExitHealthSample("de", 0, null), ExitHealthSample("nl", 0, 20))
        assertEquals(
            FolderExitDecision.CheckRequired(listOf("de")),
            FolderExitSelection.select(policy.copy(autoSwap = false), members, samples, 1, "de", true)
        )
    }

    @Test fun `newest failure supersedes earlier success and cooldown prevents retry storm`() {
        val samples = listOf(ExitHealthSample("de", 0, 10), ExitHealthSample("de", 1, null, 100), ExitHealthSample("nl", 1, null, 100))
        assertEquals(FolderExitDecision.Unavailable, FolderExitSelection.select(policy, members, samples, 2))
    }
}
