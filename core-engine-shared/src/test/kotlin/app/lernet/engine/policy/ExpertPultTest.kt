package app.lernet.engine.policy

import app.lernet.routing.policy.NetworkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertPultTest {
    @Test fun aFailureOwnsTheControlsOnlyWhileNativeResourcesAreStillReserved() {
        for (status in PultStatus.entries) {
            assertEquals(
                if (status == PultStatus.OFF) PultStatus.STOPPING else status,
                ExpertPult.controlStatus(status, reserved = true)
            )
            val idle = status == PultStatus.OFF || status == PultStatus.PROBLEM
            assertEquals(if (idle) null else status, ExpertPult.controlStatus(status, reserved = false))
        }
        val failed = ExpertRuntimeState(
            saved = NetworkPolicy(), desiredEnabled = true,
            phase = ExpertSessionPhase.FAILED
        )
        assertEquals(null, ExpertPult.controlStatus(failed, reserved = false))
        assertEquals(PultStatus.PROBLEM, ExpertPult.controlStatus(failed.copy(tun = TunIdentity("in-use")), false))
        assertEquals(PultStatus.PROBLEM, ExpertPult.controlStatus(failed, true))
        assertEquals(null, ExpertPult.controlStatus(null, false))
    }

    @Test fun `lever uptime and lines never contradict each other`() {
        for (phase in PultPhase.entries) {
            for (health in ExpertTunnelHealth.entries) {
                val status = ExpertPult.status(phase, health)
                val lever = ExpertPult.lever(status)
                val line = ExpertPult.schemaLine(status, unsavedDraft = false, unapplied = false, applied = true)
                val head = ExpertPult.headline(status)
                if (lever == "ВКЛ" || ExpertPult.showsUptime(status)) {
                    assertFalse("$phase/$health: $line", line.contains("выключ", ignoreCase = true) || line.contains("включишь"))
                    assertFalse("$phase/$health: $head", head.contains("проверяем", ignoreCase = true))
                }
                if (ExpertPult.showsUptime(status)) assertTrue(phase == PultPhase.RUNNING || phase == PultPhase.APPLYING)
            }
        }
    }

    @Test fun `checking is not on and does not count uptime`() {
        val status = ExpertPult.status(PultPhase.RUNNING, ExpertTunnelHealth.PENDING)
        assertEquals(PultStatus.CHECKING, status)
        assertEquals("ПРОВЕРКА", ExpertPult.lever(status))
        assertFalse(ExpertPult.showsUptime(status))
    }

    @Test fun `stopped schema line says when it will work`() {
        assertEquals(
            "Схема сохранена · заработает, когда включишь",
            ExpertPult.schemaLine(PultStatus.OFF, unsavedDraft = false, unapplied = false, applied = false)
        )
    }

    @Test fun applyNeverHidesAFaultOrAnUnavailableNetwork() {
        assertEquals(PultStatus.HOLDING, ExpertPult.status(PultPhase.APPLYING, ExpertTunnelHealth.ERROR))
        assertEquals(PultStatus.CHECKING, ExpertPult.status(PultPhase.APPLYING, ExpertTunnelHealth.PENDING, true))
        assertEquals(PultStatus.APPLYING, ExpertPult.status(PultPhase.APPLYING, ExpertTunnelHealth.PENDING))
        assertEquals("Схема применена", ExpertPult.schemaLine(PultStatus.CHECKING, false, false, true))
    }

    @Test fun `working pult does not repeat itself`() {
        assertEquals(null, ExpertPult.schemaNote(PultStatus.WORKING, unsavedDraft = false, unapplied = false, applied = true))
        assertEquals(
            "Есть изменения · применятся после «Применить»",
            ExpertPult.schemaNote(PultStatus.WORKING, unsavedDraft = false, unapplied = true, applied = true)
        )
        assertEquals(
            "Схема применена",
            ExpertPult.schemaNote(PultStatus.HOLDING, unsavedDraft = false, unapplied = false, applied = true)
        )
    }
}
