package app.lernet.engine.text

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class JournalCopyTest {
    @Test fun anEmptyFilterResultNeverMeansCopyEverything() {
        val log = listOf("clock alpha", "DNs AAAA", "other", "dns A")
        assertThat(JournalCopy.matching(log, " dns ")).containsExactly("DNs AAAA", "dns A").inOrder()
        assertThat(JournalCopy.matching(log, " \t ")).isSameInstanceAs(log)
        val none = JournalCopy.matching(log, "no such row")
        assertThat(JournalCopy.text(technical = none, header = "Windows")).isEmpty()
        val requests = JournalCopy.text(requests = listOf("app → sample.example → vpn"))
        assertThat(requests).contains("sample.example")
        assertThat(requests).doesNotContain("Технический журнал")
        assertThat(requests).doesNotContain("Живая запись")
    }

    @Test fun fullReportSharesTheBudgetBetweenSourcesWithoutSplittingASecretOrAUnicodeCharacter() {
        val data = "🚀".repeat(155000)
        val result = JournalCopy.text(
            requests = listOf("read https://user:PASS@fixture.example/PATH", "uid 42"),
            recording = "password=$data\nimported\n$data\nrecording-end",
            technical = listOf("$data", "technical-end token=TOKEN"),
            header = "LerNET 7",
        )
        assertThat(result.length).isAtMost(JournalCopy.LIMIT)
        assertThat(result).startsWith("LerNET 7")
        for (required in listOf("сокращён", "uid 42", "technical-end", "recording-end", "fixture.example")) {
            assertThat(result).contains(required)
        }
        for (secret in listOf("PASS", "PATH", "TOKEN")) assertThat(result).doesNotContain(secret)
        assertThat(result.toByteArray().decodeToString()).isEqualTo(result)
        val longLine = JournalCopy.text(technical = listOf(data + "z"))
        assertThat(longLine.length).isAtMost(JournalCopy.LIMIT)
        assertThat(longLine).endsWith("🚀z")
        assertThat(longLine.toByteArray().decodeToString()).isEqualTo(longLine)
    }
}
