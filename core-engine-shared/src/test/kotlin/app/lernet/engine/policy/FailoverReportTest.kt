package app.lernet.engine.policy

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FailoverReportTest {
    @Test
    fun repeatedPassUpdatesRowsInsteadOfGrowingTheList() {
        val first = FailoverReport.merge(
            null,
            "Европа",
            listOf(FailoverAttempt("A", "нет ответа", 1), FailoverAttempt("B", "нет ответа", 2)),
            "1 мин"
        )
        val second = FailoverReport.merge(first, "Европа", listOf(FailoverAttempt("A", "TLS: время истекло", 5)), "2 мин")
        assertThat(second.attempts.map { it.name }).containsExactly("B", "A").inOrder()
        assertThat(second.attempts.last().reason).isEqualTo("TLS: время истекло")
        assertThat(second.nextRetry).isEqualTo("2 мин")
    }

    @Test fun equalLabelsAndRenamesCannotTransferEvidenceAcrossCassettesOrFolders() {
        val a = FailoverAttempt("Germany", "первая", 10, "a")
        val b = FailoverAttempt("Germany", "вторая", 20, "b")
        val first = FailoverReport.merge(null, "Моя", listOf(a, b), null, "one")
        val newer = a.copy(atMs = 30, name = "Переименована")
        val updated = FailoverReport.merge(first, "База", listOf(newer), null, "one")
        assertThat(updated.attempts).containsExactly(b, newer).inOrder()
        val second = FailoverReport.merge(updated, "База", listOf(a), null, "two")
        assertThat(second.attempts).containsExactly(a)
    }

    @Test
    fun anotherFolderStartsAFreshReport() {
        val first = FailoverReport.merge(null, "Европа", listOf(FailoverAttempt("A", "нет ответа", 1)), null)
        val other = FailoverReport.merge(first, "Работа", listOf(FailoverAttempt("C", "нет ответа", 2)), null)
        assertThat(other.attempts.map { it.name }).containsExactly("C")
    }
}
