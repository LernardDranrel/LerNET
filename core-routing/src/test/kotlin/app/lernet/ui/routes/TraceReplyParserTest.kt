package app.lernet.ui.routes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceReplyParserTest {
    @Test fun rejectsOverlongV6GroupsAndAmbiguousEmbeddedIpv4() {
        for (invalid in listOf("2001::099.1.2.3", "::00000:1", "ff:11111::", "ffff::1::2", "2001:db8::1:2:3:4:5:6")) {
            assertNull(invalid, TraceReplyParser.literalAddress(invalid))
            assertNull(invalid, TraceReplyParser.parse("  2 $invalid 8 ms"))
        }
        assertEquals(16, TraceReplyParser.literalAddress("::ffff:10.1.2.3")?.address?.size)
        assertEquals(16, TraceReplyParser.literalAddress("ffff:ffff:ffff:ffff:ffff:ffff:255.255.255.255")?.address?.size)
    }

    @Test fun scopesAreOnlyAllowedOnNumericIpv6AndMustBeComplete() {
        for (invalid in listOf("127.0.0.1%private", "fe80::1%", "::1%wlan%0", "127.0.0.1fake", "127.00.0.1", "2001:ffff:gggg:1::1")) {
            assertNull(invalid, TraceReplyParser.literalAddress(invalid))
            assertNull(invalid, TraceReplyParser.parse("  2 $invalid 8 ms"))
        }
        assertEquals(TraceReply(2, "fe80::1%wlan0", 8), TraceReplyParser.parse("  2 fe80::1%wlan0 8 ms"))
    }

    @Test
    fun readsWindowsAndLinuxRecordsWithoutGivingTheNextRouterTheSameDelay() {
        val captured = """
            traceroute to example.test
             1  10.1.0.1  2.240 ms  2.701 ms
             2  * * *
             3  2001:4860:4860::8888  31,3 ms  36.1 ms
             4  1.1.1.1  *  8.8.8.8  29.001 ms
             5    <1 мс   <1 мс   *    192.168.1.1
            Trace complete.
        """.trimIndent()
        assertEquals(
            listOf(
                TraceReply(1, "10.1.0.1", 2), TraceReply(2, null, null),
                TraceReply(3, "2001:4860:4860::8888", 31), TraceReply(4, "1.1.1.1", null),
                TraceReply(5, "192.168.1.1", 1)
            ),
            TraceReplyParser.read(captured)
        )
        assertNull(TraceReplyParser.parse("  1 node1.2.3.4.example.test 8 ms"))
    }

    @Test fun keepsAllNumericSamplesButNoLabelsFromThePastedText() {
        val raw = """
            1  <1 мс   *    0,305 мс     PRIVATE.net [192.168.10.1]
            2  * * *  Превышен интервал ожидания.
            3  2001:4860:4860::8888  19.004 ms 20.50 ms  * 192.0.2.1  65,3 ms
            4  192.0.2.2 * 192.0.2.3 7 ms
        """.trimIndent()
        val document = TraceReplyParser.document(raw)
        assertNull(document.problem)
        assertEquals(listOf("<1", null, "0.305"), document.measurements.getValue(1).single().timesMs)
        assertEquals(TraceMeasurements(null, listOf(null, null, null)), document.measurements.getValue(2).single())
        assertEquals(
            listOf(
                TraceMeasurements("2001:4860:4860::8888", listOf("19.004", "20.50", null)),
                TraceMeasurements("192.0.2.1", listOf("65.3"))
            ),
            document.measurements.getValue(3)
        )
        assertEquals(TraceReply(4, "192.0.2.2", null), document.rows.last())
        assertEquals(listOf("7"), document.measurements.getValue(4).last().timesMs)
        assertTrue("PRIVATE" !in document.toString())
        assertTrue(TraceReplyParser.document(raw + "\n1 * * *").measurements.isEmpty())
    }

    @Test fun localisedUnitsAreWholeWordsOnEverySupportedJdk() {
        for (delay in listOf("7.5 MS", "8мс", "<8 мс", "7,9 мС")) {
            assertEquals(8, TraceReplyParser.parse("  3   $delay    192.0.2.3")!!.millis)
        }
        for (bad in listOf("8 msec", "8 мсв", "item8 ms", "-8 ms", "0e8 ms")) {
            assertNull(TraceReplyParser.parse("3  192.0.2.3  $bad")!!.millis)
        }
    }

    @Test fun pastingTwoDifferentRoutesCannotSpliceTheirAddressesIntoOneJourney() {
        val first = "1  192.0.2.1  3 ms\n2  * * *"
        val second = "1  198.51.100.1  2 ms\n2  198.51.100.45  16 ms\n3  203.0.113.8  19 ms"
        assertTrue(TraceReplyParser.read("$first\n$second").isEmpty())
        for (header in listOf("traceroute to b.test", "Tracing route to b.test", "Трассировка маршрута к b.test")) {
            assertTrue(TraceReplyParser.read("$first\n$header\n4 198.51.100.45 16 ms").isEmpty())
        }
        assertTrue(TraceReplyParser.read("$second\n$first").isEmpty())
        assertTrue(TraceReplyParser.read("1  192.0.2.1\n5  198.51.100.13\n3  198.51.100.2").isEmpty())
        assertEquals(listOf(1, 4), TraceReplyParser.read("1  192.0.2.1\n4  * * *").map { it.hop })
    }

    @Test fun aTextAsteriskOrAnUnrelatedFootnoteIsNotAProbeTimeout() {
        assertNull(TraceReplyParser.parse("  1  заметки *проверено*"))
        assertNull(TraceReplyParser.parse("  2  malformed*name"))
        assertEquals(TraceReply(2, null, null), TraceReplyParser.parse("  2  *    *    *   Превышен интервал ожидания."))
        assertEquals(TraceReply(3, null, null), TraceReplyParser.parse("  3  *"))
    }

    @Test fun unreasonablyLargeInputsAreRejectedAsAWholeWithoutAFalseRoute() {
        val prefix = "1 192.0.2.1 1 ms\n"
        val huge = prefix + "2 198.51.100.2 " + "9".repeat(131_072)
        assertEquals(TraceReplyParser.Problem.TOO_LARGE, TraceReplyParser.document(huge).problem)
        assertTrue(TraceReplyParser.read(huge.take(8_000)).isEmpty())
        assertNull(TraceReplyParser.parse("2 198.51.100.2 " + "9".repeat(2_000) + " ms")!!.millis)
        assertEquals(3, TraceReplyParser.parse("2 198.51.100.2  3.147ms")!!.millis)
    }
}
