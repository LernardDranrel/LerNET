package app.lernet.config.subscription

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.parse.ImportResult
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.parse.SubscriptionParser
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

class SubscriptionRefreshTest {
    private fun outbound(id: String, server: String, uuid: String = "u1") =
        NormalizedOutbound(id, "proxy", "vless", """{"type":"vless","tag":"proxy","server":"$server","server_port":443,"uuid":"$uuid"}""")

    private fun draft(name: String, server: String, uuid: String = "u1"): ImportedProfileDraft {
        val o = outbound("new-$name", server, uuid)
        return ImportedProfileDraft(name, ProfileSource.SUBSCRIPTION, listOf(o), o.id, "https://sub")
    }

    private fun config(id: String, name: String, server: String, uuid: String = "u1") =
        SubscribedConfig(id, name, listOf(outbound("o-$id", server, uuid)), "o-$id")

    private fun origin(c: SubscribedConfig) = SubscriptionOrigin(c.name, SubscriptionRefresh.hashOf(c.outbounds))

    private fun fromLink(query: String, name: String = "node"): ImportedProfileDraft {
        val link = "hy2://PRIVATE@one.example:443?$query#$name"
        return ImportPlan.review(link)!!.ready!!.drafts.single()
    }

    @Test fun aRefreshComparesTheRetainedExitRatherThanItsPositionOrTemporaryImportId() {
        val first = "pinSHA256=" + "a8".repeat(32)
        val second = "pinSHA256=" + "bc".repeat(32)
        fun check(before: String, after: String): List<CertificateChange> {
            val old = fromLink(before)
            val stored = SubscribedConfig("id", old.name, old.outbounds, old.selectedOutboundId)
            val current = listOf(stored)
            return SubscriptionRefresh.plan(current, listOf(fromLink(after)), emptyMap()).certificates
        }
        assertThat(check(first, "$first&sni=other.example")).isEmpty()
        assertThat(check("$first&insecure=1", first)).isEmpty()
        assertThat(check("insecure=1", "$first&insecure=1")).isEmpty()
        assertThat(check(first, "$first&insecure=1").single().reason).isEqualTo(CertificateChange.Reason.PIN_ONLY)
        assertThat(check(first, "insecure=0").single().reason).isEqualTo(CertificateChange.Reason.REMOVED)
        assertThat(check(first, second).single().reason).isEqualTo(CertificateChange.Reason.REPLACED)
        assertThat(check("insecure=0", "insecure=1").single().reason).isEqualTo(CertificateChange.Reason.UNVERIFIED)
        val a = fromLink(first).outbounds.single().copy(id = "a", tag = "a")
        val b = fromLink(second).outbounds.single().copy(id = "b", tag = "b")
        val existing = listOf(SubscribedConfig("id", "node", listOf(a, b), a.id))
        val keep = fromLink(first).copy(outbounds = listOf(b.copy(id = "b2"), a.copy(id = "a2")), selectedOutboundId = "b2")
        val previous = SubscriptionRefresh.plan(existing, listOf(keep), emptyMap())
        assertThat(previous.certificates).isEmpty()
        val alternate = fromLink("insecure=1", "extra")
        val unpinned = alternate.outbounds.single().copy(tag = "b")
        val weakened = keep.copy(outbounds = listOf(unpinned, a.copy(id = "a2")))
        val plan = SubscriptionRefresh.plan(existing, listOf(alternate, weakened), emptyMap())
        assertThat(plan.certificates.map { it.reason }).containsExactly(
            CertificateChange.Reason.NEW_UNVERIFIED, CertificateChange.Reason.UNVERIFIED,
        ).inOrder()
        assertThat(plan.certificates.map { it.cassette to it.exit }).containsExactly(1 to 1, 2 to 1).inOrder()
        assertThat(plan.certificates.last().before?.sha256).isEqualTo("bc".repeat(32))
        assertThat(CertificateChange.summary(plan.certificates)).doesNotContain("PRIVATE")
    }

