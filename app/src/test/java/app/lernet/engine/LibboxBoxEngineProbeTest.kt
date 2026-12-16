package app.lernet.engine

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.log.CrashFailureSink
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.CrashTrailSink
import app.lernet.engine.redact.LerNetLog
import app.lernet.vpn.EngineProcessHost
import app.lernet.vpn.LibboxCommandHandler
import app.lernet.vpn.LibboxStatusClient
import com.google.common.truth.Truth.assertThat
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.GetURLResult
import io.nekohasekai.libbox.HTTPHeaders
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.URLTestOutboundResult
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock

/** Exercises the production probe without loading Go or starting an engine/service. */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [33],
    application = Application::class,
    instrumentedPackages = ["io.nekohasekai.libbox"],
    shadows = [
        ProbeLibboxShadow::class,
        ProbeOptionsShadow::class,
        ProbeLogEntryShadow::class,
        ProbeCommandClientShadow::class,
        ProbeCommandServerShadow::class,
        ProbeUrlTestResultShadow::class,
        ProbeGetUrlResultShadow::class,
        ProbeHttpHeadersShadow::class,
    ],
)
class LibboxBoxEngineProbeTest {
    @Test fun debugCallbacksCannotPublishAnUnlabelledPrivateContinuation() {
        val handler = LibboxCommandHandler()
        handler.writeDebugMessage("debug-before-secret")
        handler.writeDebugMessage("\"credentials\": [")
        handler.writeDebugMessage("\"PRIVATE-DEBUG-CALLBACK\"")
        handler.writeDebugMessage("]")
        handler.writeDebugMessage("debug-after-secret")
        val text = LerNetLog.buffer.snapshot()
        check("debug-before-secret" in text && "debug-after-secret" in text)
        check("PRIVATE-DEBUG-CALLBACK" !in text)
    }

    @Test
    fun aReconnectScansTheSavedRingButNeverReplaysFailuresOrUnmasksTheFirstFreshLine() {
        val events = mutableListOf<EngineEvent>()
        val stream = requireNotNull(LibboxStatusClient.open(LocalStream.COUNTERS, true, events::add) {})
        stream.use {
            it.writeLogs(records("deadline exceeded in history", "proxyPassword:"))
            assertThat(events).isEmpty()
            it.writeLogs(records("PRIVATE-REPLAY-CONTINUATION", "fresh-status-after-replay"))
        }
        val text = LerNetLog.buffer.snapshot()
        check("fresh-status-after-replay" in text)
        check("PRIVATE-REPLAY-CONTINUATION" !in text && "deadline exceeded in history" !in text)
        assertThat(events).containsExactly(EngineEvent.LogLine("***"), EngineEvent.LogLine("fresh-status-after-replay")).inOrder()
    }

    private fun records(vararg lines: String): LogIterator = object : LogIterator {
        private var position = 0

        override fun len(): Int = lines.size
        override fun hasNext(): Boolean = position < lines.size
        override fun next(): LogEntry = probeProxy(LogEntry::class.java).also {
            Shadow.extract<ProbeLogEntryShadow>(it).raw = lines[position++]
        }
    }

    private lateinit var engine: LibboxBoxEngine
    private lateinit var nativeServer: CommandServer
    private lateinit var client: ProbeCommandClientShadow
    private lateinit var server: ProbeCommandServerShadow

    @Before
    fun setUp() {
        val nativeClient = probeProxy(CommandClient::class.java)
        client = Shadow.extract(nativeClient)
        ProbeLibboxShadow.client = nativeClient
        ProbeLibboxShadow.created = 0
        nativeServer = probeProxy(CommandServer::class.java)
        server = Shadow.extract(nativeServer)
        val host = object : EngineProcessHost {
            override fun start(mode: RunMode) {
                error("A probe must not start the process host")
            }

            override fun stop() {
                error("A probe must not stop the process host")
            }
        }
        engine = LibboxBoxEngine(ApplicationProvider.getApplicationContext(), host)
        installServer(nativeServer)
        client.urlTestResult = urlTestResult(delayMs = 0)
    }

    @After
    fun standaloneClientNeverUsesStreamingConnect() {
        assertThat(client.calls).doesNotContain("connect")
        ProbeLibboxShadow.client = null
    }

