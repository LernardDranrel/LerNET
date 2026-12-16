package app.lernet.engine.boost

import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BoostRuleStorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 5 * BoostJournal.DAY_MS
    private val wifi = BoostNetwork.identify("wifi", "Дом")

    private fun create(directory: Path): BoostAutoPlan {
        val name = "boost-" + UUID.randomUUID() + "-auto-0"
        val plan = BoostAutoPlan("main", listOf(BoostAutoExit("reserve", name, directory.resolve("$name.json").toString())))
        assertTrue(BoostAutoRoutes.initialize(plan))
        assertTrue(BoostAutoRoutes(plan).select("video.example", "reserve"))
        return plan
    }

    private fun BoostAutoPlan.file(): Path = Paths.get(exits.single().file)

    @Test fun sharingViolationRetriesOnlyTheAtomicOperationAndNeverFallsBackToPartialWrites() {
        val waits = mutableListOf<Long>()
        var calls = 0
        val result = BoostFiles.onAvailable(windows = true, wait = { waits += it }) {
            if (++calls < 4) throw AccessDeniedException("rule")
            "committed"
        }
        assertEquals("committed", result)
        assertEquals(listOf(8L, 16L, 32L), waits)
        waits.clear()
        val failed = runCatching {
            BoostFiles.onAvailable(true, { waits += it }) {
                throw FileSystemException("permanent")
            }
        }
        assertTrue(failed.isFailure)
        assertEquals(120L, waits.sum())
        waits.clear()
        assertTrue(
            runCatching {
                BoostFiles.onAvailable(false, { waits += it }) {
                    throw AccessDeniedException("permanent")
                }
            }.isFailure
        )
        assertTrue(waits.isEmpty())
    }

    @Test fun replaceKeepsCurrentRulesAndUnrelatedFilesEvenIfAPlanContainsAnUntrustedPath() {
        val directory = tmp.newFolder("rules").toPath()
        val active = create(directory)
        val unrelated = Files.createFile(directory.resolve("boost-mine-auto-0.json"))
        val orphan = create(directory).file()
        val staged = Files.createFile(directory.resolve(".boost-135.tmp"))
        val recent = create(directory).file()
        val outside = create(tmp.newFolder("another").toPath())
        val next = create(directory)
        listOf(unrelated, active.file(), orphan, staged, outside.file()).forEach {
            Files.setLastModifiedTime(it, FileTime.fromMillis(now - BoostJournal.DAY_MS))
        }
        val storage = BoostRuleStorage(directory)
        storage.replace(active, now)
        storage.replace(active, now)
        assertFalse(Files.exists(staged))
        assertFalse(Files.exists(orphan))
        assertEquals("reserve", BoostAutoRoutes(active).selected("video.example"))
        storage.replace(next, now)
        assertFalse(Files.exists(active.file()))
        assertTrue(Files.exists(next.file()))
        storage.replace(outside, now)
        assertFalse(Files.exists(next.file()))
        storage.replace(null, now)
        listOf(outside.file(), unrelated, recent).forEach { assertTrue(Files.exists(it)) }
    }

    @Test fun retryAndNewOwnerAreProtectedUntilFinalStop() = runTest {
        val directory = tmp.newFolder("rules").toPath()
        val first = create(directory)
        val second = create(directory)
        val runtime = BoostRuntime(
            backgroundScope, now = { now }, dispatcher = StandardTestDispatcher(testScheduler),
            ruleDirectory = directory
        )
        val plan = BoostPlan(
            "folder", emptyList(),
            listOf(
                BoostCandidate("a", "main", null, "a", null),
                BoostCandidate("b", "reserve", null, "b", null)
            ),
            "blocked", false, first
        )
        val access = BoostAccess({ true }, { true }, { wifi }, { _, _ -> null }, { _, _ -> false })
        runtime.attach("first", plan, access)
        runCurrent()
        runtime.detach()
        runCurrent()
        assertTrue(Files.exists(first.file()))
        runtime.attach("retry", plan, access)
        runCurrent()
        assertEquals("reserve", BoostAutoRoutes(first).selected("video.example"))
        runtime.retireRoutes()
        runtime.attach("next", plan.copy(automatic = second), access)
        runCurrent()
        assertFalse(Files.exists(first.file()))
        assertEquals("reserve", BoostAutoRoutes(second).selected("video.example"))
        runtime.retireRoutes()?.join()
        assertFalse(Files.exists(second.file()))
        assertNull(runtime.activity.value.folderId)
    }

    @Test fun readExpiresOldDomainsAndNeverTruncatesAnUnreadableJournal() {
        val path = tmp.newFile().toPath()
        val old = BoostObservation("folder", "s", "https://old.example/", "id", wifi, now, BoostOutcome.TIMEOUT)
        BoostJournal(path) { now }.record(old)
        val fresh = old.copy(probeUrl = "https://keep.example/", atMs = now + 30)
        BoostJournal(path) { now + 30 }.record(fresh)
        val cleaned = BoostJournal(path) { now + BoostJournal.DAY_MS + 1 }
        assertEquals(listOf(fresh), cleaned.observations.value)
        assertFalse(Files.readAllLines(path).joinToString().contains("old.example"))
        Files.write(path, listOf("{"), StandardOpenOption.APPEND)
        val bytes = Files.readAllBytes(path)
        val damaged = BoostJournal(path) { now + BoostJournal.DAY_MS * 2 }
        assertTrue(damaged.storageError.value)
        assertArrayEquals(bytes, Files.readAllBytes(path))
        assertFalse(damaged.clear("folder"))
    }
}
