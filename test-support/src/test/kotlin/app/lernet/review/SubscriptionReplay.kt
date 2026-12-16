package app.lernet.review

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportPlan
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionApproval
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.subscription.SubscriptionInUse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/** Identical interleavings against Room + Android preferences and the Windows store. No external I/O. */
abstract class SubscriptionReplay : AutoCloseable {
    protected val url = "https://updates.example.test/PRIVATE?auth=PRIVATE"
    protected val bookPath: Path = Files.createTempDirectory("lernet-feed").resolve("subscriptions.json")
    private val book = SubscriptionBook(bookPath)
    private val original = "trojan://PRIVATE@127.0.0.1:3101#Alpha"
    private val replacement = "trojan://PRIVATE@127.0.0.1:3102#Beta"
    private val requests = AtomicInteger()

    @Volatile private var reply: String? = original

    @Volatile private var hold: Pair<CountDownLatch, CountDownLatch>? = null
    protected val source = RemoteTextFetcher { request, _ ->
        check(request == url)
        requests.incrementAndGet()
        hold?.let { (ready, release) ->
            ready.countDown()
            check(release.await(18, TimeUnit.SECONDS))
        }
        reply?.let { RemoteTextFetcher.Result.Ok(it, "text/plain", mapOf("profile-update-interval" to "6")) }
            ?: RemoteTextFetcher.Result.Err("Нет ответа")
    }
    protected var mountedId: String? = null
    protected abstract suspend fun preview(plan: ImportPlan): ImportPlan
    protected abstract suspend fun save(plan: ImportPlan): Boolean
    protected abstract suspend fun configs(): List<SubscribedConfig>
    protected abstract suspend fun remove()
    protected abstract suspend fun schedule(hours: Int?)
    protected abstract suspend fun waitForConnection(enabled: Boolean)
    protected abstract val approval: SubscriptionApproval
    protected abstract suspend fun refresh(automatic: Boolean): String

    private suspend fun preview() = preview(requireNotNull(ImportPlan.review(url)))
    private fun entry() = book.entry(url)
    private fun due(): SubscriptionEntry = book.update(url) {
        it.copy(lastSuccessMs = 1, lastAttemptMs = 1, scheduledSinceMs = 0, jitterMs = 0)
    }
    private suspend fun seed(): SubscribedConfig {
        val plan = preview()
        assertTrue(plan.inspection.detail.contains("Создадим папку"))
        assertTrue(save(plan))
        assertEquals(6, entry()?.intervalHours)
        return configs().single()
    }

    private suspend fun pending(automatic: Boolean, checkWhileHeld: suspend () -> Unit): String = coroutineScope {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        hold = started to release
        val query = async(Dispatchers.IO) { refresh(automatic) }
        try {
            assertTrue(started.await(12, TimeUnit.SECONDS))
            withTimeout(6_000) { checkWhileHeld() }
            assertFalse(query.isCompleted)
        } finally {
            hold = null
            release.countDown()
        }
        withTimeout(10_000) { query.await() }
    }

    private val firstPin = "1a".repeat(32)
    private val secondPin = "2b".repeat(32)
    private fun feed(pin: String?) = "hy2://PRIVATE@127.0.0.1:3101?insecure=1" +
        pin?.let { "&pinSHA256=$it" }.orEmpty() + "#Alpha"

    suspend fun aBackgroundUpdateCannotRemoveTheLastCertificateCheck() {
        reply = feed(firstPin)
        val before = seed()
        assertTrue(firstPin in before.outbounds.single().singBoxJson)
        due()
        reply = feed(null)
        val message = approval.attach().use { withTimeout(12_000) { refresh(true) } }
        assertTrue(entry()!!.needsReview)
        assertEquals(mapOf("UNVERIFIED" to 1), entry()!!.history.first().reviewCounts)
        assertTrue(message, "Отключится проверка сертификата" in message)
        assertFalse(bookPath.toFile().readText().contains(firstPin))
        assertEquals(before, configs().single())
        assertTrue(message, "сертификат" in message)
        assertFalse("PRIVATE" in message || firstPin in message)
        assertEquals(2, requests.get())
        assertEquals("", refresh(true))
        assertEquals(2, requests.get())
        val update = preview()
        assertTrue(update.inspection.warning)
        assertEquals(1, update.inspection.certificates.size)
        assertTrue("Без проверки сертификата" in update.inspection.detail)
        assertTrue(save(update))
        assertFalse(firstPin in configs().single().outbounds.single().singBoxJson)
        assertEquals(3, requests.get())
    }

