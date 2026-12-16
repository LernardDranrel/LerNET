package app.lernet.engine.policy

import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderStrategyTest {
    @Test fun legacyFastestDoesNotDisplaceAHealthyExitAfterTenMinutes() {
        val now = 10 * 60_000L
        val samples = listOf(ExitHealthSample("current", now, 300), ExitHealthSample("other", now, 20))
        val policy = FolderPolicy("folder", selection = FolderSelection.LOWEST_LATENCY, autoSwap = true)
        val choice = FolderExitSelection.select(policy, listOf("other", "current"), samples, now, "current")
        assertEquals(FolderExitDecision.Selected("current"), choice)
    }

    @Test fun legacyFastestUsesStabilityWhenChoosingANewExit() {
        val now = 1_000_000L
        val samples = listOf(
            ExitHealthSample("fast", now, 20), ExitHealthSample("fast", now - 1_000, null),
            ExitHealthSample("stable", now, 300), ExitHealthSample("stable", now - 1_000, 310),
        )
        val policy = FolderPolicy("folder", selection = FolderSelection.LOWEST_LATENCY)
        val choice = FolderExitSelection.select(policy, listOf("fast", "stable"), samples, now)
        assertEquals(FolderExitDecision.Selected("stable"), choice)
    }

    @Test fun `stable rank prefers a clean record over speed`() {
        val now = 1_000_000L
        val samples = listOf(
            ExitHealthSample("fast", now - 1_000, 40), ExitHealthSample("fast", now - 2_000, null),
            ExitHealthSample("fast", now - 3_000, null),
            ExitHealthSample("calm", now - 1_000, 180), ExitHealthSample("calm", now - 2_000, 190),
        )
        assertEquals(listOf("calm", "new", "fast"), StableRank.order(listOf("fast", "new", "calm"), samples, now))
    }

    @Test fun `rotation checks backups one by one and skips the active one`() {
        val rotation = BackupRotation()
        val members = listOf("a", "b", "c")
        assertEquals("b", rotation.next(members, "a"))
        assertEquals("c", rotation.next(members, "a"))
        assertEquals("b", rotation.next(members, "a"))
        assertNull(rotation.next(listOf("a"), "a"))
    }

    @Test fun `failover tries verified backups first and failed ones last`() {
        val now = 10 * 60_000L
        val health = mapOf(
            "dead" to BackupHealth(false, null, now - 1_000, true),
            "ok" to BackupHealth(true, 80, now - 1_000, true),
            "old" to BackupHealth(true, 50, now - BackupHealth.FRESH_MS - 1, true),
        )
        assertEquals(listOf("ok", "old", "x", "dead"), BackupHealth.order(listOf("dead", "old", "x", "ok"), health, now))
    }

    @Test fun `button gap and background pace stay in range`() {
        repeat(200) {
            assertTrue(BackupRotation.buttonGapMs() in BackupRotation.BUTTON_GAP_MIN_MS..BackupRotation.BUTTON_GAP_MAX_MS)
            assertTrue(BackupRotation.nextDelayMs() in 45_000..300_000)
        }
    }

    @Test fun `backups are not checked through the live tunnel`() {
        // Through the active tunnel says nothing about the backup — dial the host directly,
        // background and button alike. Never TUNNEL (lie) and never SKIP that leaves health empty.
        assertEquals(ReachRoute.DIRECT, BackupReach.route(tunnelUp = true, tcp = true, userAsked = false))
        assertEquals(ReachRoute.DIRECT, BackupReach.route(tunnelUp = true, tcp = false, userAsked = false))
        assertEquals(ReachRoute.DIRECT, BackupReach.route(tunnelUp = true, tcp = true, userAsked = true))
        assertEquals(ReachRoute.DIRECT, BackupReach.route(tunnelUp = true, tcp = false, userAsked = true))
        assertEquals(ReachRoute.DIRECT, BackupReach.route(tunnelUp = false, tcp = true, userAsked = true))
        assertEquals(ReachRoute.DIRECT, BackupReach.route(tunnelUp = false, tcp = false, userAsked = false))
    }

    @Test fun `live-tunnel route is never chosen for a backup`() {
        // Call sites that still branch on TUNNEL / SKIP must treat them as "do not use active budget".
        val routes = listOf(
            BackupReach.route(true, true, false),
            BackupReach.route(true, true, true),
            BackupReach.route(false, true, false),
        )
        assertTrue(routes.none { it == ReachRoute.TUNNEL })
        assertTrue(routes.all { it == ReachRoute.DIRECT })
    }
}
