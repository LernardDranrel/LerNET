package app.lernet.config.parse

import app.lernet.config.net.RemoteTextFetcher
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ImportInspectionTest {
    private val source = "https://example.test/private/path?token=private#private"
    private val link = "vless://11111111-1111-4111-8111-111111111111@server.example:443#First"

    @Test fun inspectionHidesTheTokenAndSavingFetchesOneResponse(): Unit = runBlocking {
        var requests = 0
        val importer = ImportCoordinator { url, _ ->
            requests++
            assertThat(url).isEqualTo(source)
            RemoteTextFetcher.Result.Ok(link + "\ninvalid line", "text/plain", mapOf("profile-update-interval" to "12"))
        }
        val display = requireNotNull(ImportInspection.read(source))
        assertThat(display.kind).contains("example.test")
        assertThat(display.toString()).doesNotContain("private")
        assertThat(requests).isEqualTo(0)
        val result = importer.importUrl(" $source ") as ImportResult.Success
        assertThat(requests).isEqualTo(1)
        assertThat(result.drafts.single().subscriptionUrl).isEqualTo(source)
        assertThat(result.skipped).hasSize(1)
        assertThat(result.updateIntervalHours).isEqualTo(12)
        val named = importer.withDisplayName(result, "Test") as ImportResult.Success
        assertThat(named.skipped).isEqualTo(result.skipped)
        assertThat(named.updateIntervalHours).isEqualTo(result.updateIntervalHours)
    }

    @Test fun automaticJsonAndFailureNeverRequireASecondFetch(): Unit = runBlocking {
        var calls = 0
        val importer = ImportCoordinator { _, _ ->
            calls++
            if (calls == 1) {
                RemoteTextFetcher.Result.Ok(
                    """{"type":"vless","server":"node.example","server_port":443,"uuid":"11111111-1111-4111-8111-111111111111"}""",
                    "application/json"
                )
            } else {
                RemoteTextFetcher.Result.Err("Нет ответа")
            }
        }
        val result = importer.importUrl(source) as ImportResult.Success
        assertThat(result.drafts.single().name).doesNotContain("private")
        assertThat(calls).isEqualTo(1)
        assertThat(importer.importUrl(source)).isInstanceOf(ImportResult.Failure::class.java)
        assertThat(calls).isEqualTo(2)
    }

    @Test fun deduplicationKeepsCommentsOrderAndDistinctNames() {
        val renamed = link.replace("First", "Second")
        val raw = "# list\r\n$link\r\n $link \r\n\r\n$renamed\r\nunknown"
        val display = requireNotNull(ImportInspection.read(raw))
        assertThat(display.repeated).isEqualTo(1)
        assertThat(display.toString()).doesNotContain("11111111")
        val clean = ImportInspection.withoutRepeatedLinks(raw)
        assertThat(clean).isEqualTo("# list\r\n$link\r\n\r\n$renamed\r\nunknown")
        assertThat(ImportInspection.withoutRepeatedLinks(clean)).isEqualTo(clean)
    }
}