    @Test
    fun onlyTheRunningServersOwnHandlerCanCloseItsService() {
        val old = engine.commandHandler().also { it.bind(nativeServer) }
        val newerServer = probeProxy(CommandServer::class.java)
        val newer = Shadow.extract<ProbeCommandServerShadow>(newerServer)
        val active = engine.commandHandler()
        active.serviceStop()
        assertThat(server.closeCount).isEqualTo(0)
        active.bind(newerServer)
        installServer(newerServer)
        old.serviceStop()
        assertThat(server.closeCount).isEqualTo(0)
        assertThat(newer.closeCount).isEqualTo(0)
        assertThat(runCatching { old.bind(newerServer) }.isFailure).isTrue()
        active.serviceStop()
        assertThat(newer.closeCount).isEqualTo(1)
    }

    @Test
    fun standaloneUnaryProbeAcceptsZeroDelayAndDisconnectsWithoutStreamingConnect() = runBlocking {
        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.getOrThrow()).isEqualTo(0)
        assertThat(ProbeLibboxShadow.created).isEqualTo(1)
        assertThat(client.urlTestArguments).containsExactly(TAG, URL, TIMEOUT_MS).inOrder()
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun urlTestTlsFailureRemainsFailureAndDoesNotUseHttpFallback() = runBlocking {
        client.urlTestResult = urlTestResult(delayMs = 17, error = "TLS certificate verification failed")

        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("TLS certificate verification failed")
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun unaryCallFailureUsesBoundedHttpFallbackAndDisconnectsTheSameClient() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 42)

        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.getOrThrow()).isEqualTo(42)
        assertThat(ProbeLibboxShadow.created).isEqualTo(1)
        assertThat(client.getUrlArguments).containsExactly(TAG, URL, TIMEOUT_MS, 2_048).inOrder()
        assertThat(client.calls).containsExactly("urlTestOutbound", "getURLViaOutbound", "disconnect").inOrder()
    }

    @Test
    fun httpFallbackRejectsUnhealthyStatusAndStillDisconnects() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 503, elapsedMs = 42)

        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("HTTP 503")
        assertThat(client.calls).containsExactly("urlTestOutbound", "getURLViaOutbound", "disconnect").inOrder()
    }

    @Test
    fun httpFallbackTlsFailureIsPreservedEvenWhenDisconnectAlsoFails() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        val failure = IOException("HTTPS certificate verification failed")
        client.getUrlFailure = failure
        client.disconnectFailure = IOException("disconnect failed")

        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.exceptionOrNull()).isSameInstanceAs(failure)
        assertThat(client.calls).containsExactly("urlTestOutbound", "getURLViaOutbound", "disconnect").inOrder()
    }

    @Test
    fun disconnectFailureDoesNotReplaceSuccessfulUnaryProbe() = runBlocking {
        client.disconnectFailure = IOException("disconnect failed")

        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.getOrThrow()).isEqualTo(0)
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun unreadyCommandServerCannotClaimHealthyOrCreateProbeClient() = runBlocking {
        server.isReady = false

        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("command server not ready")
        assertThat(ProbeLibboxShadow.created).isEqualTo(0)
        assertThat(client.calls).isEmpty()
    }

    @Test
    fun boostUsesHeadAndDistinguishesTimeoutFromUnavailableControl() = runBlocking {
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isEqualTo(BoostProbe.reply(0))
        client.urlTestResult = urlTestResult(delayMs = 0, error = "context deadline exceeded")
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isEqualTo(BoostProbe(BoostOutcome.TIMEOUT))
        client.urlTestResult = urlTestResult(delayMs = 0, error = "TLS certificate verification failed")
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isEqualTo(
            BoostProbe(BoostOutcome.ERROR, issue = BoostIssue.CERTIFICATE)
        )
        client.urlTestFailure = IOException("Control socket closed")
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isNull()
        assertThat(client.calls).containsExactlyElementsIn(List(4) { listOf("urlTestOutbound", "disconnect") }.flatten()).inOrder()
    }

    @Test
    fun boostCannotCreditAnOldAnswerToAReplacementServer() = runBlocking {
        client.duringTest = { installServer(probeProxy(CommandServer::class.java)) }
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isNull()
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun boostCannotReuseASelectionAcknowledgementFromThePreviousServer() = runBlocking {
        client.duringSelection = { installServer(probeProxy(CommandServer::class.java)) }
        assertThat(engine.selectBoost("service-selector", TAG)).isFalse()
        assertThat(client.calls).containsExactly("selectOutbound", "disconnect").inOrder()
    }

    @Test
    fun aStoppedServerCannotSelectAnExit() = runBlocking {
        server.isReady = false
        assertThat(engine.selectBoost("service-selector", TAG)).isFalse()
        assertThat(client.calls).isEmpty()
        assertThat(ProbeLibboxShadow.created).isEqualTo(0)
    }

    @Test
    fun anUnboundedDelayCheckCannotReachNative() = runBlocking {
        assertThat(engine.probeOutbound(TAG, URL, 0).isFailure).isTrue()
        assertThat(engine.probeBoost(TAG, URL, -1)).isNull()
        assertThat(ProbeLibboxShadow.created).isEqualTo(0)
    }

    @Test
    fun boostSelectionRequiresNativeAcknowledgement() = runBlocking {
        assertThat(engine.selectBoost("service-selector", TAG)).isTrue()
        assertThat(client.selectionArguments).containsExactly("service-selector", TAG).inOrder()
        client.selectionFailure = IOException("Selector was replaced")
        assertThat(engine.selectBoost("service-selector", TAG)).isFalse()
        assertThat(client.calls).containsExactly("selectOutbound", "disconnect", "selectOutbound", "disconnect").inOrder()
    }

    @Test
    fun privateTagIsPassedToNativeButDoesNotBecomeASecondJournalLine() = runBlocking {
        val tag = "account-ember\nSTATUS injected"
        client.urlTestResult = urlTestResult(delayMs = 0, error = "outbound or endpoint not found: $tag")
        val evidence = observeFailures {
            val result = engine.probeOutbound(tag, URL, TIMEOUT_MS)
            val detail = requireNotNull(result.exceptionOrNull()?.message)
            assertThat(detail).contains("outbound or endpoint not found")
            assertThat(client.urlTestArguments).containsExactly(tag, URL, TIMEOUT_MS).inOrder()
            detail
        }
        assertThat(evidence).doesNotContain("account-ember")
        assertThat(evidence).doesNotContain("STATUS injected")
    }

    @Test
    fun httpErrorsAndTheirCrashReportsDoNotRepeatThePrivateUrlOrTag() = runBlocking {
        val tag = "account-ember"
        val url = "https://example.test/hidden-check-path?key=private-value"
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlFailure = IOException("Get \"$url\": context deadline exceeded")
        val evidence = observeFailures {
            val timeout = engine.probeOutbound(tag, url, TIMEOUT_MS)
            val detail = requireNotNull(timeout.exceptionOrNull()?.message)
            assertThat(detail).contains("deadline exceeded")
            client.getUrlFailure = null
            client.getUrlResult = getUrlResult(status = 503, elapsedMs = 42)
            val status = engine.probeOutbound(tag, url, TIMEOUT_MS)
            val http = requireNotNull(status.exceptionOrNull()?.message)
            assertThat(http).contains("HTTP 503")
            detail + http
        }
        assertThat(client.getUrlArguments).containsExactly(tag, url, TIMEOUT_MS, 2_048).inOrder()
        assertThat(client.requestHeaders).hasSize(2)
        assertThat(client.requestHeaders.first()).isNotSameInstanceAs(client.requestHeaders.last())
        assertThat(evidence).doesNotContain("hidden-check-path")
        assertThat(evidence).doesNotContain("private-value")
        assertThat(evidence).doesNotContain("account-ember")
    }

    @Test
    fun cancellingUnaryProbeCannotTriggerASecondRequest() = runBlocking {
        client.urlTestFailure = CancellationException("stopped by caller")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 2)
        val stopped = runCatching { engine.probeOutbound(TAG, URL, TIMEOUT_MS) }
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
        assertThat(stopped.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun cancellationDuringABlockingNativeCallSuppressesTheFallback() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 2)
        val probe = async(start = CoroutineStart.LAZY) { engine.probeOutbound(TAG, URL, TIMEOUT_MS) }
        client.duringTest = { probe.cancel() }
        probe.start()
        probe.join()
        assertThat(probe.isCancelled).isTrue()
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun aPreviousCoreCannotAskTheReplacementToFetchItsUrl() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 2)
        client.duringTest = { installServer(probeProxy(CommandServer::class.java)) }
        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun aLateResponseDoesNotCertifyTheNextSession() = runBlocking {
        client.duringTest = { installServer(probeProxy(CommandServer::class.java)) }
        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)
        assertThat(result.isFailure).isTrue()
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun fallbackCanOnlySpendTheRemainderOfTheOriginalTimeout() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 2)
        client.duringTest = { ShadowSystemClock.advanceBy(Duration.ofMillis(7_750)) }
        assertThat(engine.probeOutbound(TAG, URL, TIMEOUT_MS).getOrThrow()).isEqualTo(2)
        assertThat(client.getUrlArguments).containsExactly(TAG, URL, 250, 2_048).inOrder()
    }

    @Test
    fun losingReadinessInvalidatesTheAnswerEvenWithoutAServerReplacement() = runBlocking {
        client.duringTest = { server.isReady = false }
        assertThat(engine.probeOutbound(TAG, URL, TIMEOUT_MS).isFailure).isTrue()
        server.isReady = true
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isNull()
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect", "urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun aStoppedServiceCannotTriggerAnHttpFallback() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 2)
        client.duringTest = { server.isReady = false }
        assertThat(engine.probeOutbound(TAG, URL, TIMEOUT_MS).isFailure).isTrue()
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun aLateNativeSuccessCannotReviveAnExpiredCheck() = runBlocking {
        client.duringTest = { ShadowSystemClock.advanceBy(Duration.ofMillis(TIMEOUT_MS + 1L)) }
        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("timeout")
        assertThat(engine.probeBoost(TAG, URL, TIMEOUT_MS)).isEqualTo(BoostProbe(BoostOutcome.TIMEOUT))
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect", "urlTestOutbound", "disconnect").inOrder()
    }

    @Test
    fun anExhaustedTimeoutDoesNotTurnIntoAnUnlimitedNativeRequest() = runBlocking {
        client.urlTestFailure = IOException("URLTest RPC unavailable")
        client.getUrlResult = getUrlResult(status = 204, elapsedMs = 2)
        client.duringTest = { ShadowSystemClock.advanceBy(Duration.ofMillis(TIMEOUT_MS.toLong())) }
        val result = engine.probeOutbound(TAG, URL, TIMEOUT_MS)
        assertThat(client.calls).containsExactly("urlTestOutbound", "disconnect").inOrder()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("timeout")
    }

    private fun installServer(value: CommandServer) {
        LibboxBoxEngine::class.java.getDeclaredField("server").apply { isAccessible = true }.set(engine, value)
    }

    private suspend fun observeFailures(block: suspend () -> String): String {
        val previousCrumb = CrashTrail.persistCrumb
        val previousFailure = CrashTrail.persistFailure
        val captured = mutableListOf<String>()
        return try {
            CrashTrail.persistCrumb = CrashTrailSink { captured += it }
            CrashTrail.persistFailure = CrashFailureSink { site, error -> captured += site + error.stackTraceToString() }
            val result = block()
            assertThat(captured).isNotEmpty()
            captured.joinToString("\n") + result
        } finally {
            CrashTrail.persistCrumb = previousCrumb
            CrashTrail.persistFailure = previousFailure
        }
    }

    private fun urlTestResult(delayMs: Int, error: String = ""): URLTestOutboundResult =
        probeProxy(URLTestOutboundResult::class.java).also {
            val shadow = Shadow.extract<ProbeUrlTestResultShadow>(it)
            shadow.delayMs = delayMs
            shadow.errorMessage = error
        }

    private fun getUrlResult(status: Int, elapsedMs: Int): GetURLResult =
        probeProxy(GetURLResult::class.java).also {
            val shadow = Shadow.extract<ProbeGetUrlResultShadow>(it)
            shadow.httpStatus = status
            shadow.durationMs = elapsedMs
        }

    companion object {
        private const val TAG = "restored-outbound"
        private const val URL = "https://example.test/generate_204"
        private const val TIMEOUT_MS = 8_000
    }
}