    private fun compareTls(first: String, second: String): List<CertificateChange> {
        fun endpoint(tls: String) = outbound("stable", "one.example").let {
            it.copy(singBoxJson = it.singBoxJson.dropLast(1) + tls + "}")
        }
        val old = SubscribedConfig("id", "work", listOf(endpoint(first)), "stable")
        val latest = draft("work", "one.example").copy(
            outbounds = listOf(endpoint(second).copy(id = "incoming")), selectedOutboundId = "incoming"
        )
        return SubscriptionRefresh.plan(listOf(old), listOf(latest), emptyMap()).certificates
    }

    @Test fun aMatchedExitCannotDropItsActiveTlsDuringAnUnattendedRefresh() {
        val active = ""","tls":{"enabled":true}"""
        for (next in listOf("", ""","tls":{"enabled":false}""", ""","tls":{"server_name":"one.example"}""")) {
            val decisions = compareTls(active, next)
            assertThat(decisions).hasSize(1)
            assertThat(decisions.single().reason.label).contains("TLS")
            assertThat(compareTls(next, active)).isEmpty()
            assertThat(compareTls(next, "")).isEmpty()
        }
        val changedName = ""","tls":{"enabled":true,"server_name":"two.example"}"""
        assertThat(compareTls(active, changedName)).isEmpty()
    }

