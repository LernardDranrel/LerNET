package app.lernet.engine.policy

import app.lernet.engine.text.ExpertWords
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpertDirectNetworkFactsTest {
    private fun parse(raw: String) = directNetworkFacts(Json.parseToJsonElement(raw).jsonObject, 100)

    @Test fun `numeric epoch and finite capability states cross both platform contracts`() {
        val facts = parse(
            """{"network_epoch":3,"direct_families":{
                "ipv4":"available","ipv6":"unavailable","source":"windows_routes","interface":"Ethernet"}}""",
        )!!
        assertEquals(3, facts.networkEpoch)
        assertEquals(DirectFamilyAvailability.AVAILABLE, facts.ipv4)
        assertEquals(DirectFamilyAvailability.UNAVAILABLE, facts.ipv6)
        assertEquals("Ethernet", facts.interfaceName)
    }

    @Test fun addressesDoNotImplyRoutesAndUnknownIsNotAbsence() {
        val raw = """{"network_epoch":2,"direct_families":{
            "source":"platform_underlay_addresses","interface":"wlan0","ipv4":"unknown","ipv6":"unavailable",
            "source_addresses":{"ipv4":true,"ipv6":false}}}"""
        val facts = parse(raw)!!
        assertEquals(true, facts.sourceIpv4)
        assertEquals(false, facts.sourceIpv6)
        assertEquals(DirectFamilyAvailability.UNKNOWN, facts.ipv4)
        assertEquals("есть адрес", ExpertWords.directFamily(facts, false))
        assertEquals("нет подходящего адреса", ExpertWords.directFamily(facts, true))
        assertNull(parse(raw.replace("true", "\"true\""))!!.sourceIpv4)
        assertNull(parse(raw.replace("false", "true"))!!.sourceIpv6)
        val windows = parse(raw.replace("platform_underlay_addresses", "windows_routes"))!!
        assertNull(windows.sourceIpv4)
        assertEquals("недостаточно данных", ExpertWords.directFamily(windows, false))
        val legacy = parse(raw.replace("source_addresses", "earlier_core"))!!
        assertEquals("недостаточно данных", ExpertWords.directFamily(legacy, false))
        assertNull(legacy.sourceIpv6)
    }

    @Test fun `missing or malformed route evidence never means no route`() {
        assertNull(parse("""{"network_epoch":0}"""))
        assertNull(parse("""{"network_epoch":"0","direct_families":{}}"""))
        assertNull(parse("""{"network_epoch":-1,"direct_families":{}}"""))
        val unknown = parse(
            """{"network_epoch":0,"direct_families":{
                "ipv6":"new-state","source":"arbitrary-provider-text","interface":"bad\nname"}}""",
        )!!
        assertEquals(DirectFamilyAvailability.UNKNOWN, unknown.ipv6)
        assertEquals("unknown", unknown.source)
        assertNull(unknown.interfaceName)
    }
}