private fun <T> probeProxy(type: Class<T>): T =
    Shadow.newInstance(type, arrayOf(requireNotNull(Int::class.javaPrimitiveType)), arrayOf(0))

@Implements(value = Libbox::class, isInAndroidSdk = false)
class ProbeLibboxShadow {
    companion object {
        var client: CommandClient? = null
        var created = 0

        @JvmStatic
        @Implementation
        fun __staticInitializer__() = Unit

        @JvmStatic
        @Implementation
        fun newCommandClient(handler: CommandClientHandler, options: CommandClientOptions): CommandClient {
            check(Shadow.extract<ProbeOptionsShadow>(options).commands > 0)
            return probeProxy(CommandClient::class.java).also {
                Shadow.extract<ProbeCommandClientShadow>(it).subscription = handler
            }
        }

        @JvmStatic
        @Implementation
        fun newStandaloneCommandClient(): CommandClient {
            created++
            return requireNotNull(client)
        }
    }
}

@Implements(value = CommandClient::class, isInAndroidSdk = false)
class ProbeCommandClientShadow {
    var subscription: CommandClientHandler? = null
    val calls = mutableListOf<String>()
    val requestHeaders = mutableListOf<HTTPHeaders>()
    var duringTest: () -> Unit = {}
    var duringSelection: () -> Unit = {}
    var urlTestArguments: List<Any> = emptyList()
    var getUrlArguments: List<Any> = emptyList()
    var urlTestResult: URLTestOutboundResult? = null
    var urlTestFailure: Throwable? = null
    var getUrlResult: GetURLResult? = null
    var getUrlFailure: Throwable? = null
    var selectionArguments: List<String> = emptyList()
    var selectionFailure: Throwable? = null
    var disconnectFailure: Throwable? = null

