package app.lernet.engine.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficWindowTest {
    private val anchor = 1_755_153_600_000L
    private fun row(id: String, delta: Long) =
        TrafficEntry(id, "App", "EXAMPLE.test.", "Работа", 20, 1_000, false, anchor - delta)

    @Test fun previousAndSelectedRangesDoNotDoubleCountStartsAtTheBoundary() {
        val records = listOf(
            row("latest", 0), row("inside", 59_999), row("edge", 60_000),
            row("then", 119_999), row("past", 120_000), row("bad", 0).copy(startedAtMs = null)
        )
        val window = TrafficWindows(records, 1)
        assertEquals(1, window.undated)
        assertEquals(anchor, window.latest)
        assertEquals(listOf("latest", "inside"), window.at(0).group.entries.map { it.id })
        assertEquals(listOf("edge", "then"), window.at(1).group.entries.map { it.id })
        val change = window.compare(0, BreakdownBy.DESTINATION).single()
        assertEquals("example.test", change.label)
        assertSame(records[2], change.earlier.entries.first())
        assertSame(records.first(), change.later.entries.first())
        assertEquals(2L, window.older(1))
        assertEquals(0L, window.newer(1))
        assertNull(window.newer(0))
    }

    @Test fun aLongGapDoesNotAllocateEmptyMinutesOrPretendTheyWereObserved() {
        val window = TrafficWindows(
            listOf(
                row("recent", 0), row("past", 86_400_000),
                row("invalid", 0).copy(startedAtMs = Long.MAX_VALUE), row("missing", 0).copy(startedAtMs = 0)
            ),
            1
        )
        assertEquals(2, window.undated)
        assertEquals(1_440L, window.older(0))
        assertTrue(window.at(1).group.entries.isEmpty())
        assertEquals(0L, window.newer(1_440))
        assertEquals(12, window.page(1_440).size)
        assertEquals(1, window.page(1_440).last().group.entries.size)
        assertNull(TrafficWindows(emptyList(), 5).latest)
        val longer = TrafficWindows(window.at(0).group.entries, 30)
        assertEquals(48L, longer.offset(window.at(1_440).untilMs))
    }

    @Test fun prohibitionsUnknownEndErrorsAndMissingCountersAreDifferentFacts() {
        val event = row("one", 0).copy(download = 0, policyRevision = 3)
        val rows = listOf(
            event, event.copy(id = "2", blocked = true, failed = true, policyRevision = 2),
            event.copy(id = "3", failed = true, policyRevision = 2), event.copy(id = "4", active = true),
            event.copy(id = "5", active = null), event.copy(id = "6", countersKnown = false)
        )
        val group = TrafficWindows(rows, 5).at(0).group
        assertEquals(1, group.active)
        assertEquals(1, group.failures)
        assertEquals(1, group.silent)
        assertEquals(1, group.blocks)
        assertEquals(1, group.unknown)
        assertEquals(1, group.missingCounters)
        assertEquals(100L, group.total)
        assertEquals(setOf("Версия 2", "Версия 3"), group.groups(BreakdownBy.REVISION).map { it.label }.toSet())
        assertFalse(BreakdownBy.REVISION in TrafficGroup("", listOf(row("ordinary", 0))).dimensions)
    }

    @Test fun aShutdownIsNotASilentCloseAndARecordedExitCannotBeRelabelled() {
        val host = requireNotNull(SiteAddress.parse("work.example"))
        val row = SiteObservation(
            "one", host, SiteRoute.VPN, "proxy", null, anchor, 55, 0,
            open = null, outboundTags = listOf("proxy"), observedExit = "Первая"
        )
        val later = SiteExitNames(anchor, "proxy", "Вторая", emptyMap())
        assertEquals("Первая", later.apply(row).exit)
        assertEquals("Первая", TrafficEntry.from(row, "App").route)
        assertEquals(TransferMark.UNOBSERVED, row.mark)
        assertTrue(requireNotNull(ConnectionTape.capture(listOf(row))).silent.isEmpty())
        assertEquals(TransferMark.RECEIVED, row.copy(download = 1).mark)
        assertEquals(TransferMark.SILENT, row.copy(open = false).mark)
    }
}