    private suspend fun nextOffer() = withTimeout(15_000) {
        requireNotNull(approval.pending.first { it != null })
    }

    suspend fun confirmOnlyTheCheckedCertificateChange() = coroutineScope {
        reply = feed(firstPin)
        val before = seed()
        reply = feed(secondPin)
        val registration = approval.attach()
        try {
            val read = async(Dispatchers.IO) { refresh(false) }
            val dismissed = nextOffer()
            assertEquals("updates.example.test", dismissed.host)
            assertFalse("PRIVATE" in dismissed.toString())
            assertEquals(firstPin, dismissed.changes.single().before?.sha256)
            assertEquals(secondPin, dismissed.changes.single().after?.sha256)
            approval.reply(dismissed, false)
            val notice = read.await()
            assertTrue(notice, "Изменится отпечаток сертификата" in notice)
            assertFalse("PRIVATE" in notice || firstPin in notice || secondPin in notice)
            assertEquals(mapOf("REPLACED" to 1), entry()!!.history.first().reviewCounts)
            assertEquals(before, configs().single())
            assertTrue(entry()!!.needsReview)

            val apply = async(Dispatchers.IO) { refresh(false) }
            val offered = nextOffer()
            approval.reply(dismissed, true)
            assertSame(offered, approval.pending.value)
            reply = feed(null)
            approval.reply(offered, true)
            assertTrue(apply.await().contains("обновлена"))
            val current = configs().single()
            assertEquals(before.id, current.id)
            assertEquals(before.selectedOutboundId, current.selectedOutboundId)
            assertTrue(secondPin in current.outbounds.single().singBoxJson)
            assertFalse(entry()!!.needsReview)
            assertEquals(3, requests.get())

            val late = async(Dispatchers.IO) { refresh(false) }
            val changed = nextOffer()
            withTimeout(12_000) { remove() }
            approval.reply(changed, true)
            assertTrue(late.await().contains("изменилась"))
            assertTrue(configs().isEmpty())
            assertNull(entry())
            assertNull(approval.pending.value)
        } finally {
            registration.close()
        }
    }

