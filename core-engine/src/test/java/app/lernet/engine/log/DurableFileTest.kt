package app.lernet.engine.log

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DurableFileTest {
    @Test fun simultaneousBreadcrumbsNeverInterleaveOrLeaveTemporaryFiles() {
        val dir = TemporaryFolder()
        dir.create()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val target = File(dir.root, "crumb")
            val payloads = (1..18).map { "[$it]" + it.toString().repeat(8192) }
            val ready = CountDownLatch(1)
            val work = payloads.map { text ->
                pool.submit {
                    ready.await()
                    DurableFile.write(target, text)
                    assertThat(DurableFile.read(target)).isIn(payloads)
                }
            }
            ready.countDown()
            work.forEach { it.get(30, TimeUnit.SECONDS) }
            assertThat(dir.root.listFiles()!!.toList()).containsExactly(target)
        } finally {
            pool.shutdownNow()
            dir.delete()
        }
    }

    @Test
    fun writeReplacesTargetAndSurvivesReread() {
        val dir = TemporaryFolder()
        dir.create()
        try {
            val target = File(dir.root, "session.log")
            DurableFile.write(target, "first")
            assertThat(target.readText()).isEqualTo("first")
            DurableFile.write(target, "second-line")
            assertThat(target.readText()).isEqualTo("second-line")
            assertThat(File(dir.root, "session.log.tmp").exists()).isFalse()
        } finally {
            dir.delete()
        }
    }
}
