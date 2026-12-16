package app.lernet.engine.log

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DurableRingFileTest {
    @Test
    fun aWindowStartingOnANewLineKeepsThatLineAtEveryUtf8Boundary() = withJournal { file ->
        val rows = listOf("сеть\n", "получено 42\n", "📥\n", "\n", "ok\n")
        val journal = rows.joinToString("")
        file.writeText(journal)
        val ring = DurableRingFile(file)
        for (limit in 1..journal.toByteArray().size + 1) {
            val expected = rows.indices.map { rows.drop(it).joinToString("") }
                .firstOrNull { it.toByteArray().size <= limit }.orEmpty()
            assertThat(ring.readText(limit)).isEqualTo(expected)
        }
    }

    @Test
    fun rotationKeepsTheFirstWholeRowAndNeverDropsTheLatestWhenItFitsTheCap() = withJournal { file ->
        val ring = DurableRingFile(file)
        file.writeText("ignored\nalpha\nbravo\n")
        ring.applyCap(16)
        assertThat(file.readText()).isEqualTo("alpha\nbravo\n")
        val latest = "123456789012345\n"
        ring.append(latest)
        assertThat(file.readText()).isEqualTo(latest)
        assertThat(ring.readText(16)).isEqualTo(latest)
    }

    @Test
    fun aVeryLongRowCannotLeakAPartialLineIntoTheNextWindow() = withJournal { file ->
        val last = "последняя\n"
        file.writeText("x".repeat(75_000) + "\n" + last)
        val ring = DurableRingFile(file)
        assertThat(ring.readText(32_768)).isEqualTo(last)
        ring.applyCap(35_000)
        assertThat(file.readText()).isEqualTo(last)
    }

    private fun withJournal(check: (File) -> Unit) {
        val dir = TemporaryFolder()
        dir.create()
        try {
            check(File(dir.root, "session-ring.log"))
        } finally {
            dir.delete()
        }
    }

    @Test
    fun readsOnlyCompleteRecentLines() {
        val dir = TemporaryFolder()
        dir.create()
        try {
            val file = File(dir.root, "session-ring.log")
            file.writeText("alpha\nbravo\ncharlie\n")
            val ring = DurableRingFile(file)

            assertThat(ring.readText(maxReadBytes = 16)).isEqualTo("bravo\ncharlie\n")
        } finally {
            dir.delete()
        }
    }

    @Test
    fun rotatesLargeExistingJournalWithoutLosingNewestEntries() {
        val dir = TemporaryFolder()
        dir.create()
        try {
            val file = File(dir.root, "session-ring.log")
            file.bufferedWriter().use { writer ->
                repeat(80_000) { index -> writer.appendLine("entry-$index ${"x".repeat(48)}") }
            }
            val ring = DurableRingFile(file, maxBytes = 2 * 1024 * 1024)

            ring.applyCap(2 * 1024 * 1024)

            assertThat(file.length()).isAtMost(2L * 1024 * 1024)
            assertThat(ring.readText()).contains("entry-79999")
            assertThat(file.bufferedReader().use { it.readLine() }).startsWith("entry-")
        } finally {
            dir.delete()
        }
    }

    @Test
    fun appendsAndRotatesUnderCap() {
        val dir = TemporaryFolder()
        dir.create()
        try {
            val file = File(dir.root, "session-ring.log")
            val ring = DurableRingFile(file, maxBytes = 80)
            repeat(20) { index ->
                ring.append("crumb-$index ${"x".repeat(8)}")
            }
            val text = ring.readText()
            assertThat(text).contains("crumb-19")
            assertThat(file.length()).isAtMost(80L + 40L)
            assertThat(text.lines().any { it.startsWith("crumb-0") }).isFalse()
        } finally {
            dir.delete()
        }
    }
}
