package app.lernet.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopInstanceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun tenLaunchesActivateOneOwnerAndAnotherVersionCanStart() {
        val root = folder.root.toPath()
        DesktopInstance.open(root, "1.2.1")!!.use { first ->
            val workers = Executors.newFixedThreadPool(10)
            try {
                val results = (1..10).map { workers.submit<Boolean> { DesktopInstance.open(root, "1.2.1") == null } }
                assertTrue(results.all { it.get(8, TimeUnit.SECONDS) })
                // Requests received while the window was hidden or still constructing its UI are retained.
                runBlocking { withTimeout(2000) { first.activations.first() } }
                DesktopInstance.open(root, "1.2.2")!!.close()
                assertNull(DesktopInstance.open(root, "1.2.1", background = true))
            } finally {
                workers.shutdownNow()
            }
        }
        DesktopInstance.open(root, "1.2.1")!!.close()
    }

    @Test fun independentJvmAndCrashReleaseTheGate() {
        val root = folder.root.toPath()
        val executable = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val classpath = listOf(
            InstanceFixture::class.java, DesktopInstance::class.java, Unit::class.java,
            Job::class.java
        ).map { Path.of(it.protectionDomain.codeSource.location.toURI()) }
            .distinct().joinToString(File.pathSeparator)
        val process = ProcessBuilder(executable, "-cp", classpath, InstanceFixture::class.java.name, root.toString())
            .redirectErrorStream(true).redirectOutput(root.resolve("worker.log").toFile()).start()
        try {
            fun await(file: String) {
                val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                while (process.isAlive && !Files.exists(root.resolve(file)) && System.nanoTime() < limit) Thread.sleep(25)
                assertTrue(Files.readString(root.resolve("worker.log")), Files.exists(root.resolve(file)))
            }
            await("ready")
            assertNull(DesktopInstance.open(root, "1.2.1"))
            await("activated")
            DesktopInstance.open(root, "1.2.2")!!.close()
        } finally {
            process.destroyForcibly()
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        }
        DesktopInstance.open(root, "1.2.1")!!.close()
    }
}

object InstanceFixture {
    @JvmStatic fun main(args: Array<String>) = runBlocking {
        val root = Path.of(args.single())
        DesktopInstance.open(root, "1.2.1")!!.use { primary ->
            Files.createFile(root.resolve("ready"))
            primary.activations.first()
            Files.createFile(root.resolve("activated"))
            awaitCancellation()
        }
        Unit
    }
}
