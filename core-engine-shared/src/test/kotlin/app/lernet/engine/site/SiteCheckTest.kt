package app.lernet.engine.site

import app.lernet.engine.boost.BoostNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SiteCheckTest {
    private val video = checkNotNull(SiteAddress.parse("video.example"))
    private val timedOut = SiteReading(SiteProbeOutcome.TIMEOUT)
    private val reply = SiteReading(SiteProbeOutcome.REPLY, 35, 403)

    @Test fun twoExitTagsWithEqualNamesAreStillAmbiguousAndOneRepeatedTagIsNot() {
        val names = SiteExitNames(1, "primary", "Главный", mapOf("a" to "Запас", "b" to "Запас"))
        val entry = observation(video).copy(exit = null, outboundTags = listOf("a", "external", "b"))
        assertNull(names.apply(entry).exit)
        assertNull(names.apply(entry.copy(exit = "primary", outboundTags = listOf("a", "primary", "b"))).exit)
        assertEquals("Запас", names.apply(entry.copy(outboundTags = listOf("b", "external", "b"))).exit)
        assertEquals("В момент запроса", names.apply(entry.copy(observedExit = "В момент запроса")).exit)
    }

    @Test fun changingTheUnderlyingNetworkDoesNotRepeatOnUnseenExits() = runTest {
        val old = Session()
        val instrument = SiteCheck(this, observation(video))
        instrument.useSession(old)
        instrument.start()
        runCurrent()
        old.release("main", timedOut)
        old.release("spare", reply)
        advanceUntilIdle()
        val previous = instrument.state.value.measured
        val current = Session(launch = 2L)
        instrument.useSession(current)
        instrument.start()
        runCurrent()
        assertTrue(current.requests.isEmpty())
        assertEquals(previous, instrument.state.value.measured)
        assertTrue(instrument.state.value.pastMeasurement)
        instrument.useCurrentExits()
        assertNull(instrument.state.value.measured)
        assertFalse(instrument.state.value.pastMeasurement)
        instrument.start()
        runCurrent()
        assertEquals(listOf("main" to video), current.requests)
        instrument.stop()
    }

    @Test fun anExplicitlyEmptyReserveSlotSurvivesATemporaryNetworkLoss() = runTest {
        val instrument = SiteCheck(this, observation(video))
        instrument.useSession(Session())
        instrument.chooseReserve(null)
        instrument.useSession(null)
        val current = Session(launch = 2L)
        instrument.useSession(current)
        assertNull(instrument.state.value.reserve)
        instrument.start()
        current.release("main", timedOut)
        advanceUntilIdle()
        assertEquals(listOf("main" to video), current.requests)
    }

    @Test fun returningFromEditedAddressCannotDiscardAnObservedProhibitionWithoutConfirmation() = runTest {
        val session = Session()
        val source = observation(video).copy(route = SiteRoute.BLOCK)
        val instrument = SiteCheck(this, source)
        instrument.useSession(session)
        instrument.edit("video.exampl")
        instrument.edit("video.example")
        instrument.start()
        runCurrent()
        assertTrue(session.requests.isEmpty())
        assertTrue(instrument.applyAddress())
        assertEquals(SiteCheckUnavailable.BLOCK, instrument.state.value.restriction)
        assertEquals(source, instrument.state.value.observation)
        instrument.edit("other.example")
        instrument.applyAddress()
        assertNull(instrument.state.value.observation)
    }

    @Test fun bracketsAreReservedForIpLiterals() {
        assertNull(SiteAddress.parse("[video.example]"))
        assertNull(SiteAddress.parse("[127.0.0.1]"))
        assertTrue(SiteAddress.parse("[2001:db8::1]") != null)
    }

    @Test fun anIndependentlyCancelledProbeLeavesNoPhantomMeasurement() = runTest {
        val source = Session()
        val instrument = SiteCheck(this, observation(video))
        instrument.useSession(source)
        instrument.start()
        runCurrent()
        source.stage("main", SiteProbeStage.TLS)
        runCurrent()
        source.cancel("main")
        advanceUntilIdle()
        assertEquals(SiteCheckPhase.STOPPED, instrument.state.value.measured?.phase)
        assertNull(instrument.state.value.measured?.liveStage)
        assertEquals(listOf("main" to video), source.requests)
    }

    @Test fun oneComparisonReturnsBothReadingsAndRetainsTheirNetwork() = runTest {
        val source = Session()
        val instrument = SiteCheck(this, now = { 10L })
        instrument.useSession(source)
        instrument.edit("https://video.example/watch?token=made-up")
        assertTrue(instrument.applyAddress())
        instrument.start()
        instrument.start()
        runCurrent()
        assertEquals(listOf("main" to video), source.requests)
        source.release("main", timedOut)
        runCurrent()
        source.release("spare", reply)
        advanceUntilIdle()
        val receipt = checkNotNull(instrument.state.value.measured)
        assertEquals(SiteCheckPhase.COMPLETE, receipt.phase)
        assertEquals(mapOf("main" to timedOut, "spare" to reply), receipt.readings)
        assertEquals("video.example", instrument.state.value.draft)
        assertEquals(10L, receipt.startedAtMs)
        assertEquals(listOf("main" to video, "spare" to video), source.requests)
        instrument.useSession(Session(launch = 2L))
        assertEquals(receipt, instrument.state.value.measured)
        assertFalse(receipt.context == instrument.state.value.session?.context)
    }

    @Test fun refreshingOneObservationRetainsTheCompletedReadingButAReusedIdStartsANewView() = runTest {
        val original = observation(video).copy(open = true, port = 443, transport = "TCP")
        val closed = original.copy(download = 105, open = false)
        val session = Session()
        val check = SiteCheck(this, original)
        check.useSession(session)
        check.chooseReserve(null)
        check.start()
        runCurrent()
        session.release("main", reply)
        advanceUntilIdle()
        val reading = requireNotNull(check.state.value.measured)
        check.chooseObservation(closed)
        assertEquals(closed, check.state.value.observation)
        assertEquals(reading, check.state.value.measured)
        assertEquals(listOf("main" to video), session.requests)
        assertFalse(original.updates(closed))
        assertFalse(closed.copy(port = 8443).updates(original))
        assertFalse(closed.copy(transport = "UDP").updates(original))
        assertFalse(closed.copy(startedAtMs = null).updates(original.copy(startedAtMs = null)))
        val newer = closed.copy(startedAtMs = 57L)
        assertFalse(newer.updates(closed))
        check.chooseObservation(newer)
        assertNull(check.state.value.measured)
        assertEquals(newer, check.state.value.observation)
        assertEquals(listOf("main" to video), session.requests)
    }

    @Test fun oldResultsCannotMakeItIntoANewAddressOrSession() = runTest {
        val source = Session()
        val instrument = SiteCheck(this, observation(video))
        instrument.useSession(source)
        instrument.start()
        runCurrent()
        source.release("main", timedOut)
        runCurrent()
        instrument.useSession(Session(launch = 1L, revision = 2L))
        source.release("spare", reply)
        advanceUntilIdle()
        assertEquals(SiteCheckPhase.CONTEXT_CHANGED, instrument.state.value.measured?.phase)
        assertEquals(mapOf("main" to timedOut), instrument.state.value.measured?.readings)

        instrument.edit("new.example")
        assertTrue(instrument.applyAddress())
        assertNull(instrument.state.value.measured)
        assertNull(instrument.state.value.observation)
        assertEquals("new.example", instrument.state.value.address?.host)
    }

    @Test fun liveStagesBelongToTheActiveExitAndLateStagesCannotReviveAStoppedCheck() = runTest {
        val source = Session()
        val instrument = SiteCheck(this, observation(video))
        instrument.useSession(source)
        instrument.start()
        runCurrent()
        source.stage("main", SiteProbeStage.CONNECT)
        runCurrent()
        assertEquals(SiteProbeStage.CONNECT, instrument.state.value.measured?.liveStage)
        source.stage("main", SiteProbeStage.TLS)
        runCurrent()
        assertEquals(SiteProbeStage.TLS, instrument.state.value.measured?.liveStage)
        source.release("main", timedOut.copy(reached = SiteProbeStage.TLS))
        runCurrent()
        assertNull(instrument.state.value.measured?.liveStage)
        assertEquals(listOf("main" to video, "spare" to video), source.requests)
        source.stage("main", SiteProbeStage.TLS)
        source.stage("spare", SiteProbeStage.CONNECT)
        runCurrent()
        assertEquals(SiteProbeStage.CONNECT, instrument.state.value.measured?.liveStage)
        instrument.stop()
        source.stage("spare", SiteProbeStage.TLS)
        source.release("spare", reply)
        advanceUntilIdle()
        val measurement = checkNotNull(instrument.state.value.measured)
        assertEquals(SiteCheckPhase.STOPPED, measurement.phase)
        assertEquals(setOf("main"), measurement.readings.keys)
        assertNull(measurement.liveStage)
    }

    @Test fun stopAndReserveChangesLeaveNoQueuedSecondRequest() = runTest {
        val source = Session()
        val instrument = SiteCheck(this, observation(video))
        instrument.useSession(source)
        instrument.start()
        runCurrent()
        instrument.stop()
        source.release("main", timedOut)
        advanceUntilIdle()
        assertEquals(SiteCheckPhase.STOPPED, instrument.state.value.measured?.phase)
        assertEquals(listOf("main" to video), source.requests)
        instrument.chooseReserve(null)
        instrument.start()
        advanceUntilIdle()
        assertEquals(SiteCheckPhase.COMPLETE, instrument.state.value.measured?.phase)
        assertEquals(listOf("main" to video, "main" to video), source.requests)
    }

    @Test fun directBlockAndAddressWithoutDomainNeverRequestEvenWhenVpnIsAvailable() = runTest {
        val source = Session()
        val instrument = SiteCheck(this)
        instrument.useSession(source)
        for ((target, reason) in listOf(
            observation(video).copy(route = SiteRoute.DIRECT) to SiteCheckUnavailable.DIRECT,
            observation(video).copy(route = SiteRoute.BLOCK) to SiteCheckUnavailable.BLOCK,
            observation(checkNotNull(SiteAddress.parse("192.0.2.7"))) to SiteCheckUnavailable.ADDRESS_WITHOUT_DOMAIN,
        )) {
            instrument.chooseObservation(target)
            assertEquals(reason, instrument.state.value.restriction)
            instrument.start()
        }
        advanceUntilIdle()
        assertTrue(source.requests.isEmpty())
    }

    @Test fun malformedInputIsNeverForwardedAndIdnIsNormalized() {
        val address = checkNotNull(SiteAddress.parse("HTTP://ПРИМЕР.РФ:80/path#fragment"))
        assertEquals("https://xn--e1afmkfd.xn--p1ai/", address.httpsUrl)
        for (invalid in listOf(
            "user@example.org", "https://user:pass@example.org/", "ftp://example.org", "example.org:8080",
            "https://example.org%2fother", "example.org\nother.org", "https://evil\\@example.org"
        )) {
            assertNull(invalid, SiteAddress.parse(invalid))
        }
        for (local in listOf("127.0.0.1", "[2001:db8::1]", "host.local", "device.home.arpa", "intranet")) {
            assertNull(checkNotNull(SiteAddress.parse(local)).httpsUrl)
        }
    }

    private fun observation(address: SiteAddress) = SiteObservation("1", address, SiteRoute.VPN, "vpn", null, 2L, 3, 0, false)

    private class Session(launch: Long = 1L, revision: Long = 1L) : SiteCheckSession {
        override val context = SiteContext(launch, BoostNetwork("wifi", "Тестовая сеть"), revision)
        override val primary = SiteExit("main", "Работа")
        override val reserves = listOf(SiteExit("spare", "Резерв"))
        val requests = mutableListOf<Pair<String, SiteAddress>>()
        private val responses = (listOf(primary) + reserves).associate { it.id to CompletableDeferred<SiteReading>() }
        private val listeners = mutableMapOf<String, (SiteProbeStage) -> Unit>()
        override fun route(address: SiteAddress) = SiteRoute.VPN
        override fun current(exitId: String) = exitId in responses
        override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
            requests += exitId to address
            listeners[exitId] = onStage
            return responses.getValue(exitId).await()
        }
        fun stage(id: String, stage: SiteProbeStage) {
            listeners.getValue(id)(stage)
        }
        fun cancel(id: String) {
            responses.getValue(id).cancel()
        }
        fun release(id: String, reading: SiteReading) {
            responses.getValue(id).complete(reading)
        }
    }
}