    @Implementation
    fun __constructor__(refnum: Int) = require(refnum == 0)

    @Implementation
    fun connect() {
        calls += "connect"
        if (subscription != null) return
        throw AssertionError("Standalone Connect dereferences a missing native stream handler")
    }

    @Implementation
    fun urlTestOutbound(tag: String, url: String, timeoutMs: Int): URLTestOutboundResult? {
        calls += "urlTestOutbound"
        urlTestArguments = listOf(tag, url, timeoutMs)
        duringTest()
        urlTestFailure?.let { throw it }
        return urlTestResult
    }

    @Implementation
    fun getURLViaOutbound(tag: String, url: String, timeoutMs: Int, maxBytes: Int, headers: HTTPHeaders): GetURLResult {
        calls += "getURLViaOutbound"
        requestHeaders += headers
        getUrlArguments = listOf(tag, url, timeoutMs, maxBytes)
        getUrlFailure?.let { throw it }
        return requireNotNull(getUrlResult)
    }

    @Implementation
    fun selectOutbound(selector: String, tag: String) {
        calls += "selectOutbound"
        selectionArguments = listOf(selector, tag)
        duringSelection()
        selectionFailure?.let { throw it }
    }

    @Implementation
    fun disconnect() {
        calls += "disconnect"
        disconnectFailure?.let { throw it }
    }
}

