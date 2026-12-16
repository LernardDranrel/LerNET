package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.NormalizedOutbound
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostProbeIndexTest {
    private val now = 145_000_000L
    private val network = BoostNetwork.identify("fixture1", "Мобильная сеть")
    private val second = BoostNetwork.identify("fixture2", "Мобильная сеть")
    private val members = listOf("a" to "Франкфурт", "b" to "Амстердам")
    private val watch = requireNotNull(BoostService.draft("m", "Почта", "mail.test", "https://mail.test/health"))
    private val old = watch.copy(probeUrl = "https://mail.test/private-test-only")
    private fun sample(service: BoostService = watch, id: String = "a") =
        BoostObservation("test", service.id, service.probeUrl, id, network, now - 50, BoostOutcome.REPLY, 10, "first")
    private fun index(rows: List<BoostObservation>, services: List<BoostService> = listOf(watch)) =
        BoostProbeIndex("test", services, rows, now)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anEarlyReplyAndEarlyResetSurviveDeferredOpeningOfTheArchive() = runTest {
        val file = Files.createTempDirectory("lernet-probe-open").resolve("fixture.jsonl")
        val background = StandardTestDispatcher(testScheduler)
        BoostJournal(file) { now }.record(sample())
        val pending = BoostJournal.openAsync(this, file, { now }, background)
        assertTrue(pending.loading.value)
        pending.record(sample(id = "b"))
        assertFalse(pending.loading.value)
        testScheduler.runCurrent()
        assertEquals(listOf("a", "b"), pending.observations.value.map { it.profileId })
        val second = BoostJournal.openAsync(this, file, { now }, background)
        assertTrue(second.clear("test"))
        testScheduler.runCurrent()
        assertTrue(second.observations.value.isEmpty())
        assertTrue(BoostJournal(file) { now }.observations.value.isEmpty())
        second.record(sample())
        val latest = BoostJournal.openAsync(this, file, { now }, background)
        assertTrue(latest.loading.value)
        testScheduler.runCurrent()
        assertFalse(latest.loading.value)
        assertEquals(1, latest.observations.value.size)
    }

    @Test fun anEditedAddressDoesNotLoseOlderSamplesOrBringThemIntoTheNewScore() {
        val history = index(
            listOf(
                sample(old), sample(),
                sample().copy(folderId = "other", serviceId = "other"),
                sample().copy(atMs = now - BoostJournal.DAY_MS - 1, serviceId = "yesterday"),
                sample().copy(atMs = now + 1, serviceId = "tomorrow")
            )
        )
        assertEquals(2, history.targets.size)
        val primary = requireNotNull(history.selected(null, null))
        assertEquals("Почта", primary.label)
        assertEquals(1, primary.attempts(null))
        val earlier = history.targets.single { it.previous }
        assertEquals("Прежний · mail.test", earlier.label)
        assertEquals(1, earlier.attempts(null))
        assertNotEquals(primary.key, earlier.key)
        assertSame(earlier, history.selected(earlier.key, null))
        assertEquals(earlier.key, index(listOf(sample(old))).selected(null, null)?.key)
        assertFalse(earlier.key.contains("private-test-only"))
        assertFalse(sample(old).toString().contains("private-test-only"))
    }

    @Test fun livePathOnlyAppearsForTheInstalledAddressScopeFolderAndNetwork() {
        val installed = BoostInstallation(listOf(watch), true, true, emptyMap())
        val status = BoostServiceStatus("a", BoostPhase.RESERVE, "NL", "DE")
        val activity = BoostActivity("test", network, mapOf(watch.id to status), installed = installed)
        val index = index(listOf(sample(), sample(old)))
        val point = index.targets.single { !it.previous }
        val paths = index.livePaths(activity, null)
        assertEquals(setOf(point.key), paths.keys)
        assertSame(status, paths.getValue(point.key).status)
        assertFalse(paths.getValue(point.key).automatic)
        assertSame(status, index.livePaths(activity, network.id).getValue(point.key).status)
        assertTrue(index.livePaths(activity, second.id).isEmpty())
        val shifted = watch.copy(domains = watch.domains + "more.test")
        val invalid = listOf(
            activity.copy(folderId = "other"),
            activity.copy(installed = installed.copy(services = listOf(shifted))),
            activity.copy(installed = installed.copy(services = listOf(old))),
            activity.copy(installed = null),
            activity.copy(pauseReason = "Paused"),
            activity.copy(resetFailed = true),
            activity.copy(network = null),
            activity.copy(services = emptyMap()),
            null
        )
        invalid.forEach { assertTrue(index.livePaths(it, null).isEmpty()) }
    }

    @Test fun automaticStatusCannotFollowAnExpiredNameOrAnEditedService() {
        val installed = BoostInstallation(emptyList(), true, true, emptyMap())
        val status = BoostServiceStatus("b", BoostPhase.CHECKING)
        val active = BoostActivity("test", network, mapOf(watch.id to status), discovered = listOf(watch), installed = installed)
        val history = index(listOf(sample()))
        val path = history.livePaths(active, null).getValue(history.targets.single().key)
        assertTrue(path.automatic)
        assertSame(status, path.status)
        assertTrue(history.livePaths(active.copy(discovered = emptyList()), null).isEmpty())
        assertTrue(history.livePaths(active.copy(installed = installed.copy(automatic = false)), null).isEmpty())
        assertTrue(index(listOf(sample()), emptyList()).livePaths(active, null).isEmpty())
        assertTrue(index(listOf(sample()), listOf(old)).livePaths(active, null).isEmpty())
    }

    @Test fun failedChecksKeepOnlyTheReasonAndNeverMixAnotherNetworkOrAnotherExit() {
        val expected = mapOf(
            "certificate verification failed" to BoostIssue.CERTIFICATE,
            "tls handshake failed" to BoostIssue.TLS,
            "dns lookup failed" to BoostIssue.DNS,
            "dial failed" to BoostIssue.CONNECTION,
            "network is unreachable" to BoostIssue.UNREACHABLE,
            "connection interrupted" to BoostIssue.INTERRUPTED,
        )
        expected.forEach { (text, issue) ->
            assertEquals(BoostProbe(BoostOutcome.ERROR, issue = issue), BoostProbe.failure(text))
        }
        assertEquals(BoostOutcome.TIMEOUT, BoostProbe.failure("i/o timeout").outcome)
        val raw = "Head https://timeout.example/private-token: unclassified failure"
        assertEquals(BoostProbe(BoostOutcome.ERROR), BoostProbe.failure(raw))
        val directory = Files.createTempDirectory("lernet-probe-diagnostics")
        val file = directory.resolve("fixture.jsonl")
        try {
            val earlier = sample().copy(outcome = BoostOutcome.ERROR, delayMs = null)
            Files.write(file, listOf(Json.encodeToString(earlier)))
            val log = BoostJournal(file) { now }
            val issue = BoostProbe.failure("certificate verification failed").issue
            log.record(earlier.copy(atMs = now - 7, issue = issue))
            log.record(earlier.copy(profileId = "b", atMs = now - 3, issue = BoostProbe.failure(raw).issue))
            log.record(sample().copy(atMs = now, network = second))
            val restored = BoostJournal(file) { now }.observations.value
            assertEquals(4, restored.size)
            assertFalse(Files.readString(file).contains("private-token"))
            val index = index(restored)
            val chosen = index.targets.single()
            val filtered = index.table(chosen, network.id, members)
            assertEquals(BoostIssue.CERTIFICATE, filtered.rows.first().latest?.issue)
            assertNull(filtered.rows.last().latest?.issue)
            assertEquals(listOf(null, issue, null), filtered.latest.map { it.issue })
            assertEquals(BoostOutcome.REPLY, index.table(chosen, null, members).rows.first().latest?.outcome)
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(directory)
        }
    }

    @Test fun manualAddressPathsAreRemovedFromNewAndExistingLocalHistoryWithRankingsIntact() {
        val file = Files.createTempDirectory("lernet-probe-privacy").resolve("fixture.jsonl")
        Files.write(file, listOf(Json.encodeToString(sample(old))))
        val cold = BoostJournal(file) { now }
        assertFalse(cold.storageError.value)
        assertFalse(Files.readString(file).contains("private-test-only"))
        val earlier = cold.observations.value.single()
        assertEquals("https://mail.test/", earlier.probeUrl)
        assertEquals(sample(old).addressKey, earlier.addressKey)
        cold.record(sample())
        val serialized = Files.readString(file)
        assertFalse(serialized.contains("/health"))
        val restored = BoostJournal(file) { now }.observations.value
        assertEquals(2, restored.size)
        assertEquals(2, index(restored).targets.size)
        assertEquals(sample().addressKey, restored.last().addressKey)
        assertEquals("Почта", index(restored).selected(null, null)?.label)
        val candidates = listOf("b", "a").map { BoostCandidate(it, it, null, "first", null) }
        val route = BoostServiceRoute(watch, "check")
        val plan = BoostPlan("test", listOf(route), candidates, "block", false)
        val path = ServicePath(route, plan)
        // The only measured candidate should beat the unmeasured one on a tie after a restart.
        assertEquals("a", path.ranked(restored.takeLast(1), network, now).first().profileId)
    }

    @Test fun noWinnerAcrossNetworksTiesShortSeriesOrDifferentVersionsOfTheSameCassette() {
        fun rows(id: String, ok: Int, attempts: Int) = List(attempts) { n ->
            sample(id = id).let {
                if (n < ok) it else it.copy(outcome = BoostOutcome.ERROR, delayMs = null)
            }
        }
        fun score(values: List<BoostObservation>, network: String? = null, live: Map<String, String> = emptyMap()) =
            index(values).run { table(targets.single(), network, members, live) }
        val values = rows("a", 9, 10) + rows("b", 5, 5)
        assertEquals("Амстердам", score(values).mostReplies?.label)
        assertNull(score(values.dropLast(1)).mostReplies)
        assertNull(score(rows("a", 5, 5) + rows("b", 10, 10)).mostReplies)
        val mixed = values + sample().copy(network = second)
        assertTrue(score(mixed).splitNetworks)
        assertNull(score(mixed).mostReplies)
        assertEquals("Амстердам", score(mixed, network.id).mostReplies?.label)
        assertEquals(2, index(mixed).networks.map { it.label }.distinct().size)
        assertEquals(index(mixed).networks, index(mixed.reversed()).networks)
        val changed = score(values, live = mapOf("a" to "first", "b" to "replaced"))
        assertNull(changed.mostReplies)
        assertEquals(3, changed.rows.size)
        assertEquals(0, changed.rows.first { it.label == "Амстердам" }.counts.attempts)
        assertTrue(changed.latest.any { "прежняя версия" in it.label })
        assertEquals(12, changed.latest.size)
        val both = score(values + sample(id = "b").copy(fingerprint = "replaced"))
        assertEquals(3, both.rows.size)
        assertNull(both.mostReplies)
    }

    @Test fun aDifferentVersionMeasuredAtAnotherServiceStillMakesTheOldVersionUncertain() {
        val news = watch.copy(id = "news", name = "Новости")
        val past = List(5) { sample().copy(atMs = now - 7_000) } + List(5) {
            sample(id = "b").copy(atMs = now - 7_000, outcome = BoostOutcome.TIMEOUT, delayMs = null)
        }
        val index = index(past + sample(news).copy(fingerprint = "changed"), listOf(watch, news))
        val first = index.targets.single { it.label == "Почта" }
        val offline = index.table(first, network.id, members)
        assertNull(offline.mostReplies)
        assertEquals(5, offline.rows.single { it.label == "Франкфурт · версия 1" }.counts.attempts)
        assertEquals(
            "Франкфурт · версия 2",
            index.table(index.targets.single { it.label == "Новости" }, null, members).latest.single().label
        )
        val active = mapOf("a" to "changed", "b" to "first")
        val latest = index.table(first, network.id, members, active)
        assertEquals(5, latest.rows.single { it.label == "Франкфурт · прежняя версия 1" }.counts.attempts)
        assertEquals(0, latest.rows.single { it.label == "Франкфурт" }.counts.attempts)
        assertNull(latest.mostReplies)
    }

    @Test fun aRealNameWithAVersionSuffixCannotAliasAnotherExitInTableOrDetails() {
        val people = listOf("a" to "Узел", "b" to "Узел · прежняя версия 1")
        val readings = index(listOf(sample(), sample(id = "b")))
        val report = readings.table(readings.targets.single(), null, people, mapOf("a" to "new", "b" to "first"))
        assertEquals(3, report.rows.map { it.label }.distinct().size)
        assertEquals(2, report.latest.map { it.label }.distinct().size)
        assertEquals(report.latest.map { it.label }.toSet(), report.rows.filter { it.counts.attempts > 0 }.map { it.label }.toSet())
    }

    @Test fun aTrafficOnlySourceCannotRenumberTheSameExitOrAccidentallyWinTheComparison() {
        val cable = BoostNetwork.identify("other", "Мобильная сеть")
        val current = BoostRevision("a", "new-private-reference")
        val old = BoostRevision("a", "first")
        val previous = sample().copy(atMs = now - 480_000)
        val records = List(5) { previous } + List(5) {
            sample(id = "b").copy(outcome = BoostOutcome.ERROR, delayMs = null)
        }
        val periods = listOf(
            BoostPeriod("test", second, current, now - 180_000, BoostTrafficCounts(6, 3)),
            BoostPeriod("test", network, old, now - 600_000, BoostTrafficCounts(8, 8)),
            BoostPeriod("elsewhere", cable, BoostRevision("b", "foreign"), now - 900_000, BoostTrafficCounts(2, 0)),
        )
        fun report(sources: BoostTrafficSources) = BoostProbeIndex("test", listOf(watch), records, now, sources)
        val traffic = BoostTrafficSources.from("test", periods)
        assertFalse(traffic.toString().contains(current.fingerprint))
        val selected = report(traffic)
        assertEquals(2, selected.trafficNetworks.map { it.label }.distinct().size)
        assertEquals(selected.networks.single(), selected.trafficNetworks.single { it.id == network.id })
        assertEquals(1, selected.networks.size)
        val offline = selected.table(selected.targets.single(), null, members)
        val labels = selected.labels(members, emptyMap())
        assertNull(offline.mostReplies)
        assertEquals("Франкфурт · версия 1", labels.title(old))
        assertEquals("Франкфурт · версия 2", labels.title(current))
        assertEquals(labels.title(old), offline.rows.first().label)
        assertEquals(labels.title(old), offline.latest.last().label)
        val live = mapOf("a" to current.fingerprint, "b" to "first")
        assertNull(selected.services(null, members, live).single().mostReplies)
        assertEquals("Франкфурт · прежняя версия 1", selected.labels(members, live).title(old))
        assertEquals("Франкфурт", selected.labels(members, live).title(current))
        val elsewhere = report(BoostTrafficSources.from("elsewhere", periods))
        assertTrue(elsewhere.trafficNetworks.isEmpty())
        assertEquals("Франкфурт", elsewhere.services(null, members).single().mostReplies?.label)
        assertEquals(traffic, BoostTrafficSources.from("test", periods.map { it.copy(counts = BoostTrafficCounts(11, 0)) }))
    }

    @Test fun withoutARunningSessionOnlyMeasuredMembersOfThisFolderNeedTheirSavedVersion() = runTest {
        val secret = "private-test-value"
        val known = NormalizedOutbound("exit", "proxy", "socks", secret)
        val matching = boostFingerprint(secret)
        val records = List(5) { sample().copy(fingerprint = matching) } + List(5) {
            sample(id = "b").copy(fingerprint = matching, outcome = BoostOutcome.ERROR, delayMs = null)
        } + sample(id = "removed")
        val selected = index(records)
        val roster = members + ("unused" to "Не использован")
        val wanted = selected.measuredMembers(roster)
        assertEquals(setOf("a", "b"), wanted)
        val reads = mutableListOf<String>()
        fun current(a: NormalizedOutbound?) = SavedBoostExits.from(listOf("b", "a", "unused", "removed"), { it }) {
            reads += it
            if (it == "a") a else known
        }
        val library = current(known)
        assertFalse(library.toString().contains(secret))
        val active = library.fingerprints(wanted)
        assertEquals(listOf("b", "a"), reads)
        fun table(versions: Map<String, String?>) = selected.table(selected.targets.single(), null, roster, versions)
        assertEquals("Франкфурт", table(active).mostReplies?.label)
        val updated = current(known.copy(singBoxJson = "another")).fingerprints(wanted)
        val past = table(updated)
        assertNull(past.mostReplies)
        assertEquals(5, past.rows.single { it.label == "Франкфурт · прежняя версия 1" }.counts.attempts)
        assertEquals(0, past.rows.single { it.label == "Франкфурт" }.counts.attempts)
        assertNull(table(current(null).fingerprints(wanted)).mostReplies)
        assertNull(table(wanted.associateWith { null }).mostReplies)
        assertTrue(library.fingerprints(emptySet()).isEmpty())
    }

    @Test fun equalNamesAndRetiredMembersKeepDistinctRowsWithAndWithoutTheFolder() {
        val selected = index(listOf(sample(), sample(id = "b"), sample(id = "c"), sample(id = "d")))
        val labels = listOf("a" to "Выход", "b" to "Выход")
        val table = selected.table(selected.targets.single(), null, labels)
        assertEquals(4, table.rows.map { it.label }.distinct().size)
        assertEquals(4, table.latest.map { it.label }.distinct().size)
        assertEquals(4, selected.table(selected.targets.single(), null, emptyList()).rows.size)
        val large = selected.table(selected.targets.single(), null, labels + List(600) { "n$it" to "Место $it" })
        assertEquals(600, large.hiddenEmpty)
        assertEquals(4, large.rows.size)
        assertNull(selected.table(index(emptyList()).targets.single(), null, labels).mostReplies)
    }

    @Test fun serviceOverviewAndDetailUseTheSameComparableExitsAndNeverExposeTheRequestPath() {
        val missing = watch.copy(id = "music", name = "Музыка", probeUrl = "https://music.test/")
        val readings = List(6) { sample() } + List(3) { sample(id = "b") } +
            List(2) { sample(id = "b").copy(outcome = BoostOutcome.TIMEOUT, delayMs = null) } +
            sample(id = "b").copy(network = second, outcome = BoostOutcome.ERROR, delayMs = null) +
            sample(old).copy(outcome = BoostOutcome.ERROR, delayMs = null) +
            sample().copy(folderId = "other", outcome = BoostOutcome.TIMEOUT) +
            sample().copy(atMs = now - BoostJournal.DAY_MS - 1, outcome = BoostOutcome.TIMEOUT)
        val index = index(readings, listOf(watch, missing))
        val active = mapOf("a" to "first", "b" to "first")
        for (source in listOf(null, network.id, second.id, "gone")) {
            for (installed in listOf(active, active + ("b" to "new"), emptyMap())) {
                val overview = index.services(source, members, installed)
                assertEquals(index.targets.size, overview.size)
                for ((i, target) in index.targets.withIndex()) {
                    val table = index.table(target, source, members, installed)
                    val summary = overview[i]
                    assertEquals(target.key, summary.key)
                    assertEquals(target.attempts(source), summary.attempts)
                    assertEquals(table.rows.sumOf { it.counts.replies }, summary.replies)
                    assertEquals(table.rows.sumOf { it.counts.timeouts }, summary.timeouts)
                    assertEquals(table.mostReplies?.label, summary.mostReplies?.label)
                    assertEquals(table.mostReplies?.counts, summary.mostReplies?.counts)
                    assertEquals(table.splitNetworks, summary.splitNetworks)
                    assertFalse("private-test-only" in summary.label || "private-test-only" in summary.toString())
                }
            }
        }
        val all = index.services(null, members)
        val mail = all.first { it.label == watch.name }
        assertEquals(12, mail.attempts)
        assertEquals(9, mail.replies)
        assertEquals(2, mail.timeouts)
        assertEquals(1, mail.errors)
        assertTrue(mail.hasFailures)
        assertTrue(mail.splitNetworks)
        assertNull(mail.mostReplies)
        assertFalse(all.first { it.label == missing.name }.hasFailures)
        assertEquals(1, all.single { it.previous }.errors)
        val wired = index.services(network.id, members, active).first()
        assertEquals("Франкфурт", wired.mostReplies?.label)
        assertEquals(6, wired.mostReplies?.counts?.replies)
        assertEquals(0, wired.errors)
        assertNull(index.services(network.id, members, active + ("a" to "new")).first().mostReplies)
    }

    @Test fun visuallyIdenticalNamesReserveExistingNumbersAcrossCaseDifferences() {
        val entries = listOf("Офис", "офис", "Офис · №1")
        val sources = entries.mapIndexed { i, name -> BoostNetwork.identify("network-$i", name) }
        val names = BoostProbeIndex.uniqueNetworkLabels(sources).map { it.label.lowercase() }
        assertEquals(setOf("офис · №1", "офис · №2", "офис · №3"), names.toSet())
    }

    @Test fun generatedLabelsMustNotCollideWithNamesThatAlreadyContainOrdinalNumbers() {
        val entries = listOf("Офис", "Офис", "Офис · №1")
        val sources = entries.mapIndexed { i, name -> BoostNetwork.identify("network-$i", name) }
        assertEquals(3, BoostProbeIndex.uniqueNetworkLabels(sources).map { it.label }.distinct().size)
        val existing = entries.mapIndexed { i, name -> watch.copy(id = "service-$i", name = name) }
        val index = index(listOf(sample(existing.first())), existing)
        assertEquals(3, index.services(null, members).map { it.label }.distinct().size)
        assertTrue("Офис · №1" in index.targets.map { it.label })
        val exits = listOf("a" to entries[0], "b" to entries[1], "c" to entries[2])
        assertEquals(3, index.table(index.targets.first(), null, exits).rows.map { it.label }.distinct().size)
    }
}
