package app.lernet.config.redact

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalArchiveTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun frozenExtentBothRotationsUtf8AndLegacySecrets() {
        val old = folder.newFile("1.log").also { it.writeText("первый · password=PRIVATE\n") }
        val tail = folder.newFile("current.log").also { it.writeText("второй · https://example.test/PRIVATE\nтретий") }
        val output = ByteArrayOutputStream()
        JournalArchive.open(listOf(old, folder.root.resolve("missing"), tail)).use {
            tail.appendText(" · добавлен позже\n")
            assertThat(it.writeTo(output)).isEqualTo(3L)
        }
        val text = output.toString("UTF-8")
        assertThat(text).isEqualTo("первый · password:***\nвторой · https://example.test/***\nтретий\n")
    }

    @Test fun cappedTailStartingInsideAPrivateKeyInAnEarlierGenerationIsStillRedacted() {
        val old = folder.newFile("old.log").apply { writeText("-----BEGIN PRIVATE KEY-----\n") }
        val tail = folder.newFile("tail.log").apply { writeText("PRIVATE\n-----END PRIVATE KEY-----\nvisible\n") }
        val output = ByteArrayOutputStream()
        JournalArchive.open(listOf(old, tail)).use { it.writeTo(output, maxBytes = tail.length()) }
        assertThat(output.toString("UTF-8")).isEqualTo("***\n***\nvisible\n")
    }

    @Test fun ordinaryTrafficLinesStillApplyTheFullFieldFilterAndDoNotHideTheNextEvent() {
        val log = JournalRedactor()
        val native = "INFO [358 3ms] outbound/trojan[proxy]: outbound connection to api.example.net:443"
        val event = "LERNET_DIAG ev=folder_select kind=edge outcome=available src=1234"
        for (line in listOf(
            native,
            event,
            "proxyPassword=PRIVATE",
            "auth_str: PRIVATE and PRIVATE",
            "endpoint=https://api.example.net/PRIVATE",
            "cookie: PRIVATE; id=PRIVATE",
        )) {
            val redacted = log.record(line)
            assertThat(redacted).doesNotContain("PRIVATE")
            assertThat(redacted).isEqualTo(SecretRedactor.redact(line))
            assertThat(log.record(native)).isEqualTo(native)
        }
        assertThat(log.record("INFO • outcome=ready key=x proxyPassword:    \t")).isEqualTo("***")
        assertThat(log.record("PRIVATE")).isEqualTo("***")
        assertThat(log.record(event)).isEqualTo(event)
    }

    @Test fun independentReadersKeepOnlyTheirOwnBoundariesAndRecoverAfterTheClosingMarker() {
        val first = JournalRedactor()
        val second = JournalRedactor()
        assertThat(first.record("before\n-----BEGIN EC PRIVATE KEY-----\r\nPRIVATE")).isEqualTo("before\n***\n***")
        assertThat(second.record("ordinary entry\nproxy_username:")).isEqualTo("ordinary entry\n***")
        assertThat(first.record("PRIVATE\n-----END EC PRIVATE KEY-----\r\nafter")).isEqualTo("***\n***\nafter")
        assertThat(second.record("  \t\n\"PRIVATE\"\r\nnext")).isEqualTo("***\n***\nnext")
        assertThat(first.record("normal\nvisible")).isEqualTo("normal\nvisible")
    }

    @Test fun deeplyNestedOrQuotedValueCanEndSeveralCallbacksLaterWithoutRecursion() {
        val log = JournalRedactor()
        assertThat(log.record("\"credentials\": " + "[".repeat(80_000))).isEqualTo("***")
        assertThat(log.record("\"PRIVATE[\\\"}\"]")).isEqualTo("***")
        assertThat(log.record("]".repeat(79_999))).isEqualTo("***")
        assertThat(log.record("after nested")).isEqualTo("after nested")
        assertThat(log.record("\"proxyPassword\":\"PRIVATE\\\"")).isEqualTo("***")
        assertThat(log.record("PRIVATE\"")).isEqualTo("***")
        assertThat(log.record("after quoted")).isEqualTo("after quoted")
    }

    @Test fun anEscapedDocumentHasItsOwnStringBoundariesEvenAcrossSeparateWrites() {
        val log = JournalRedactor()
        assertThat(log.record("""json={\"pass\u0077ord\":\"PRIVATE""")).isEqualTo("***")
        assertThat(log.record("""PRIVATE\\\"""")).isEqualTo("***")
        assertThat(log.record("""PRIVATE\"}""")).isEqualTo("***")
        assertThat(log.record("ordinary before")).isEqualTo("ordinary before")
        assertThat(log.record("""{\"credentials\": {\"account\":\"PRIVATE\"}}""")).isEqualTo("***")
        assertThat(log.record("ordinary after")).isEqualTo("ordinary after")
    }

    @Test fun anEncodedFieldNameCanCrossAnOmittedFragmentWithoutLeakingOrMaskingLaterOutput() {
        val past = folder.newFile("1.log").apply {
            writeText("x".repeat(65_532) + "\"pa\\u0073sword\":\n")
        }
        val tail = folder.newFile("2.log").apply { writeText("\"PRIVATE\"\r\nв сети\n") }
        val result = ByteArrayOutputStream()
        JournalArchive.open(listOf(past, tail)).use { it.writeTo(result, tail.length()) }
        assertThat(result.toString("UTF-8")).isEqualTo("***\nв сети\n")
    }

    @Test fun aLabelInAnOmittedGenerationStillHidesTheNextValueAndNestedLines() {
        val old = folder.newFile("1.log").apply { writeText("old\n\"credentials\": {\n") }
        val tail = folder.newFile("2.log").apply {
            writeText(
                "\"value\": \"close } PRIVATE {\",\n\"other\": [\"PRIVATE\"]\n}\n" +
                    "\"proxyPassword\":\n  \"PRIVATE\",\nnormal after rotation\n",
            )
        }
        for (limit in listOf(tail.length(), old.length() + tail.length())) {
            val result = ByteArrayOutputStream()
            JournalArchive.open(listOf(old, tail)).use { it.writeTo(result, limit) }
            val safe = result.toString("UTF-8")
            assertThat(safe).doesNotContain("PRIVATE")
            assertThat(safe).contains("normal after rotation")
        }
    }

    @Test fun aPrivateKeyMarkerPastTheLineLimitCanStillProtectTheFollowingLines() {
        val old = folder.newFile("oversized.log").apply {
            writeText("x".repeat(131_067) + "-----BEGIN OPENSSH PRIVATE KEY-----\n")
        }
        val tail = folder.newFile("end.log").apply { writeText("PRIVATE\n-----END OPENSSH PRIVATE KEY-----\nvisible\n") }
        val result = ByteArrayOutputStream()
        JournalArchive.open(listOf(old, tail)).use { it.writeTo(result, tail.length()) }
        assertThat(result.toString("UTF-8")).isEqualTo("***\n***\nvisible\n")
    }

    @Test fun cutLinesAndOversizedRecordsAreNeverCopiedAsUnlabelledPayloads() {
        val file = folder.newFile("long.log")
        file.writeText(
            "a".repeat(75_000) + "PRIVATE\n-----BEGIN PRIVATE KEY-----\nPRIVATE\n-----END PRIVATE KEY-----\n" +
                "password=PRIVATE\nостаток\n"
        )
        fun export(limit: Long) = ByteArrayOutputStream().also { out ->
            JournalArchive.open(listOf(file)).use { it.writeTo(out, limit) }
        }.toString("UTF-8")
        assertThat(export(file.length())).doesNotContain("PRIVATE")
        val end = "остаток\n".toByteArray().size.toLong()
        assertThat(export(end)).isEqualTo("остаток\n")
        assertThat(export(end + 4)).isEqualTo("остаток\n")
        assertThat(export(end - 1)).isEmpty()
    }
}
