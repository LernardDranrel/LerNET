package app.lernet.ui.routes

import org.junit.Assert.*
import org.junit.Test

class TraceReplyParserTest {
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
        assertEquals(listOf(TraceReply(1, "10.1.0.1", 2), TraceReply(2, null, null),
            TraceReply(3, "2001:4860:4860::8888", 31), TraceReply(4, "1.1.1.1", null),
            TraceReply(5, "192.168.1.1", 1)), TraceReplyParser.read(captured))
        assertNull(TraceReplyParser.parse("  1 node1.2.3.4.example.test 8 ms"))
    }
}
