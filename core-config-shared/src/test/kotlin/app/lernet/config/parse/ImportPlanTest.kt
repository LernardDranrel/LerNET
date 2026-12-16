package app.lernet.config.parse

import app.lernet.config.model.ServerCertificate
import app.lernet.config.net.RemoteTextFetcher
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ImportPlanTest {
    private val url = "https://example.test/KEEP_PRIVATE?key=KEEP_PRIVATE"
    private val link = "trojan://KEEP_PRIVATE@one.example.test:443#KEEP_PRIVATE"
    private val json = """{
        "name":"KEEP_PRIVATE","outbounds":[
            {"type":"trojan","tag":"KEEP_PRIVATE","password":"KEEP_PRIVATE","server":"one.example","server_port":443},
            {"type":"socks","tag":"backup","server":"two.example","server_port":444},
            {"type":"selector","tag":"KEEP_PRIVATE"},
            {"type":"direct","tag":"KEEP_PRIVATE"}
        ],
        "dns":{"servers":[{"type":"local","tag":"KEEP_PRIVATE"}]},
        "inbounds":[{"type":"tun"}],"route":{"rules":[{"outbound":"KEEP_PRIVATE"}]},
        "KEEP_PRIVATE":{"url":"vless://KEEP_PRIVATE@example.test"}
    }
    """.trimIndent()

    @Test fun reviewDistinguishesCertificatePinningFromDisabledVerificationWithoutPrintingThePin() {
        val hash = "a1".repeat(32)
        val source = "hy2://KEEP_PRIVATE@one.example:443?insecure=1"
        val pinned = requireNotNull(ImportPlan.review("$source&pinSHA256=$hash"))
        assertThat(pinned.canSubmit).isTrue()
        assertThat(pinned.inspection.detail).contains("только по отпечатку")
        assertThat(pinned.inspection.detail).doesNotContain("KEEP_PRIVATE")
        assertThat(pinned.inspection.detail).doesNotContain(hash)
        val unsafe = requireNotNull(ImportPlan.review(source))
        assertThat(unsafe.inspection.warning).isTrue()
        assertThat(unsafe.inspection.detail).contains("Без проверки сертификата")
        val invalid = requireNotNull(ImportPlan.review("$source&pinSHA256=deadbeef"))
        assertThat(invalid.canSubmit).isFalse()
        val out = pinned.ready!!.drafts.single().outbounds.single().singBoxJson
        val roundtrip = requireNotNull(ImportPlan.review(out))
        assertThat(roundtrip.canSubmit).isTrue()
        assertThat(roundtrip.inspection.detail).contains("только по отпечатку")
        assertThat(ImportPlan.review(out.replace(hash, "abc"))!!.canSubmit).isFalse()
        assertThat(ImportPlan.review(out.replace("\"enabled\":true", "\"enabled\":true,\"insecure\":true"))!!.canSubmit).isFalse()
        val chained = requireNotNull(ImportPlan.review(source.replace("insecure=1", "pinSHA256=$hash")))
        assertThat(chained.inspection.detail).contains("дополнительно по отпечатку")
    }

    @Test fun nullAndEscapedKeySettingsDoNotHideDisabledVerification() {
        val raw = """{"type":"trojan","tag":"x","password":"KEEP_PRIVATE","server":"one.example","server_port":443,
            "tls":{"enabled":true,"insecure":true,"certificate_public_key_sha256":null}}"""
        val plan = requireNotNull(ImportPlan.review(raw))
        assertThat(plan.canSubmit).isTrue()
        assertThat(plan.inspection.warning).isTrue()
        assertThat(plan.inspection.detail).contains("Без проверки сертификата")
        assertThat(plan.inspection.detail).doesNotContain("KEEP_PRIVATE")
        val escaped = raw.replace("insecure", "insec\\u0075re")
        assertThat(ServerCertificate.read(escaped)?.check).isEqualTo(ServerCertificate.Check.UNVERIFIED)
        assertThat(ServerCertificate.read(raw)?.check).isEqualTo(ServerCertificate.Check.UNVERIFIED)
        assertThat(ServerCertificate.read(raw.replace(""""enabled":true""", """"enabled":false"""))).isNull()
    }

    @Test fun publicKeysUseTheNativeSingleValueOrListShapeAndNeverExposeTheDigestsInThePlan() {
        val raw = """{"type":"trojan","tag":"x","password":"KEEP_PRIVATE","server":"one.example","server_port":443,
            "tls":{"enabled":true,"certificate_public_key_sha256":KEYS}}"""
        val first = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 0x11 })
        val second = List(32) { 34 }.toString()
        val key = "11".repeat(32)
        val case = raw.replace("KEYS", """["$first",$second,"$first"]""")
        val trust = requireNotNull(ServerCertificate.read(case))
        assertThat(trust.check).isEqualTo(ServerCertificate.Check.PUBLIC_KEYS)
        assertThat(trust.publicKeys).containsExactly(key, "22".repeat(32)).inOrder()
        assertThat(trust.sha256).isNull()
        val plan = requireNotNull(ImportPlan.review(case))
        assertThat(plan.canSubmit).isTrue()
        assertThat(plan.inspection.detail).contains("открытый ключ")
        assertThat(plan.inspection.detail + trust).doesNotContain("KEEP_PRIVATE")
        assertThat(plan.inspection.detail + trust).doesNotContain(key)
        assertThat(plan.inspection.detail + trust).doesNotContain(first)
        val one = requireNotNull(ServerCertificate.read(raw.replace("KEYS", """"$first"""")))
        val bytes = List(32) { 17 }.toString()
        for (form in listOf(bytes, "[$bytes]", """["$first"]""")) {
            assertThat(ServerCertificate.read(raw.replace("KEYS", form))).isEqualTo(one)
            assertThat(ImportPlan.review(raw.replace("KEYS", form))!!.canSubmit).isTrue()
        }
        // Listable[[]byte] reads [] as a single zero-length key. This cannot authenticate a server.
        for (bad in listOf("[]", "[null]", "[0,1]", List(32) { 256 }.toString(), """["$first","oops"]""", "\"\"")) {
            assertThat(ImportPlan.review(raw.replace("KEYS", bad))!!.canSubmit).isFalse()
        }
    }

    @Test fun previewCountsActualOutputWithoutEchoingNamesKeysOrUnsupportedParts() {
        val plan = requireNotNull(ImportPlan.review(json))
        val data = requireNotNull(plan.ready)
        assertThat(plan.guess.mode).isEqualTo(GuessedMode.JSON_PASTE)
        val screen = plan.inspection
        assertThat(screen.cassettes).isEqualTo(data.drafts.size)
        assertThat(screen.exits).isEqualTo(2)
        assertThat(screen.sourceDns).isEqualTo(1)
        assertThat(screen.unused).isEqualTo(5)
        assertThat(screen.detail).contains("первый выход")
        assertThat(screen.detail).contains("правила")
        assertThat(data.drafts.single().extensionsJson).contains("route")
        assertThat(data.drafts.single().outbounds.first().id).isEqualTo(data.drafts.single().selectedOutboundId)
        assertThat(plan.canSubmit).isTrue()
        assertThat(plan.canName).isTrue()
        assertThat(plan.toString() + screen).doesNotContain("KEEP_PRIVATE")
    }

    @Test fun downloadRequiresAnActionThenFreezesThatExactResponseUntilTheDraftChanges(): Unit = runBlocking {
        var requests = 0
        val importer = ImportCoordinator { address, _ ->
            assertThat(address).isEqualTo(url)
            when (++requests) {
                1 -> RemoteTextFetcher.Result.Err("Нет ответа")
                2 -> RemoteTextFetcher.Result.Ok(link, "text/plain", mapOf("profile-update-interval" to "6"))
                else -> error("Duplicate fetch")
            }
        }
        val start = requireNotNull(ImportPlan.review(url))
        assertThat(start.needsDownload).isTrue()
        assertThat(start.ready).isNull()
        assertThat(requests).isEqualTo(0)
        val retry = start.download(importer)
        assertThat(retry.errors.single().message).contains("Нет ответа")
        assertThat(retry.needsDownload).isTrue()
        val accepted = retry.download(importer)
        assertThat(accepted.canName).isFalse()
        assertThat(accepted.needsDownload).isFalse()
        assertThat(accepted.ready?.drafts?.single()?.subscriptionUrl).isEqualTo(url)
        assertThat(accepted.ready?.updateIntervalHours).isEqualTo(6)
        assertThat(accepted.download(importer)).isSameInstanceAs(accepted)
        assertThat(accepted.toString() + accepted.inspection).doesNotContain("KEEP_PRIVATE")
        assertThat(requests).isEqualTo(2)
        assertThat(ImportPlan.review(link)?.inspection?.remote).isFalse()
    }

    @Test fun anExplicitUnencryptedFeedKeepsItsWarningBeforeFetchAndBeforeSavingTheResponse(): Unit = runBlocking {
        val address = url.replace("https://", "http://")
        var requests = 0
        val importer = ImportCoordinator { actual, _ ->
            requests++
            assertThat(actual).isEqualTo(address)
            RemoteTextFetcher.Result.Ok(link, "text/plain", emptyMap())
        }
        val pending = requireNotNull(ImportPlan.review(address))
        fun warned(plan: ImportPlan) {
            assertThat(plan.inspection.warning).isTrue()
            assertThat(plan.inspection.detail).contains("HTTP без шифрования")
            assertThat(plan.toString() + plan.inspection).doesNotContain("KEEP_PRIVATE")
        }
        warned(pending)
        assertThat(pending.needsDownload).isTrue()
        assertThat(pending.ready).isNull()
        assertThat(requests).isEqualTo(0)
        val fetched = pending.download(importer)
        warned(fetched)
        assertThat(fetched.ready?.drafts).hasSize(1)
        assertThat(fetched.download(importer)).isSameInstanceAs(fetched)
        assertThat(requests).isEqualTo(1)
    }

    @Test fun arraysBomAndExplicitLocalSubscriptionStayLocal() {
        val many = """[{"type":"socks","server":"one.example","server_port":443},{"type":"direct"}]"""
        val plan = requireNotNull(ImportPlan.review("\uFEFF$many"))
        assertThat(plan.guess.mode).isEqualTo(GuessedMode.JSON_PASTE)
        assertThat(plan.ready!!.drafts.single().outbounds).hasSize(1)
        assertThat(ImportPlan.review(many, GuessedMode.SUBSCRIPTION)?.ready?.drafts?.single()?.subscriptionUrl).isNull()
        val mixed = requireNotNull(ImportPlan.review("# list\n$link\n\n// comment\nbroken\n$link"))
        assertThat(mixed.ready!!.skipped.single().number).isEqualTo(5)
        assertThat(mixed.canName).isFalse()
        assertThat(mixed.inspection.repeated).isEqualTo(1)
        assertThat(mixed.inspection.cassettes).isEqualTo(2)
        assertThat(mixed.inspection.detail).contains("Пропустим строк · 1")
    }

    @Test fun invalidObjectsUrlsAndForcedModesNeverLeadToNetworkOrCommit(): Unit = runBlocking {
        val importer = ImportCoordinator { _, _ -> error("must not fetch") }
        for (invalid in listOf(
            "https://", "http:///wrong", "https://example.test/a b",
            "https://example.test/\rx", "https://example.test/\tsplit", "https://example.test/\n$link", "file:///test"
        )) {
            assertThat(ImportHint.isHttpUrl(invalid)).isFalse()
            assertThat(importer.importUrl(invalid)).isInstanceOf(ImportResult.Failure::class.java)
            val plan = requireNotNull(ImportPlan.review(invalid, GuessedMode.JSON_URL)).download(importer)
            assertThat(plan.canSubmit).isFalse()
        }
        for (invalid in listOf("""{"type":{}}""", """{"type":"  "}""", """{"outbounds":[{"type":9}]}""", "[", "wrong")) {
            val plan = requireNotNull(ImportPlan.review(invalid, GuessedMode.JSON_PASTE))
            assertThat(plan.canSubmit).isFalse()
            assertThat(plan.errors).isNotEmpty()
        }
        assertThat(ImportPlan.review("http://server.test/sub")!!.inspection.warning).isTrue()
    }

    @Test fun strictInputBoundariesAreMeasuredOnTheActualByteStream() {
        val bytes = "\uFEFF  Конфиг  ".toByteArray()
        assertThat(ImportText.read(bytes.inputStream(), bytes.size)).isEqualTo("Конфиг")
        assertThat(runCatching { ImportText.read(bytes.inputStream(), bytes.size - 1) }.exceptionOrNull())
            .isInstanceOf(ImportText.TooLarge::class.java)
        for (bad in listOf(byteArrayOf(65, -62), byteArrayOf(65, 0), " \t".toByteArray())) {
            assertThat(runCatching { ImportText.read(bad.inputStream()) }.exceptionOrNull())
                .isInstanceOf(ImportText.Unreadable::class.java)
        }
        val samples = listOf(2048, 2049, 4096, 4097, Int.MAX_VALUE).map { ImportText.qrSample(1, it) }
        assertThat(samples).containsExactly(1, 2, 2, 4, 1_048_576).inOrder()
    }
}
