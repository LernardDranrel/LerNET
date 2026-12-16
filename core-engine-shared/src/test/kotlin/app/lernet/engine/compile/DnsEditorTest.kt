package app.lernet.engine.compile

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsEditorTest {
    private val source = """{"servers":[
        {"tag":"local-a","type":"udp","server":"192.0.2.1","server_port":5353},
        {"tag":"remote-b","type":"tls","server":"dns.example","tls":{"server_name":"dns.example"}}
        ],"final":"local-a","rules":[{"domain":"example.test","server":"local-a"}]}"""

    @Test fun changingDefaultKeepsRuleTargetsAndAdvancedValues() {
        val rows = DnsDraft.read(source)
        assertTrue(rows[0].referenced)
        assertEquals("local-a", DnsDraft.primary(rows)?.tag)
        val changed = DnsDraft.select(rows, 1)
        val output = requireNotNull(DnsDraft.writeAll(source, changed))
        val before = Json.parseToJsonElement(source).jsonObject
        val after = Json.parseToJsonElement(output).jsonObject
        assertEquals("remote-b", after["final"]?.jsonPrimitive?.content)
        assertEquals(before["rules"], after["rules"])
        assertEquals(before["servers"], after["servers"])
        assertEquals("remote-b", DnsDraft.primary(DnsDraft.read(output))?.tag)
        val deleted = DnsDraft.writeAll(output, changed.take(1))
        assertEquals("local-a", DnsDraft.primary(DnsDraft.read(deleted))?.tag)
    }

    @Test fun addressesAreSingleHostsAndPortsMayBeInherited() {
        val row = DnsDraft.read(source).first().copy(port = "")
        for (host in listOf("127.0.0.1", "2001:db8::1", "пример.рф", "resolver.example")) {
            assertTrue(host, DnsDraft.valid(row.copy(server = host)))
        }
        for (host in listOf("1.2.3.256", "dns.example:53", "https://dns.example/query", "a@b", "")) {
            assertFalse(host, DnsDraft.valid(row.copy(server = host)))
        }
        assertFalse(DnsDraft.valid(row.copy(port = "65536")))
        assertEquals(853, DnsDraft.defaultPort("tls"))
        assertEquals(443, DnsDraft.defaultPort("h3"))
        assertEquals(53, DnsDraft.defaultPort("tcp"))
    }

    @Test fun newRowsHaveStableTagsAndDuplicateTagsAreNotChosen() {
        val rows = DnsDraft.add(DnsDraft.read(source))
        val changed = DnsDraft.select(rows, rows.last().index)
        assertEquals(rows.last().tag, DnsDraft.primary(changed)?.tag)
        val ambiguous = rows + rows.last().copy(index = -2)
        assertSame(ambiguous, DnsDraft.select(ambiguous, -2))
    }
}
