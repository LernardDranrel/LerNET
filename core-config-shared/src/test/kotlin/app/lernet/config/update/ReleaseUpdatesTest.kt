package app.lernet.config.update

import app.lernet.config.net.AppTraffic
import app.lernet.config.redact.DiagnosticJournal
import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseUpdatesTest {
    private val hash = "a".repeat(64)
    private fun payload(
        version: String = "1.0.12",
        extra: String = "",
        assetUrl: String =
            "${ReleaseUpdates.RELEASES}/download/v$version/LerNET-$version-install.exe",
        digest: String = "sha256:$hash"
    ) = """
        {"draft":false,"prerelease":false,"tag_name":"v$version",
         "html_url":"${ReleaseUpdates.RELEASES}/tag/v$version","body":"Release notes",
         "assets":[{"name":"LerNET-$version-install.exe","state":"uploaded","size":100,
         "digest":"$digest","browser_download_url":"$assetUrl"}]$extra}
    """.trimIndent()

    @Test fun previewReportsThePublishedBuildWithoutPretendingToUpdateOrPrompt() = runBlocking {
        var requests = 0
        val preview = UpdateMonitor("1.7.0-studio.1", { false }, {}, { 0 }, {}, {
            requests++
            ReleaseUpdates.parse(payload("1.6.1"))
        }, { 17L })
        preview.check()
        assertEquals(0, requests)
        preview.check(manual = true)
        val state = preview.state.value
        assertEquals(1, requests)
        assertFalse(state.announce)
        assertNull(state.release)
        assertEquals("1.6.1", state.published?.version)
        assertTrue(state.message.contains("v1.6.1"))
        assertFalse(state.message.contains("актуальная"))
        val separate = UpdateMonitor("1.0.0", { true }, {}, { 0 }, {}, { ReleaseUpdates.parse(payload()) }, isolated = true)
        separate.check()
        assertNull(separate.state.value.release)
    }

    @Test fun aClosedRouteIsNotACheckAndDoesNotCostTheNextAutomaticAttempt() = runBlocking {
        val original = AppTraffic.route
        try {
            var stamp = 0L
            var fetched = 0
            val monitor = UpdateMonitor(
                "1.0.0", { true }, {}, { stamp }, { stamp = it },
                {
                    fetched++
                    ReleaseUpdates.parse(payload())
                }, { 100_000_000L }
            )
            AppTraffic.set(AppTraffic.Route.Closed)
            monitor.check(manual = true)
            assertFalse(monitor.state.value.checking)
            assertEquals(AppTraffic.CLOSED_MESSAGE, monitor.state.value.message)
            assertNull(monitor.state.value.lastAttempt)
            assertEquals(0L, stamp)
            AppTraffic.set(AppTraffic.Route.Direct)
            monitor.check()
            assertEquals(1, fetched)
            assertTrue(monitor.state.value.announce)
        } finally {
            AppTraffic.set(original)
        }
    }

    @Test fun changingTheToggleDoesNotDismissAnUnrelatedSchedulingFailure() = runBlocking {
        var full = true
        val monitor = UpdateMonitor(
            "1.0.0", { true }, {}, { error("read stamp") },
            { if (full) error("write stamp") }, { ReleaseUpdates.parse(payload()) }
        )
        assertTrue(monitor.state.value.preferenceError)
        monitor.check()
        monitor.automatic(false)
        assertFalse(monitor.state.value.automatic)
        assertTrue(monitor.state.value.preferenceError)
        full = false
        monitor.check(manual = true)
        assertFalse(monitor.state.value.preferenceError)
        assertNotNull(monitor.state.value.release)
    }

    @Test fun failuresAfterANewerResultRemoveStaleActionsAndDoNotCrashWhenLoggingFails() = runBlocking {
        var requests = 0
        var now = 15L
        val monitor = UpdateMonitor(
            "1.0.0", { true }, { error("read only") }, { 0 }, { error("full") },
            fetch = {
                if (++requests == 1) ReleaseUpdates.parse(payload()) else throw ReleaseUpdates.RateLimited()
            }, now = { now }, note = { error("unavailable") }
        )
        monitor.check()
        assertTrue(monitor.state.value.announce)
        assertNotNull(monitor.state.value.release)
        monitor.check()
        assertEquals(1, requests)
        now += 86_400_000
        monitor.check()
        assertEquals(2, requests)
        assertFalse(monitor.state.value.announce)
        assertNull(monitor.state.value.release)
        assertNull(monitor.state.value.published)
        assertTrue(monitor.state.value.message.contains("частоту"))
        assertTrue(monitor.state.value.preferenceError)
        monitor.automatic(false)
        assertTrue(monitor.state.value.automatic)
        val broken = UpdateMonitor("1.0.0", { error("broken") }, {}, { error("broken") }, {}, { error("not called") })
        broken.check()
        assertFalse(broken.state.value.automatic)
        assertTrue(broken.state.value.preferenceError)
    }

    @Test fun cancelDoesNotLeaveAFalseCheckingIndicatorOrLoseConcurrentToggle() = runBlocking {
        val start = CompletableDeferred<Unit>()
        var attempts = 0
        val monitor = UpdateMonitor("1.0.0", { true }, {}, { 0 }, {}, {
            if (++attempts == 1) {
                start.complete(Unit)
                awaitCancellation()
            }
            ReleaseUpdates.parse(payload())
        })
        val job = launch { monitor.check() }
        withTimeout(3000) { start.await() }
        monitor.automatic(false)
        monitor.check(manual = true)
        assertEquals(1, attempts)
        job.cancelAndJoin()
        assertFalse(monitor.state.value.checking)
        assertFalse(monitor.state.value.automatic)
        assertTrue(monitor.state.value.message.contains("прервана"))
        monitor.check(manual = true)
        assertFalse(monitor.state.value.announce)
        assertNotNull(monitor.state.value.release)
    }

    @Test fun metadataIsBoundToOneConnectionAndTheReaderRejectsRedirectsAndInvalidBodies() = runBlocking {
        val old = AppTraffic.route
        val server = MockWebServer()
        try {
            AppTraffic.set(AppTraffic.Route.Direct)
            val monitor = UpdateMonitor("1.0.0", { true }, {}, { 0 }, {}, {
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
                ReleaseUpdates.parse(payload())
            })
            monitor.check()
            assertNull(monitor.state.value.release)
            assertTrue(monitor.state.value.message.contains("изменилось"))
            val http = OkHttpClient.Builder().followRedirects(false).build()
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            suspend fun load(): ClientRelease {
                val url = server.url("/latest").newBuilder().host("127.0.0.1").build()
                val call = http.newCall(Request.Builder().url(url).build())
                return ReleaseUpdates.execute(call, AppTraffic.bind())
            }
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/elsewhere"))
            assertTrue(runCatching { load() }.isFailure)
            server.enqueue(MockResponse().setBody(payload()))
            assertEquals("1.0.12", load().version)
            server.enqueue(MockResponse().setBody("X".repeat(1_000_001)))
            assertTrue(runCatching { load() }.isFailure)
            assertEquals(3, server.requestCount)
        } finally {
            AppTraffic.set(old)
            server.shutdown()
        }
    }

    @Test fun comparesVersionsNumerically() {
        assertTrue(ReleaseUpdates.isNewer("1.0.12", "1.0.9"))
        assertTrue(ReleaseUpdates.isNewer("1.1.0", "1.0.99"))
        assertFalse(ReleaseUpdates.isNewer("1.0.12", "1.0.12"))
        assertFalse(ReleaseUpdates.isNewer("1.0.12-beta", "1.0.11"))
        assertFalse(ReleaseUpdates.isNewer("999999999999.0.0", "1.0.11"))
    }

    @Test fun acceptsStableReleaseAndVerifiedInstaller() {
        val release = ReleaseUpdates.parse(payload())
        assertEquals(hash, release.windowsInstaller()!!.sha256)
        assertEquals("1.0.12", release.version)
    }

    @Test fun excludesMissingDigestOrForeignAsset() {
        val verified = ReleaseUpdates.parse(payload())
        val valid = verified.assets.single()
        assertNull(verified.copy(assets = listOf(valid, valid)).windowsInstaller())
        assertNull(verified.copy(assets = listOf(valid.copy(name = "../bad.exe"))).windowsInstaller())
        assertNull(verified.copy(assets = listOf(valid.copy(size = 600_000_001L))).windowsInstaller())
        assertNull(verified.copy(assets = listOf(valid.copy(url = valid.url + "?other"))).windowsInstaller())
        assertNull(ReleaseUpdates.parse(payload(digest = hash)).windowsInstaller())
        assertNull(ReleaseUpdates.parse(payload(digest = "unknown")).windowsInstaller())
        assertNull(ReleaseUpdates.parse(payload(assetUrl = "https://example.com/fake.exe")).windowsInstaller())
    }

    @Test fun rejectsDraftPrereleaseAndUnexpectedRepository() {
        assertThrows(IllegalArgumentException::class.java) { ReleaseUpdates.parse(payload().replace("\"draft\":false", "\"draft\":true")) }
        assertThrows(IllegalArgumentException::class.java) {
            ReleaseUpdates.parse(payload().replace("\"prerelease\":false", "\"prerelease\":true"))
        }
        assertThrows(IllegalArgumentException::class.java) { ReleaseUpdates.parse(payload().replace("/tag/v", "/tag/wrong-v")) }
    }

    @Test fun limitsResponseSize() {
        assertThrows(IllegalStateException::class.java) { ReleaseUpdates.readBounded(ByteArray(11).inputStream(), 10) }
        assertEquals(10, ReleaseUpdates.readBounded(ByteArray(10).inputStream(), 10).size)
    }

    @Test fun autoCheckIsDailyManualCheckOverridesAndDisabledMakesNoRequest() = runBlocking {
        var automatic = true
        var stamp = 0L
        var calls = 0
        val notes = mutableListOf<String>()
        val monitor = UpdateMonitor(
            "1.0.11", { automatic }, { automatic = it }, { stamp }, { stamp = it },
            {
                calls++
                ReleaseUpdates.parse(payload())
            }, { 100_000_000L }, notes::add
        )
        monitor.check()
        monitor.check()
        assertEquals(1, calls)
        assertEquals("1.0.12", monitor.state.value.release!!.version)
        assertTrue(notes.single { it.contains("outcome=newer") }.contains("ev=update_result"))
        val admitted = DiagnosticJournal().incoming(notes.single { it.contains("outcome=newer") }, 1)
        assertTrue(admitted!!.contains("event=update_result"))
        monitor.check(manual = true)
        assertEquals(2, calls)
        monitor.automatic(false)
        monitor.check()
        assertEquals(2, calls)
    }

    @Test fun failedChecksAlsoThrottleAndNeverBreakStartup() = runBlocking {
        var stamp = 0L
        var calls = 0
        val monitor = UpdateMonitor(
            "1.0.12", { true }, {}, { stamp }, { stamp = it },
            {
                calls++
                error("unreachable")
            }, { 100_000_000L }
        )
        monitor.check()
        monitor.check()
        assertEquals(1, calls)
        assertFalse(monitor.state.value.checking)
        assertNull(monitor.state.value.release)
    }
}