    suspend fun closingTheReviewKeepsProtectionAndReturnsTheUpdateSlot() = coroutineScope {
        reply = feed(firstPin)
        val before = seed()
        reply = feed(null)
        val read = async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) { refresh(false) }
        val offer = approval.attach().use {
            read.start()
            nextOffer()
        }
        approval.reply(offer, true)
        val notice = withTimeout(12_000) { read.await() }
        assertTrue(notice, "Отключится проверка сертификата" in notice)
        assertEquals(mapOf("UNVERIFIED" to 1), entry()!!.history.first().reviewCounts)
        assertEquals(before, configs().single())
        assertNull(approval.pending.value)
        reply = feed(firstPin).replace("PRIVATE@", "PRIVATE-2@")
        assertTrue(refresh(false).contains("обновлена"))
        assertFalse(entry()!!.needsReview)
        assertEquals(3, requests.get())
    }

    suspend fun deletionBeatsFailureAndSuccess() {
        for (next in listOf(null, replacement)) {
            reply = original
            seed()
            reply = next
            val result = pending(automatic = false) {
                remove()
                assertNull(entry())
                assertTrue(runCatching { schedule(3) }.isFailure)
                assertTrue(runCatching { waitForConnection(true) }.isFailure)
            }
            assertTrue(result.contains("изменилась"))
            assertNull(entry())
            assertTrue(configs().isEmpty())
            assertFalse(bookPath.toFile().readText().contains("PRIVATE"))
        }
        assertEquals(4, requests.get())
    }

    suspend fun anAutomaticRequestCannotFollowTheConnectionThroughARebuild() {
        val first = seed()
        val before = due()
        reply = replacement
        try {
            val result = pending(automatic = true) {
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
            }
            assertEquals("", result)
            assertEquals(first, configs().single())
            assertEquals(before, entry())
            assertTrue(refresh(true).contains("обновлена"))
            assertEquals("Beta", configs().single().name)
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    suspend fun connectionRequirementIsLocalAndSurvivesAChangeOfInterval() {
        val first = seed()
        val before = due()
        reply = replacement
        assertFalse(before.waitForLerNet)
        waitForConnection(true)
        schedule(3)
        val guarded = before.copy(localHours = 3, waitForLerNet = true)
        assertEquals(guarded, entry())
        assertEquals("", refresh(true))
        assertEquals(first, configs().single())
        assertEquals(guarded, entry())
        assertEquals(1, requests.get())
        assertTrue(refresh(false).contains("обновлена"))
        assertEquals("Beta", configs().single().name)
        val after = due()
        assertTrue(after.waitForLerNet)
        assertEquals(3, after.localHours)
        assertEquals("", refresh(true))
        waitForConnection(false)
        assertEquals(after.copy(waitForLerNet = false), entry())
        assertTrue(refresh(true).isNotBlank())
        assertEquals(3, requests.get())
    }

    suspend fun connectionRequirementCanBeEnabledDuringADirectUpdate() {
        val first = seed()
        val before = due()
        reply = replacement
        assertEquals("", pending(automatic = true) { waitForConnection(true) })
        assertEquals(before.copy(waitForLerNet = true), entry())
        assertEquals(first, configs().single())
        assertEquals("", refresh(true))
        assertEquals(2, requests.get())
    }

    suspend fun manualModeBeatsScheduledResult() {
        val first = seed()
        val before = due()
        reply = replacement
        assertEquals(
            "",
            pending(automatic = true) {
                assertTrue(refresh(false).contains("Уже обновляем"))
                schedule(0)
            }
        )
        assertEquals(before.copy(localHours = 0), entry())
        assertEquals(first, configs().single())
        assertEquals("", refresh(true))
        assertEquals(2, requests.get())
        assertTrue(refresh(false).contains("обновлена"))
        assertEquals("Beta", configs().single().name)
        assertTrue(entry()!!.manualOnly)
    }

    suspend fun disappearanceOfActiveMemberIsDeferredAsOneUpdate() {
        val first = seed()
        reply = replacement
        val preview = preview()
        assertTrue(preview.inspection.warning)
        assertTrue(preview.inspection.detail.contains("Удалится · 1"))
        assertFalse(preview.inspection.toString().contains("PRIVATE"))
        mountedId = first.id
        assertFalse(save(preview))
        assertEquals(SubscriptionInUse.DESCRIPTION, refresh(false))
        assertTrue(entry()!!.waitingForIdle)
        assertEquals(1, entry()!!.blockedProfileIds.size)
        due()
        assertEquals("", refresh(true))
        assertEquals(3, requests.get())
        assertEquals(first, configs().single())
        mountedId = null
        assertTrue(refresh(true).contains("обновлена"))
        assertFalse(entry()!!.waitingForIdle)
        assertEquals("Beta", configs().single().name)
        assertFalse(save(preview))
        assertEquals(4, requests.get())
    }

    suspend fun previewCommitsOnlyTheReviewedDelta() {
        val early = preview()
        val first = seed()
        assertFalse(save(early))
        reply = "$original\n$replacement"
        val preview = preview()
        assertTrue(preview.inspection.detail.contains("Добавится · 1"))
        assertTrue(preview.discardResponse().needsDownload)
        assertEquals(1, preview.inspection.adding)
        assertTrue(preview.reviewedChanges!!.removes.isEmpty())
        reply = null
        assertTrue(save(preview))
        assertEquals(3, requests.get())
        assertEquals(setOf("Alpha", "Beta"), configs().map { it.name }.toSet())
        assertTrue(first in configs())
        assertFalse(save(preview))
        assertTrue(refresh(false).contains("Нет ответа"))
        assertTrue(entry()!!.history.first().readFailed)
        remove()
        assertFalse(save(preview))
        assertNull(entry())
    }
}
