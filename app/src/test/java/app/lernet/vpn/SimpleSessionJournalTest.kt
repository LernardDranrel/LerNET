package app.lernet.vpn

import app.lernet.config.model.DnsPolicy
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleSessionConfig
import app.lernet.engine.compile.EngineDefaults
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SimpleSessionJournalTest {
    @get:Rule val folder = TemporaryFolder()
    private fun config() = SimpleSessionConfig(
        "profile", "outbound", "{\"secret\":\"effective\"}",
        RunMode.FULL_VPN, "warn", EngineDefaults(1400, 1, "9.9.9.9"), "proxy", DnsPolicy.UNDERLAY
    )

    @Test fun restartReadsExactEffectiveSessionAndManualStopPersistsAcrossNewInstance() {
        val path = folder.root.toPath().resolve("session.json")
        SimpleSessionJournal(path).write(config())
        assertEquals(config(), SimpleSessionJournal(path).read()?.config())
        SimpleSessionJournal(path).write(null)
        assertNull(SimpleSessionJournal(path).read())
    }

    private fun pending(path: Path) = Files.newDirectoryStream(path.parent, "${path.fileName}.pending-*").use { it.toList() }

    @Test fun delayedReceiptsCannotReviveAStoppedTunnelOrReplaceANewerLaunch() {
        val path = folder.root.toPath().resolve("session.json")
        val journal = SimpleSessionJournal(path)
        journal.write(config())
        val original = checkNotNull(journal.read())
        val first = config().copy(profileId = "spare-a")
        val second = config().copy(profileId = "spare-b")
        journal.prepare(first).use { delayed ->
            journal.prepare(second).use { current ->
                assertEquals(2, pending(path).size)
                assertEquals(original, journal.read())
                assertTrue(current.publish())
                assertFalse(current.publish())
                assertFalse(delayed.publish())
                assertEquals(second, journal.read()?.config())
            }
        }
        assertTrue(pending(path).isEmpty())
        journal.prepare(first).use { abandoned ->
            assertTrue(journal.write(null))
            assertNull(journal.read())
            assertFalse(abandoned.publish())
        }
        assertNull(journal.read())
        assertTrue(pending(path).isEmpty())
    }

    @Test fun closedOrRejectedReceiptsNeverBecomeEligibleForRecovery() {
        val path = folder.root.toPath().resolve("session.json")
        val journal = SimpleSessionJournal(path)
        journal.write(config())
        val old = checkNotNull(journal.read())
        val rejected = journal.prepare(config().copy(profileId = "unused"))
        rejected.use {
            assertFalse(it.publish { false })
            assertFalse(it.publish())
        }
        val abandoned = journal.prepare(config().copy(profileId = "closed"))
        abandoned.close()
        assertFalse(abandoned.publish())
        assertTrue(pending(path).isEmpty())
        assertEquals(old, journal.read())
    }

    @Test fun coldStartupDiscardsOnlyInterruptedPrivateCopiesAndReadsTheLastConfirmedReceipt() {
        val path = folder.root.toPath().resolve("session.json")
        val journal = SimpleSessionJournal(path)
        journal.write(config())
        val old = checkNotNull(journal.read())
        val partial = path.resolveSibling("session.json.pending-00000000-0000-0000-0000-000000000001")
        val unrelated = path.resolveSibling("session.json.pending-not-a-session")
        Files.copy(path, partial)
        Files.write(unrelated, byteArrayOf(1))
        val next = SimpleSessionJournal(path)
        next.discardInterruptedCopies()
        assertFalse(Files.exists(partial))
        assertTrue(Files.exists(unrelated))
        assertEquals(old, next.read())
    }

    @Test fun anObsoleteSessionCannotReplaceTheReceiptEvenAfterFlushingItsTemporaryFile() {
        val path = folder.root.toPath().resolve("session.json")
        val journal = SimpleSessionJournal(path)
        journal.write(config())
        val original = Files.readAllBytes(path)
        val newer = config().copy(profileId = "spare", outboundId = "other", compiledJson = "{\"secret\":\"new\"}")
        val written = journal.write(newer) {
            assertTrue(Files.size(pending(path).single()) > 0L)
            assertTrue(original.contentEquals(Files.readAllBytes(path)))
            false
        }
        assertFalse(written)
        assertTrue(pending(path).isEmpty())
        assertTrue(original.contentEquals(Files.readAllBytes(path)))
        assertFalse(journal.write(newer.copy(mode = RunMode.PROXY)) { false })
        assertTrue(original.contentEquals(Files.readAllBytes(path)))
        assertTrue(journal.write(newer))
        assertEquals(newer, SimpleSessionJournal(path).read()?.config())
    }

    @Test fun stopAndSwitchToProxyNeedNoFreeSpaceForAnotherSessionFile() {
        val path = folder.root.toPath().resolve("session.json")
        val scratch = path.resolveSibling("session.json.tmp")
        for (next in listOf(null, config().copy(mode = RunMode.PROXY))) {
            SimpleSessionJournal(path).write(config())
            Files.createDirectory(scratch)
            val unrelated = Files.write(scratch.resolve("keep"), byteArrayOf(1))
            try {
                SimpleSessionJournal(path).write(next)
                assertNull(SimpleSessionJournal(path).read())
                assertTrue(Files.exists(unrelated))
            } finally {
                Files.delete(unrelated)
                Files.delete(scratch)
            }
        }
    }

    @Test fun stoppingDropsTheLastConfigurationAndAnUnfinishedCopy() {
        val path = folder.root.toPath().resolve("session.json")
        val scratch = path.resolveSibling("session.json.tmp")
        SimpleSessionJournal(path).write(config())
        Files.copy(path, scratch)
        SimpleSessionJournal(path).write(null)
        assertFalse(Files.exists(path))
        assertFalse(Files.exists(scratch))
        SimpleSessionJournal(path).write(null)
    }

    @Test fun restoredSessionKeepsBypassedAppsAndTlsSettingsForTheNextFailover() {
        val path = folder.root.toPath().resolve("session.json")
        val full = config().copy(
            healthUrl = "https://check.example/path", sourceDigest = "ab".repeat(32), routingDigest = "cd".repeat(32),
            defaults = EngineDefaults(
                1400, 1, "9.9.9.9", tlsRecordFragment = true, realityKeyShare = "classical",
                bypassApps = listOf("com.bank", "org.mail")
            ),
        )
        SimpleSessionJournal(path).write(full)
        assertEquals(full, SimpleSessionJournal(path).read()!!.config())
    }

    @Test fun journalFromAnOlderBuildStillReads() {
        val path = folder.root.toPath().resolve("session.json")
        SimpleSessionJournal(path).write(config())
        val old = String(Files.readAllBytes(path)).replace(Regex(""",\"(tlsRecordFragment|realityKeyShare|bypassApps)\":[^,}]*"""), "")
        Files.write(path, old.toByteArray())
        assertEquals(config(), SimpleSessionJournal(path).read()!!.config())
    }

    @Test fun proxyModeDoesNotBecomeAnAlwaysOnVpnAndNewStartInvalidatesOldGeneration() {
        val journal = SimpleSessionJournal(folder.root.toPath().resolve("session.json"))
        journal.write(config())
        val before = journal.read()!!.generation
        journal.write(config())
        assertNotEquals(before, journal.read()!!.generation)
        journal.write(config().copy(mode = RunMode.PROXY))
        assertNull(journal.read())
    }

    @Test fun unfinishedWriteDoesNotReplaceLastCommittedIntent() {
        val path = folder.root.toPath().resolve("session.json")
        val journal = SimpleSessionJournal(path)
        journal.write(config())
        Files.write(path.resolveSibling("session.json.tmp"), "broken".toByteArray())
        assertEquals(config(), SimpleSessionJournal(path).read()!!.config())
    }

    @Test(expected = SerializationException::class)
    fun corruptIntentCannotSilentlyRestoreAnArbitraryProfile() {
        val path = folder.root.toPath().resolve("session.json")
        Files.write(path, "broken".toByteArray())
        SimpleSessionJournal(path).read()
    }
}
