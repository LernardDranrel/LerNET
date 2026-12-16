package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsChoiceTest {
    private val source = """{"servers":[
        {"type":"udp","tag":"site","server":"192.0.2.3"},
        {"type":"udp","tag":"dns-direct","server":"192.0.2.4"},
        {"type":"local","tag":"local"}
    ],"final":"site","rules":[
        {"domain_suffix":["one.test"],"server":"site"},
        {"domain":["two.test"],"server":"dns-direct","disable_cache":true},
        {"rule_set":"office","action":"route","server":"local"},
        {"domain_suffix":["three.test"],"action":"reject"}
    ]}"""

    @Test fun keptBootstrapResolversDoNotTakeSiteNamesOutOfTunnelMode() {
        for (encoded in listOf(source, DnsBlock.prepare(source, "edge", DnsPolicy.TUNNEL).dns.toString())) {
            val result = DnsBlock.prepare(encoded, "edge", DnsPolicy.TUNNEL).dns
            val before = Json.parseToJsonElement(source).jsonObject["rules"]!!.jsonArray
            val after = result["rules"]!!.jsonArray
            assertEquals(4, after.size)
            assertEquals(before.last(), after.last())
            repeat(3) { i ->
                assertEquals(before[i].jsonObject - "server", after[i].jsonObject - "server")
                assertEquals(DnsBlock.TUNNEL_TAG, after[i].jsonObject["server"]!!.jsonPrimitive.content)
            }
        }
        val original = Json.parseToJsonElement(source).jsonObject
        val profile = DnsBlock.prepare(source, "edge", DnsPolicy.PROFILE).dns
        assertEquals(original["rules"], profile["rules"])
        assertEquals(original["final"], profile["final"])
    }

    @Test fun editingAnAddressDoesNotChangeTheDefaultResolverSilently() {
        val noFinal = """{"servers":[{"type":"https","tag":"one","server":"192.0.2.1"}]}"""
        val before = DnsBlock.prepare(noFinal, "edge", DnsPolicy.PROFILE).dns["final"]
        val edits = DnsDraft.read(noFinal).map { it.copy(server = "192.0.2.2") }
        val change = DnsDraft.writeAll(noFinal, edits)
        assertEquals(before, DnsBlock.prepare(change, "edge", DnsPolicy.PROFILE).dns["final"])
        val explicit = DnsDraft.writeAll(noFinal, DnsDraft.select(edits, edits.first().index))
        assertEquals(JsonPrimitive("one"), DnsBlock.prepare(explicit, "edge", DnsPolicy.PROFILE).dns["final"])
    }

    @Test fun groupDependenciesAreBidirectionalAndAHostThatLooksLikeATagDoesNotPinARow() {
        val raw = """{"servers":[{"type":"group","tag":"all","servers":"dns-1"},
            {"type":"tcp","tag":"dns-1","server":"system","domain_resolver":{"server":"all"}},
            {"type":"local","tag":"system"},{"type":"udp","server":"192.0.2.1"}],"final":"all"}"""
        val rows = DnsDraft.read(raw)
        assertEquals(listOf("all", "dns-1"), rows.filter { it.referenced }.map { it.tag })
        val root = buildJsonObject { put("dns", Json.parseToJsonElement(raw)) }
        assertTrue(DnsDependency.dangling(root).any { it.contains("resolver cycle") })
        assertSame(rows, DnsDraft.remove(rows, 1))
        val selected = DnsDraft.select(rows, 3)
        assertEquals("dns-2", DnsDraft.primary(selected)?.tag)
        assertEquals("dns-2", DnsDraft.primary(DnsDraft.read(DnsDraft.writeAll(raw, selected)))?.tag)
    }

    @Test fun removingAPrimaryGroupReleasesItsMembersAndUsesTheAnnouncedReplacement() {
        val raw = """{"servers":[{"type":"group","tag":"all","servers":["a","b"]},
            {"type":"udp","tag":"a","server":"192.0.2.1"},{"type":"udp","tag":"b","server":"192.0.2.2"}],
            "rules":[{"domain_suffix":["one.test"],"server":"b"}],"final":"all"}"""
        val rows = DnsDraft.read(raw)
        val changed = DnsDraft.remove(rows, 0)
        assertEquals("a", DnsDraft.primary(changed)?.tag)
        assertEquals(listOf("b"), changed.filter { it.referenced }.map { it.tag })
        assertEquals("a", DnsDraft.primary(DnsDraft.read(DnsDraft.writeAll(raw, changed)))?.tag)
        val last = DnsDraft.remove(changed, 1)
        assertEquals("b", DnsDraft.primary(last)?.tag)
        assertSame(last, DnsDraft.remove(last, 2))
    }

    @Test fun dnsGroupsRetainTheirMembersAndRejectOrphanedReferences() {
        val raw = """{"servers":[{"type":"group","tag":"all","servers":["a","b"]},
            {"type":"tls","tag":"a","server":"192.0.2.1"},
            {"type":"https","tag":"b","server":"192.0.2.2"},
            {"type":"udp","tag":"spare","server":"192.0.2.3"}],"final":"all"}"""
        val rows = DnsDraft.read(raw)
        assertEquals(listOf("a", "b"), rows.filter { it.referenced }.map { it.tag })
        val incomplete = Json.parseToJsonElement(raw.replace("\"a\",\"b\"", "\"a\",\"missing\"")).jsonObject
        val root = buildJsonObject { put("dns", incomplete) }
        assertTrue(DnsDependency.dangling(root).any { it.contains("missing") })
    }
}
