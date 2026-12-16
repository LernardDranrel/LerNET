package app.lernet.ui.expert

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExpertRestoreGateTest {
    @Test fun bootAndAlwaysOnWhileTheLibraryLoadsShareOneStart() {
        val gate = ExpertRestoreGate({ true }, { error("Already durable") })
        assertThat(gate.requestRestore()).isNull()
        assertThat(gate.requestRestore()).isNull()
        val once = requireNotNull(gate.runtimeReady())
        assertThat(gate.runtimeReady()).isNull()
        assertThat(gate.requestRestore()).isNull()
        assertThat(gate.approve(once)).isNull()
        assertThat(gate.arm(once)).isTrue()
        gate.finishStart(once, running = true)
        assertThat(gate.wanted).isTrue()
    }

    @Test fun stopAndSwitchToBasicEachCancelBootBeforeOrAfterOpeningTheLibrary() {
        for (ready in listOf(false, true)) {
            for (simple in listOf(false, true)) {
                var durable = true
                val gate = ExpertRestoreGate({ durable }, {
                    durable = it
                    true
                })
                if (ready) gate.runtimeReady()
                val old = gate.requestRestore()
                val consent = gate.epoch
                if (simple) {
                    gate.simpleIntent(expertRunning = false)
                } else {
                    val stopping = gate.stop()
                    assertThat(gate.approve(stopping)).isNull()
                    gate.finishStop(stopping)
                }
                assertThat(gate.approve(consent)).isNull()
                old?.let { assertThat(gate.arm(it)).isFalse() }
                assertThat(gate.runtimeReady()).isNull()
                assertThat(gate.requestRestore()).isNull()
                assertThat(gate.wanted).isFalse()
                assertThat(durable).isFalse()
            }
        }
    }

    @Test fun oldStartCleanupCannotEraseTheNextApprovedSession() {
        var durable = false
        val gate = ExpertRestoreGate({ durable }, {
            durable = it
            true
        })
        gate.runtimeReady()
        val first = requireNotNull(gate.approve(gate.epoch))
        assertThat(durable).isFalse()
        assertThat(gate.arm(first)).isTrue()
        gate.finishStop(gate.stop())
        assertThat(durable).isFalse()
        val next = requireNotNull(gate.approve(gate.epoch))
        assertThat(gate.arm(first)).isFalse()
        assertThat(gate.arm(next)).isTrue()
        gate.finishStart(first, running = false)
        gate.finishStart(next, running = true)
        gate.simpleIntent(expertRunning = true)
        assertThat(gate.wanted).isTrue()
        assertThat(durable).isTrue()
    }

    @Test fun rejectedCompilationOrNativeFailureCannotLeaveAnOldReceiptArmed() {
        for (armed in listOf(false, true)) {
            var durable = true
            val gate = ExpertRestoreGate({ durable }, {
                durable = it
                true
            })
            gate.runtimeReady()
            val ticket = requireNotNull(gate.requestRestore())
            if (armed) assertThat(gate.arm(ticket)).isTrue()
            gate.finishStart(ticket, running = false)
            assertThat(durable).isFalse()
            assertThat(gate.requestRestore()).isNull()
        }
    }

    @Test fun aWriteErrorCannotEnableRestoreEvenIfTheUnderlyingPreferenceChangedInMemory() {
        var saved = false
        val gate = ExpertRestoreGate({ saved }, {
            saved = it
            !it
        })
        gate.runtimeReady()
        val start = requireNotNull(gate.approve(gate.epoch))
        assertThat(gate.arm(start)).isFalse()
        assertThat(saved).isFalse()
        assertThat(gate.requestRestore()).isNull()
        assertThat(ExpertRestoreGate({ error("corrupt value") }, { true }).wanted).isFalse()
    }

    @Test fun failedClearBlocksThisProcessAndIsVisibleUntilAConfirmedRetry() {
        val cleared = mutableListOf<Boolean>()
        val gate = ExpertRestoreGate({ true }, { if (cleared.isEmpty()) error("no space") else true }, cleared::add)
        gate.runtimeReady()
        gate.finishStop(gate.stop())
        assertThat(cleared).containsExactly(false)
        assertThat(gate.wanted).isFalse()
        assertThat(gate.requestRestore()).isNull()
        gate.finishStop(gate.stop())
        assertThat(cleared).containsExactly(false, true).inOrder()
    }
}