@Implements(value = CommandClientOptions::class, isInAndroidSdk = false)
class ProbeOptionsShadow {
    var commands = 0

    @Implementation
    fun __constructor__() = Unit

    @Implementation
    fun addCommand(command: Int) {
        require(command >= 0)
        commands++
    }

    @Implementation
    fun setStatusInterval(interval: Long) = require(interval > 0)

    @Implementation
    fun setDNSIncludeAnswers(include: Boolean) = require(include)
}

@Implements(value = LogEntry::class, isInAndroidSdk = false)
class ProbeLogEntryShadow {
    var raw = ""

    @Implementation
    fun __constructor__(refnum: Int) = require(refnum == 0)

    @Implementation
    fun getMessage(): String = raw
}

@Implements(value = CommandServer::class, isInAndroidSdk = false)
class ProbeCommandServerShadow {
    var isReady = true
    var closeCount = 0

    @Implementation
    fun closeService() {
        closeCount++
        isReady = false
    }

    @Implementation
    fun __constructor__(refnum: Int) = require(refnum == 0)

    @Implementation
    fun ready(): Boolean = isReady
}

@Implements(value = URLTestOutboundResult::class, isInAndroidSdk = false)
class ProbeUrlTestResultShadow {
    var delayMs = 0
    var errorMessage = ""

    @Implementation
    fun __constructor__(refnum: Int) = require(refnum == 0)

    @Implementation
    fun getDelay(): Int = delayMs

    @Implementation
    fun getError(): String = errorMessage
}

@Implements(value = GetURLResult::class, isInAndroidSdk = false)
class ProbeGetUrlResultShadow {
    var httpStatus = 0
    var durationMs = 0

    @Implementation
    fun __constructor__(refnum: Int) = require(refnum == 0)

    @Implementation
    fun status(): Int = httpStatus

    @Implementation
    fun elapsedMs(): Int = durationMs
}

@Implements(value = HTTPHeaders::class, isInAndroidSdk = false)
class ProbeHttpHeadersShadow {
    @Implementation
    fun __constructor__() = Unit
}