    @Test fun publicKeyPinChangesAreReviewedButTheOrderOfAnUnchangedSetIsIrrelevant() {
        val first = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 0x11 })
        val second = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 0x22 })
        val ordinary = ""","tls":{"enabled":true}"""
        fun withKeys(values: String) = ""","tls":{"enabled":true,"certificate_public_key_sha256":$values}"""
        val initial = withKeys("""["$first","$second"]""")
        assertThat(compareTls(initial, withKeys("""["$second","$first","$first"]"""))).isEmpty()
        assertThat(compareTls(withKeys(""""$first""""), withKeys("""["$first"]"""))).isEmpty()
        val replaced = compareTls(initial, withKeys("""["$second"]"""))
        assertThat(replaced).hasSize(1)
        assertThat(compareTls(initial, ordinary)).hasSize(1)
        assertThat(compareTls(ordinary, initial)).hasSize(1)
        assertThat(CertificateChange.summary(replaced)).doesNotContain(first)
        assertThat(CertificateChange.summary(replaced)).doesNotContain(second)
    }

    @Test fun aScheduledTlsDowngradeWaitsForReviewEvenWithNoEditorOnScreen(): Unit = runBlocking {
        val url = "https://sub.example/PRIVATE"
        val feed = """{"name":"work","outbounds":[{"type":"trojan","tag":"edge","server":"one.example",
            "server_port":443,"password":"PRIVATE","tls":{"enabled":true}}]}"""
        val result = SubscriptionParser.parse(feed, url) as ImportResult.Success
        val old = result.drafts.single()
        val original = SubscribedConfig("id", old.name, old.outbounds, old.selectedOutboundId)
        val reply = feed.replace(""""enabled":true""", """"enabled":false""")
        val coordinator = ImportCoordinator { _, _ -> RemoteTextFetcher.Result.Ok(reply, "application/json", emptyMap()) }
        val book = SubscriptionBook(Files.createTempDirectory("lernet-client-check").resolve("ledger.json"))
        var now = 1_000L
        val updater = SubscriptionUpdater(coordinator, book, now = { now }, random = Random(1))
        assertThat(updater.due(setOf(url))).isEmpty()
        now += 86_400_000L
        val attempt = requireNotNull(updater.begin(url, listOf(original), scheduled = true))
        val answer = attempt.use { it.prepare() }
        assertThat(answer).isInstanceOf(SubscriptionUpdater.Prepared.NeedsReview::class.java)
        assertThat(updater.approval.pending.value).isNull()
        val pending = answer as SubscriptionUpdater.Prepared.NeedsReview
        assertThat(pending.counts).containsExactly("TLS_DISABLED", 1)
        updater.waitForReview(url, pending)
        val event = book.entry(url)!!.history.first()
        assertThat(event.reviewCounts).containsExactly("TLS_DISABLED", 1)
        assertThat(event.toString()).doesNotContain("one.example")
        assertThat(event.toString()).doesNotContain("PRIVATE")
        assertThat(book.entry(url)?.needsReview).isTrue()
        assertThat(book.entry(url)?.lastMessage).contains("отключится TLS")
        assertThat(book.entry(url)?.lastMessage).doesNotContain("PRIVATE")
        assertThat(updater.due(setOf(url))).isEmpty()
    }

    @Test fun pendingSummaryCountsEachExitOnceAndNeverEchoesUnknownKeys() {
        val entries = mapOf("TLS_DISABLED" to 2, "KEYS_CHANGED" to 1, "PRIVATE" to 9, "REPLACED" to -1)
        val message = SubscriptionApproval.postponed(entries)
        assertThat(message).contains("отключится TLS · 2")
        assertThat(message).contains("отпечатки открытых ключей · 1")
        assertThat(message).doesNotContain("PRIVATE")
        assertThat(message).doesNotContain("-1")
        assertThat(SubscriptionApproval.summary(emptyMap())).contains("проверка сертификата")
    }

    @Test fun shelfNoticesFollowTheBookWithoutReadingTheProviderOrRevealingItsKey(): Unit = runBlocking {
        val path = Files.createTempDirectory("lernet-shelf-book").resolve("book.json")
        val url = "https://sub.example/PRIVATE"
        val book = SubscriptionBook(path)
        val changes = book.notices.produceIn(this)
        try {
            suspend fun next() = withTimeout(5_000) { changes.receive() }
            assertThat(next()[url]).isNull()
            book.update(url) { it.withReceipt(RefreshReceipt(1, needsReview = true)) }
            val notice = next()
            assertThat(notice[url]).isEqualTo(SubscriptionNotice.REVIEW)
            assertThat(notice["https://sub.example/other"]).isNull()
            assertThat(notice.toString()).doesNotContain("PRIVATE")
            assertThat(SubscriptionBook(path).notices.first()[url]).isEqualTo(SubscriptionNotice.REVIEW)
            book.update(url) { it.withReceipt(RefreshReceipt(2, waitingForIdle = true)) }
            assertThat(next()[url]).isEqualTo(SubscriptionNotice.WAITING)
            book.update(url) { it.withReceipt(RefreshReceipt(3)) }
            assertThat(next()[url]).isNull()
            book.update(url) { it.copy(failedSinceSuccess = true).withReceipt(RefreshReceipt(4, readFailed = true)) }
            assertThat(next()[url]).isNull()
            book.update(url) { it.withReceipt(RefreshReceipt(5, saveFailed = true)) }
            assertThat(next()[url]).isEqualTo(SubscriptionNotice.FAILED)
            book.forget(url)
            assertThat(next()[url]).isNull()
            Files.writeString(path, "damaged")
            val damaged = SubscriptionBook(path).notices.first()
            assertThat(damaged[url]).isEqualTo(SubscriptionNotice.UNREADABLE)
            assertThat(damaged[null]).isNull()
            assertThat(Files.readString(path)).isEqualTo("damaged")
        } finally {
            changes.cancel()
        }
    }

    @Test fun anUnconfirmedAnswerKeepsTheNormalReviewIntervalInsteadOfRetryingAtEveryTick() {
        val old = SubscriptionEntry("private", lastSuccessMs = 1, lastAttemptMs = 31_000_000L, intervalHours = 2)
        val entry = old.withReceipt(RefreshReceipt(old.lastAttemptMs, needsReview = true))
        assertThat(entry.needsReview).isTrue()
        assertThat(SubscriptionSchedule.dueAt(entry)).isEqualTo(old.lastAttemptMs + 7_200_000L)
        assertThat(SubscriptionSchedule.dueAt(entry.copy(localHours = 0))).isEqualTo(Long.MAX_VALUE)
        val normal = entry.withReceipt(RefreshReceipt(32_000_000L, changed = 1))
        assertThat(normal.needsReview).isFalse()
    }

    @Test fun newKeyKeepsIdSelectionAndOutboundId() {
        val de = config("a", "Германия", "de.example")
        val plan = SubscriptionRefresh.plan(listOf(de), listOf(draft("Германия", "de.example", uuid = "u2")), mapOf("a" to origin(de)))
        val update = plan.updates.single()
        assertThat(update.id).isEqualTo("a")
        assertThat(update.selectedOutboundId).isEqualTo("o-a")
        assertThat(update.outbounds.single().id).isEqualTo("o-a")
        assertThat(update.outbounds.single().singBoxJson).contains("u2")
        assertThat(update.name).isNull()
        assertThat(plan.adds).isEmpty()
        assertThat(plan.removes).isEmpty()
    }

    @Test fun serverMovedButNameStaysIsMatchedByName() {
        val de = config("a", "Германия", "old.example")
        val plan = SubscriptionRefresh.plan(listOf(de), listOf(draft("Германия", "new.example")), mapOf("a" to origin(de)))
        assertThat(plan.updates.single().outbounds.single().singBoxJson).contains("new.example")
    }

    @Test fun renamedByProviderIsMatchedByServerAndRenamed() {
        val de = config("a", "DE", "de.example")
        val plan = SubscriptionRefresh.plan(listOf(de), listOf(draft("Германия 1", "de.example")), mapOf("a" to origin(de)))
        assertThat(plan.updates.single().name).isEqualTo("Германия 1")
    }

    @Test fun localRenameIsReplacedByTheRemoteName() {
        val imported = config("a", "DE", "de.example")
        val renamed = imported.copy(name = "Мой сервер")
        val plan = SubscriptionRefresh.plan(listOf(renamed), listOf(draft("DE", "de.example", uuid = "u2")), mapOf("a" to origin(imported)))
        assertThat(plan.updates.single().name).isEqualTo("DE")
        assertThat(plan.origins.getValue("a").name).isEqualTo("DE")
    }

    @Test fun localServerEditsAreReplaced() {
        val imported = config("a", "DE", "de.example")
        val edited = imported.copy(outbounds = listOf(outbound("o-a", "my.example")))
        val plan = SubscriptionRefresh.plan(listOf(edited), listOf(draft("DE", "de.example", uuid = "u2")), mapOf("a" to origin(imported)))
        assertThat(plan.updates.single().outbounds.single().singBoxJson).contains("de.example")
        assertThat(plan.updates.single().outbounds.single().singBoxJson).contains("u2")
    }

    @Test fun goneConfigsAreRemoved() {
        val keep = config("keep", "A", "a.example")
        val chosen = config("chosen", "B", "b.example")
        val tuned = config("tuned", "C", "c.example")
        val plain = config("plain", "D", "d.example")
        val all = listOf(keep, chosen, tuned, plain)
        val fresh = listOf(draft("A", "a.example"), draft("E", "e.example"))
        val plan = SubscriptionRefresh.plan(all, fresh, all.associate { it.id to origin(it) })
        assertThat(plan.removes).containsExactly("chosen", "tuned", "plain")
        assertThat(plan.adds.map { it.name }).containsExactly("E")
        assertThat(plan.unchanged).isEqualTo(1)
        assertThat(plan.removalHeld).isFalse()
    }

    @Test fun muchShorterAnswerRemovesNothing() {
        val all = (1..6).map { config("c$it", "S$it", "s$it.example") }
        val plan = SubscriptionRefresh.plan(all, listOf(draft("Подписка истекла", "0.0.0.0")), all.associate { it.id to origin(it) })
        assertThat(plan.removes).isEmpty()
        assertThat(plan.removalHeld).isTrue()
        assertThat(plan.summary(null)).contains("старые конфиги не удалены")
    }

    @Test fun configsFromOlderVersionWithoutOriginTakeTheRemoteNameAndData() {
        val old = config("a", "Мой DE", "de.example")
        val plan = SubscriptionRefresh.plan(listOf(old), listOf(draft("DE", "de.example", uuid = "u9")), emptyMap())
        assertThat(plan.updates.single().name).isEqualTo("DE")
        assertThat(plan.updates.single().outbounds.single().singBoxJson).contains("u9")
        assertThat(plan.origins.getValue("a").name).isEqualTo("DE")
    }

    @Test fun hashIgnoresKeyOrderAndTag() {
        val a = NormalizedOutbound("1", "proxy", "vless", """{"type":"vless","tag":"proxy","server":"h","server_port":1}""")
        val b = NormalizedOutbound("2", "x", "vless", """{"server_port":1,"server":"h","tag":"other","type":"vless"}""")
        assertThat(SubscriptionRefresh.hashOf(listOf(a))).isEqualTo(SubscriptionRefresh.hashOf(listOf(b)))
    }

    @Test fun scheduleUsesHeaderOrTwelveHoursWithShift() {
        assertThat(SubscriptionSchedule.headerHours("6")).isEqualTo(6)
        assertThat(SubscriptionSchedule.headerHours("0.5")).isEqualTo(1)
        assertThat(SubscriptionSchedule.headerHours("abc")).isNull()
        assertThat(SubscriptionSchedule.headerHours("100000")).isEqualTo(SubscriptionSchedule.MAX_HOURS)
        val entry = SubscriptionEntry("u", lastSuccessMs = 1_000L, jitterMs = 5L)
        assertThat(SubscriptionSchedule.dueAt(entry)).isEqualTo(1_000L + 12 * 3_600_000L + 5L)
        assertThat(SubscriptionSchedule.dueAt(entry.copy(intervalHours = 2))).isEqualTo(1_000L + 2 * 3_600_000L + 5L)
        val failed = entry.copy(failedSinceSuccess = true, lastAttemptMs = 50_000L)
        assertThat(SubscriptionSchedule.dueAt(failed)).isEqualTo(50_000L + SubscriptionSchedule.RETRY_MS + 5L)
        repeat(50) {
            assertThat(SubscriptionSchedule.jitter()).isIn(Range.closed(0L, SubscriptionSchedule.MAX_JITTER_MS))
        }
    }

    @Test fun changingOnlyTheProviderDnsIsAnUpdateAndReorderedExitsRetainBothIdentities() {
        val one = outbound("one", "one.example").copy(tag = "one")
        val two = outbound("two", "two.example").copy(tag = "two")
        val old = SubscribedConfig("profile", "pool", listOf(one, two), "two", dnsJson = """{"final":"old"}""")
        val fresh = draft("pool", "one.example").copy(
            outbounds = listOf(one.copy(id = "f1"), two.copy(id = "f2")),
            selectedOutboundId = "f1", dnsJson = """{"final":"new"}"""
        )
        val dnsOnly = SubscriptionRefresh.plan(listOf(old), listOf(fresh), emptyMap())
        val update = dnsOnly.updates.single()
        assertThat(update.dnsJson).isEqualTo(fresh.dnsJson)
        assertThat(update.selectedOutboundId).isEqualTo("two")
        assertThat(update.outbounds.map { it.id }).containsExactly("one", "two").inOrder()
        assertThat(runCatching { dnsOnly.requireCurrent(listOf(old.copy(dnsJson = null))) }.isFailure).isTrue()
        val reordered = fresh.copy(
            outbounds = listOf(
                two.copy(id = "x", tag = "other"),
                outbound("y", "one.example", "rotated").copy(tag = "one"), outbound("two", "new.example")
            )
        )
        val second = SubscriptionRefresh.plan(listOf(old), listOf(reordered), emptyMap()).updates.single()
        assertThat(second.selectedOutboundId).isEqualTo("two")
        assertThat(second.outbounds.take(2).map { it.id }).containsExactly("two", "one").inOrder()
        assertThat(second.outbounds.map { it.id }.distinct()).hasSize(3)
        assertThat(second.toString()).doesNotContain("rotated")
        assertThat(old.toString()).doesNotContain("example")
    }

    @Test fun updaterRemembersOriginsIntervalAndFailures(): Unit = runBlocking {
        val dir = Files.createTempDirectory("sub-book")
        val book = SubscriptionBook(dir.resolve("subscriptions.json"))
        var body = "trojan://pw@t.example.com:443#T"
        var now = 10_000L
        val coordinator = ImportCoordinator { _, _ ->
            RemoteTextFetcher.Result.Ok(body, "text/plain", mapOf("profile-update-interval" to "3"))
        }
        val updater = SubscriptionUpdater(coordinator, book, now = { now }, random = Random(1))
        val first = updater.begin("https://sub", emptyList())!!.use { it.prepare() } as SubscriptionUpdater.Prepared.Ready
        assertThat(first.plan.adds).hasSize(1)
        updater.applied(first, listOf("id-1"))
        val entry = book.entry("https://sub")!!
        assertThat(entry.intervalHours).isEqualTo(3)
        assertThat(entry.origins.keys).containsExactly("id-1")
        assertThat(updater.due(setOf("https://sub"))).isEmpty()
        now += 3 * 3_600_000L + SubscriptionSchedule.MAX_JITTER_MS
        assertThat(updater.due(setOf("https://sub"))).containsExactly("https://sub")
        body = ""
        val failed = updater.begin("https://sub", emptyList())!!.use { it.prepare() }
        assertThat(failed).isInstanceOf(SubscriptionUpdater.Prepared.Failed::class.java)
        assertThat(book.entry("https://sub")).isEqualTo(entry)
        updater.failedToRead("https://sub")
        assertThat(book.entry("https://sub")!!.failedSinceSuccess).isTrue()
        assertThat(updater.due(setOf("https://sub"))).isEmpty()
        now += SubscriptionSchedule.RETRY_MS + SubscriptionSchedule.MAX_JITTER_MS
        updater.deferred("https://sub", setOf("id-1"))
        assertThat(book.entry("https://sub")!!.waitingForIdle).isTrue()
        assertThat(book.entry("https://sub")!!.failedSinceSuccess).isFalse()
        assertThat(updater.begin("https://sub", emptyList(), scheduled = true)).isNull()
        now += SubscriptionSchedule.RETRY_MS + SubscriptionSchedule.MAX_JITTER_MS
        updater.begin("https://sub", emptyList(), scheduled = true)!!.use { attempt ->
            assertThat(attempt.blocked).containsExactly("id-1")
            book.schedule("https://sub", 0)
            assertThat(attempt.canCommit(emptyList())).isFalse()
        }
        updater.begin("https://sub", emptyList())!!.use { assertThat(it.blocked).isEmpty() }
        updater.applied(first, listOf("id-1"))
        assertThat(book.entry("https://sub")!!.blockedProfileIds).isEmpty()
        assertThat(book.entry("https://sub")!!.manualOnly).isTrue()
    }

    @Test fun subscriptionImportedBeforeRefreshesStartsItsScheduleWithoutAFetch() {
        val dir = Files.createTempDirectory("sub-book")
        val book = SubscriptionBook(dir.resolve("subscriptions.json"))
        val updater = SubscriptionUpdater(ImportCoordinator { _, _ -> error("must not fetch") }, book, now = { 5L })
        assertThat(updater.due(setOf("https://old"))).isEmpty()
        val restored = book.entry("https://old")!!
        assertThat(restored.lastSuccessMs).isEqualTo(0L)
        assertThat(restored.scheduledSinceMs).isEqualTo(5L)
        assertThat(SubscriptionSchedule.dueAt(restored)).isAtLeast(5L + SubscriptionSchedule.intervalMs(null))
    }

    @Test fun skippedLinesDoNotEraseAnUnmatchedExitAndConcurrentChangesInvalidateThePlan() {
        val before = listOf(config("a", "NL", "nl.example"), config("b", "DE", "de.example"))
        val plan = SubscriptionRefresh.plan(
            before, listOf(draft("NL", "nl.example", "updated")),
            emptyMap(), incomplete = true
        )
        assertThat(plan.updates.single().id).isEqualTo("a")
        assertThat(plan.removalHeld).isTrue()
        assertThat(plan.removes).isEmpty()
        assertThat(plan.summary(null)).contains("Часть списка не удалось прочитать")
        plan.requireCurrent(before.reversed())
        assertThat(runCatching { plan.requireCurrent(before.take(1)) }.exceptionOrNull()).isInstanceOf(SubscriptionChanged::class.java)
        assertThat(runCatching { plan.requireCurrent(before.map { it.copy(name = "changed") }) }.isFailure).isTrue()
        assertThat(plan.toString()).doesNotContain("updated")
    }

    @Test fun invertedDuplicateNamesRetainEveryRouteAndAChosenSecondaryOutbound() {
        val profiles = (1..500).map { config("id-$it", "POOL", "server.example", "credential-$it") }
        val result = SubscriptionRefresh.plan(
            profiles,
            (500 downTo 1).map {
                draft("POOL", "server.example", "credential-$it")
            },
            emptyMap()
        )
        assertThat(result.unchanged).isEqualTo(500)
        assertThat(result.removes).isEmpty()
        assertThat(result.adds).isEmpty()
        val secondary = outbound("stable", "two.example").copy(tag = "two")
        val current = profiles.first().copy(
            outbounds = listOf(outbound("first", "one.example"), secondary),
            selectedOutboundId = secondary.id
        )
        val remote = draft("POOL", "one.example", "rotated-credential")
        val changed = remote.copy(outbounds = remote.outbounds + secondary.copy(id = "changed"))
        val update = SubscriptionRefresh.plan(listOf(current), listOf(changed), emptyMap()).updates.single()
        assertThat(update.outbounds.single { it.id == update.selectedOutboundId }.tag).isEqualTo("two")
    }

    @Test fun manualSchedulePersistsAcrossManualRefreshAndReceiptsContainOnlyCounts() {
        val path = Files.createTempDirectory("cadence").resolve("receipt.json")
        val url = "https://sub.example/private-value"
        var now = 15L
        val book = SubscriptionBook(path)
        val updater = SubscriptionUpdater(ImportCoordinator { _, _ -> error("must not fetch") }, book, now = { now })
        val paused = book.schedule(url, 0, now)
        assertThat(paused.manualOnly).isTrue()
        val source = ImportResult.Success(listOf(draft("Hidden heading", "server.example")))
        repeat(14) {
            now += 1_000L
            updater.imported(url, source, listOf("row"))
        }
        now += 20 * 24 * 3_600_000L
        assertThat(updater.due(setOf(url))).isEmpty()
        val reopened = SubscriptionBook(path)
        val entry = reopened.entry(url)!!
        assertThat(entry.localHours).isEqualTo(0)
        assertThat(entry.history).hasSize(12)
        assertThat(entry.history.first().timeMs).isEqualTo(14_015L)
        assertThat(entry.history.first().added).isEqualTo(1)
        assertThat(entry.history.toString()).doesNotContain("Hidden")
        assertThat(entry.toString()).doesNotContain("private-value")
        reopened.schedule(url, 6, now)
        assertThat(updater.due(setOf(url))).containsExactly(url)
        assertThat(reopened.schedule(url, null, now).localHours).isNull()
        assertThat(runCatching { reopened.schedule(url, -1) }.isFailure).isTrue()
        assertThat(SubscriptionSchedule.headerHours("Infinity")).isNull()
    }

    @Test fun anUnreadableScheduleDoesNotStartSilentAutomaticUpdatesOrOverwriteTheOriginalFile() {
        val source = Files.createTempDirectory("manual-only").resolve("book.json")
        val text = "damaged-private-entry"
        Files.writeString(source, text)
        val book = SubscriptionBook(source)
        val updater = SubscriptionUpdater(ImportCoordinator { _, _ -> error("must not fetch") }, book)
        assertThat(runCatching { updater.due(setOf("https://old")) }.isFailure).isTrue()
        val problem = runCatching { book.schedule("https://old", 6) }.exceptionOrNull()
        assertThat(problem).isNotNull()
        assertThat(problem!!.message).doesNotContain(text)
        assertThat(Files.readString(source)).isEqualTo(text)
    }

    @Test fun invalidLocalIntervalsStayPausedAndFutureTimestampsDoNotWrap() {
        val path = Files.createTempDirectory("manual-invalid").resolve("receipt.json")
        val book = SubscriptionBook(path)
        val source = """{"entries":[{"url":"https://demo.invalid/secret","localHours":-3}]}"""
        Files.writeString(path, source)
        assertThat(runCatching { book.read() }.isFailure).isTrue()
        assertThat(Files.readString(path)).isEqualTo(source)
        val future = SubscriptionEntry("local", lastSuccessMs = Long.MAX_VALUE - 10L)
        assertThat(SubscriptionSchedule.dueAt(future)).isEqualTo(Long.MAX_VALUE)
        val retry = future.copy(lastAttemptMs = 20).withReceipt(RefreshReceipt(20, waitingForIdle = true))
        assertThat(SubscriptionSchedule.dueAt(retry)).isEqualTo(20L + SubscriptionSchedule.RETRY_MS)
    }

    @Test fun planIfPresentIsNullOnlyOnFirstImport() {
        assertThat(SubscriptionRefresh.planIfPresent(emptyList(), listOf(draft("A", "a.example")), emptyMap())).isNull()
        val keep = config("keep", "A", "a.example")
        assertThat(
            SubscriptionRefresh.planIfPresent(listOf(keep), listOf(draft("A", "a.example")), mapOf("keep" to origin(keep)))
        ).isNotNull()
    }
}
