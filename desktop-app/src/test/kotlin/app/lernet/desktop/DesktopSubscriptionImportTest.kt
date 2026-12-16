package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsProperties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Headless Compose windows with synthetic files and clipboard. All HTTP is an injected response. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopSubscriptionImportTest : DesktopImportFixture() {
    @Test fun anUpdateThatDisablesTlsCanBePostponedWithoutReplacingTheWorkingProfile() = Fixture().use {
        with(it) {
            val raw = """{"name":"work","outbounds":[{"type":"trojan","tag":"edge","server":"one.example",
                "server_port":443,"password":"PRIVATE","tls":{"enabled":true}}]}"""
            feed = raw
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { "Кассет · 1" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            val original = store.load().profiles.single().selectedOutbound!!
            feed = raw.replace(""""enabled":true""", """"enabled":false""")
            controller.subscriptions.refresh(source)
            waitFor { find("subscription_approval") != null }
            assertTrue("отключится TLS" in texts())
            click("subscription_certificate_changes")
            waitFor { "После обновления · TLS выключен" in texts() }
            assertFalse("PRIVATE" in texts())
            shot("windows-subscription-tls-off-150")
            click("subscription_exit_close")
            click("subscription_postpone")
            waitFor { controller.subscriptions.entry(source)?.needsReview == true }
            val event = controller.subscriptions.entry(source)!!.history.first()
            assertEquals(mapOf("TLS_DISABLED" to 1), event.reviewCounts)
            assertFalse("PRIVATE" in event.toString())
            assertEquals(original, store.load().profiles.single().selectedOutbound)
            assertEquals(2, calls.get())
        }
    }

    @Test fun aSubscriptionCanRotateTheServerCertificateOnlyAfterASeparateReview() = Fixture().use {
        with(it) {
            val current = "a3".repeat(32)
            val rotated = "2f".repeat(32)
            val url = "hy2://PRIVATE@127.0.0.1:3101?insecure=1&pinSHA256="
            feed = url + current
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { "только по отпечатку" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            feed = url + rotated
            controller.subscriptions.refresh(source)
            waitFor { find("subscription_approval") != null }
            assertFalse("PRIVATE" in texts() || current in texts() || "A3A3" in texts())
            assertTrue(current in store.load().profiles.single().selectedOutbound!!.singBoxJson)
            shot("windows-subscription-certificates-150")
            click("subscription_certificate_changes")
            waitFor { "A3A3" in texts() && "2F2F" in texts() }
            assertFalse("PRIVATE" in texts())
            shot("windows-subscription-pins-150")
            click("subscription_exit_close")
            click("subscription_postpone")
            waitFor { controller.subscriptions.entry(source)?.needsReview == true }
            assertTrue(current in store.load().profiles.single().selectedOutbound!!.singBoxJson)

            open = true
            waitFor { find("import_input") != null }
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { find("subscription_certificate_changes") != null && enabled() }
            assertTrue("Изменится отпечаток" in texts())
            click("subscription_certificate_changes")
            waitFor { "2F2F" in texts() }
            click("subscription_exit_close")
            click("import_discard_response")
            waitFor { find("subscription_certificate_changes") == null }
            open = false
            draw()
            controller.subscriptions.refresh(source)
            waitFor { find("subscription_approval") != null }
            feed = null
            click("subscription_accept")
            waitFor { controller.subscriptions.entry(source)?.needsReview == false }
            assertTrue(rotated in store.load().profiles.single().selectedOutbound!!.singBoxJson)
            assertEquals(4, calls.get())
        }
    }

    @Test fun interruptingASlowSubscriptionKeepsTheDraftAndOnlyTheNextReplyCanBeSaved() = Fixture().use {
        it.interruptAndRetry()
    }

    private fun Fixture.interruptAndRetry() {
        val release = Array(2) { CountDownLatch(1) }
        val finished = CountDownLatch(1)
        beforeReply = { request ->
            check(release[request - 1].await(20, TimeUnit.SECONDS))
            if (request == 1) finished.countDown()
        }
        try {
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit", twice = true)
            waitFor { "Загружаем" in texts() && calls.get() == 1 }
            assertFalse(tag("import_cancel").config.contains(SemanticsProperties.Disabled))
            assertTrue("Ожидаем ответ" in texts())
            assertFalse("По кнопке" in texts())
            shot("windows-import-interrupt-150")
            click("import_cancel")
            assertTrue(open && enabled())
            assertNotNull(find("import_concealed"))
            feed = second
            click("import_submit")
            waitFor { calls.get() == 2 }
            release[0].countDown()
            waitFor { finished.count == 0L }
            repeat(12) { draw() }
            assertTrue("Загружаем" in texts() && !enabled())
            assertFalse("PRIVATE" in texts() || "Нет ответа" in texts())
            assertTrue(store.load().profiles.isEmpty())
            assertNull(controller.subscriptions.entry(source))
            release[1].countDown()
            waitFor { enabled() && find("import_discard_response") != null }
            assertFalse("PRIVATE" in texts())
            click("import_submit")
            waitFor { !open }
            assertEquals(2, calls.get())
            assertEquals(1, commits.get())
            assertEquals("Второй", store.load().profiles.single().name)
        } finally {
            release.forEach { gate -> gate.countDown() }
        }
    }

    @Test fun stoppingTheControllerCancelsAnInFlightUpdateBeforeTearingDownTheTunnel() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            feed = first + "\n" + second
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { "Кассет · 2" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            val saved = store.load()
            val entry = requireNotNull(controller.subscriptions.entry(source))
            val started = CountDownLatch(1)
            val cancelled = CountDownLatch(1)
            beforeReply = {
                started.countDown()
                try {
                    awaitCancellation()
                } finally {
                    cancelled.countDown()
                }
            }
            controller.subscriptions.refresh(source)
            assertTrue(started.await(5, TimeUnit.SECONDS))
            controller.subscriptions.stop()
            assertTrue(cancelled.await(3, TimeUnit.SECONDS))
            controller.subscriptions.refresh(source)
            assertEquals(2, calls.get())
            assertEquals(entry, controller.subscriptions.entry(source))
            assertEquals(saved, store.load())
        }
    }

    @Test fun explicitDownloadCanRetryAndSaveUsesOnlyTheReviewedResponse() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            assertEquals(0, calls.get())
            assertFalse("PRIVATE" in texts())
            click("import_submit")
            waitFor { "Нет ответа" in texts() && enabled() }
            assertEquals(1, calls.get())
            click("import_submit")
            waitFor { "Кассет · 2" in texts() && enabled() }
            assertNull(find("import_destination"))
            assertNull(find("import_name"))
            assertFalse("PRIVATE" in texts())
            assertTrue(store.load().profiles.isEmpty())
            shot("windows-import-downloaded-150")
            assertTrue("Создадим папку" in texts())
            click("import_discard_response")
            waitFor { find("import_discard_response") == null && "Загрузить" in texts() && enabled() }
            assertEquals(2, calls.get())
            click("import_submit")
            waitFor { "Кассет · 2" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            assertEquals(3, calls.get())
            val saved = store.load()
            val folder = saved.groups.single { g -> g.subscriptionUrl == source }
            assertTrue(saved.profiles.all { row -> row.groupId == folder.id })
            assertEquals(setOf("Первый", "Второй"), saved.profiles.map { p -> p.name }.toSet())
            assertNotNull(controller.subscriptions.entry(source))
        }
    }
}
