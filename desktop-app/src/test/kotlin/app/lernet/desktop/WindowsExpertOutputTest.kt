package app.lernet.desktop

import app.lernet.routing.policy.PolicyProgram
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsExpertOutputTest {
    @Test fun perProcessLogPrivacyEndsAtTheEndOfASecretAndKeepsFollowingEvidence() = runBlocking {
        val lines = CopyOnWriteArrayList<String>()
        ExpertControlFixture(
            output = TestExpertOutput(
                stdoutTail = "\"credentials\": {\n\"opaque\": \"PRIVATE-OUTPUT\"\n}\n" +
                    "LERNET_DIAG ev=folder_select kind=edge outcome=ok state=de\n",
                log = { lines += it },
            ),
        ).use { fixture ->
            fixture.backend.negotiateCapabilities()
            withTimeout(5_000) {
                while (lines.none { it.contains("ev=folder_select") }) delay(20)
            }
            assertTrue(lines.none { it.contains("PRIVATE-OUTPUT") })
            assertEquals(1, lines.count { it.contains("folder_select") })
        }
    }

    @Test fun `core selection line is the only folder choice`() = runBlocking {
        val lines = CopyOnWriteArrayList<String>()
        ExpertControlFixture(
            output = TestExpertOutput(
                stdoutTail = "LERNET_DIAG ev=folder_select kind=edge outcome=ok state=de\n",
                log = { lines += it },
            ),
        ).use { fixture ->
            fixture.statusFields = """"running":true,"folders":[{"tag":"f","selected_tag":"de"}]"""
            fixture.backend.negotiateCapabilities()
            fixture.backend.start(PolicyProgram(1, emptyList()))
            withTimeout(5_000) {
                while (lines.none { it.contains("ev=folder_select") }) delay(20)
            }
            assertEquals(1, lines.count { it.contains("folder_select") })
            assertTrue(fixture.process!!.isAlive)
        }
    }

    @Test fun `file error while reading stdout leaves the core alive for the next line`() = runBlocking {
        val lines = CopyOnWriteArrayList<String>()
        var failed = false
        ExpertControlFixture(
            output = TestExpertOutput(
                stdoutTail = "LERNET_DIAG ev=folder_select kind=edge outcome=ok state=de\n" +
                    "LERNET_DIAG ev=process_exit kind=edge code=later\n",
                log = { line ->
                    if (!failed && line.contains("folder_select")) {
                        failed = true
                        throw IOException("disk full")
                    }
                    lines += line
                },
            ),
        ).use { fixture ->
            fixture.backend.negotiateCapabilities()
            fixture.backend.start(PolicyProgram(1, emptyList()))
            withTimeout(5_000) {
                while (lines.none { it.contains("code=later") }) delay(20)
            }
            assertTrue(failed)
            assertTrue(fixture.process!!.isAlive)
            assertEquals(0, lines.count { it.contains("folder_select") })
            assertEquals(1, lines.count { it.contains("code=later") })
        }
    }

    @Test fun `broken stdout is not a clean process exit`() = runBlocking {
        val lines = CopyOnWriteArrayList<String>()
        ExpertControlFixture(output = TestExpertOutput(brokenStdout = true, log = { lines += it })).use { fixture ->
            val failure = runCatching { fixture.backend.negotiateCapabilities() }.exceptionOrNull()
            assertTrue(failure != null)
            withTimeout(5_000) {
                while (lines.none { it.contains("stdout_broken") }) delay(20)
            }
            assertTrue(lines.none { it.contains("code=dead") || it.contains("status_stop") })
            assertTrue(failure!!.message.orEmpty().contains("управление"))
        }
    }
}
