package app.lernet.engine.policy

import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.compile.ConfigAssembler
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderMeasurementsTest {
    private val a = NormalizedOutbound(
        "oa", "proxy", "socks",
        """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":11011}"""
    )
    private val ledger = FolderMeasurements()
    private fun read(now: Long, revision: NormalizedOutbound = a) = ledger.read(now) { revision }

    @Test fun onlyRecentConsecutiveChecksOfOneRevisionCount() {
        ledger.path(ledger.begin("a", a), 0, 100)
        assertEquals(1L, read(100).paths.getValue("a").latencyMs)
        ledger.path(ledger.begin("a", a), 22, 200)
        assertEquals(2, read(200).paths.getValue("a").consecutiveSuccesses)
        ledger.path(ledger.begin("a", a), 12, 46_000)
        assertEquals(1, read(46_000).paths.getValue("a").consecutiveSuccesses)
        ledger.path(ledger.begin("a", a), null, 46_001)
        assertEquals(0, read(46_002).paths.getValue("a").consecutiveSuccesses)
        val edited = a.copy(singBoxJson = a.singBoxJson.replace("11011", "22022"))
        assertTrue(read(46_001, edited).paths.isEmpty())
        ledger.path(ledger.begin("a", edited), 24, 46_002)
        assertTrue(read(46_002).paths.isEmpty())
        assertEquals(1, read(46_002, edited).paths.getValue("a").consecutiveSuccesses)
        assertTrue(read(96_000, edited).paths.isEmpty())
    }

    @Test fun delayedResponseCannotReplaceANewerOneOrCrossNetworks() {
        val first = ledger.begin("a", a)
        val last = ledger.begin("a", a)
        assertTrue(ledger.path(last, 10, 200))
        assertFalse(ledger.path(first, null, 201))
        assertFalse(ledger.path(last, 1, 202))
        assertEquals(10L, read(202).paths.getValue("a").latencyMs)
        val pending = ledger.begin("a", a)
        ledger.clear()
        ledger.server(pending, BackupHealth(true, 4L, 203, false))
        assertFalse(ledger.path(pending, 9L, 203))
        assertEquals(FolderReadings(), read(204))
    }

    @Test fun tcpCanOnlyMoveVerificationForwardWithinCountryAndNeverSuppliesAPath() {
        val ids = listOf("a", "b", "c", "d")
        ledger.server(ledger.begin("c", a), BackupHealth(true, 7L, 90, false))
        val readings = read(100)
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        assertTrue(readings.paths.isEmpty())
        assertEquals(ids, readings.order(policy, ids, nowMs = 100))
        assertEquals(listOf("c", "b", "d"), readings.order(policy, ids, "a", 100))
        assertEquals(listOf("b", "c", "d"), readings.order(policy.copy(order = MemberOrder.LATENCY), ids, "a", 100))
        val same = policy.copy(country = CountryFallback.REQUIRE_PREVIOUS, countries = mapOf("a" to "NL", "b" to "NL", "d" to "NL"))
        assertEquals(listOf("d"), readings.copy(resting = setOf("b")).order(same, ids, "a", 100))
        ledger.path(ledger.begin("b", a), null, 100)
        assertEquals(listOf("c", "d", "b"), read(101).order(policy.copy(order = MemberOrder.LATENCY), ids, "a", 101))
    }

    @Test fun diagnosticHasNoInboundOrOperatingSystemListenerAndCannotClaimDirect() {
        val config = ConfigAssembler.diagnostic(a)
        val root = Json.parseToJsonElement(config.json).jsonObject
        assertEquals(setOf("dns", "route", "outbounds", "log"), root.keys)
        assertEquals("\"proxy\"", root["route"]!!.jsonObject["final"].toString())
        assertFalse(config.json.contains("listen_port"))
        assertTrue(runCatching { ConfigAssembler.diagnostic(a.copy(singBoxJson = """{"type":"direct"}""")) }.isFailure)
        assertTrue(runCatching { ConfigAssembler.diagnostic(a.copy(singBoxJson = """{"type":"socks","detour":"direct"}""")) }.isFailure)
    }
}
