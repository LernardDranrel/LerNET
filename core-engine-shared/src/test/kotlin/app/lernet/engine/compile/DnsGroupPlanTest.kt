package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsGroupPlanTest {
    private val raw = """{"servers":[
        {"type":"https","tag":"dns-1","server":"192.0.2.1","headers":{"Authorization":"PRIVATE"}},
        {"type":"tls","server":"192.0.2.2"},
        {"type":"udp","tag":"other","server":"192.0.2.3"},
        {"type":"group","tag":"group-1","servers":"dns-1","error_ttl":"1m15s","extra":{"x":1}}
    ],"final":"dns-1"}"""

    @Test fun durationEntryCanExplainCompoundUnitsWithoutRoundingOrGuessing() {
        for ((text, seconds) in mapOf(
            "65s" to 65, "1m5s" to 65, "2h3m4s" to 7384, "0.5m" to 30,
            "1000ms" to 1, "1000000µs" to 1, "1000000000ns" to 1, "2147483647s" to Int.MAX_VALUE
        )) {
            assertEquals(seconds, DnsGroupOptions.wholeSeconds(text))
        }
        for (text in listOf("0s", "", "1s1ns", "999ms", "9", "-1m", "abc5s", "1.5s", "1m2", "1S", "2147483648s", "9".repeat(90) + "h")) {
            assertNull(text, DnsGroupOptions.wholeSeconds(text))
        }
    }

    @Test fun eachRejectedResolverHasAReasonAndAVerifiedReplacement() {
        val raw = """{"servers":[{"type":"local","tag":"ok"},{"type":"local","tag":"repeat"},
            {"type":"local","tag":"repeat"},{"type":"group","tag":"other","servers":"me"},
            {"type":"group","tag":"me","servers":["ok","ok","other","repeat","missing","","me"]}]}"""
        val plan = DnsGroupPlan(DnsDraft.read(raw), 4)
        assertEquals(listOf(0), plan.selected)
        assertEquals(
            listOf("DUPLICATE", "CYCLE", "AMBIGUOUS", "NOT_FOUND", "EMPTY", "CYCLE"),
            plan.rejected.map { it.problem.name }
        )
        assertEquals(6, plan.missing)
        val repaired = plan.commit(plan.selected, DnsGroupMode.STABLE, false, "", "")
        assertEquals(0, DnsGroupPlan(repaired, 4).missing)
    }

    @Test fun creatingAGroupNeverMakesItPrimaryImplicitlyOrRewritesProviderFields() {
        val rows = DnsDraft.read(raw)
        val new = DnsGroupPlan(rows, null)
        assertTrue(new.selected.isEmpty())
        val edited = new.commit(listOf(0, 1), DnsGroupMode.STABLE, false, "", "")
        assertEquals("dns-1", DnsDraft.primary(edited)?.tag)
        assertEquals("group-2", edited.last().tag)
        assertEquals("dns-2", edited[1].tag)
        assertTrue(rows[1].tag.isEmpty())
        assertEquals(listOf("dns-1", "dns-2"), edited.last().group!!.members)
        assertSame(edited, DnsDraft.remove(edited, 1))
        val encoded = requireNotNull(DnsDraft.writeAll(raw, edited))
        val source = Json.parseToJsonElement(raw).jsonObject["servers"]!!.jsonArray
        val saved = Json.parseToJsonElement(encoded).jsonObject["servers"]!!.jsonArray
        for (index in listOf(0, 2, 3)) assertEquals(source[index], saved[index])
        assertEquals(saved[1].jsonObject - "tag", source[1].jsonObject)
        val reload = DnsDraft.read(encoded)
        assertEquals("stable", reload.last().group?.mode)
        assertEquals("dns-1", DnsDraft.primary(reload)?.tag)
        assertEquals(listOf(0, 1), DnsGroupPlan(reload, 4).selected)
        assertFalse("PRIVATE" in edited.toString())
    }

    @Test fun updatingOneGroupFromAnArchivePreservesCustomTimeoutsAndOriginalShapes() {
        val original = DnsDraft.read(raw)
        val action = DnsGroupPlan(original, 3)
        assertEquals(listOf(0), action.selected)
        assertEquals("1m15s", action.original?.errorTtl)
        val same = action.commit(action.selected, DnsGroupMode.STABLE, false, "1m15s", "")
        assertEquals(original, same)
        val next = action.commit(listOf(2, 0), DnsGroupMode.FASTEST, true, "1m15s", "90s")
        val edited = requireNotNull(DnsDraft.writeAll(raw, next))
        val dns = DnsBlock.prepare(edited, "proxy", DnsPolicy.PROFILE).dns
        val group = dns.getValue("servers").jsonArray[3].jsonObject
        assertEquals("group-1", dns.getValue("final").jsonPrimitive.content)
        assertEquals("fastest", group.getValue("mode").jsonPrimitive.content)
        assertEquals("90s", group.getValue("win_ttl").jsonPrimitive.content)
        assertEquals("1m15s", group.getValue("error_ttl").jsonPrimitive.content)
        assertEquals(JsonPrimitive(1), group.getValue("extra").jsonObject.getValue("x"))
        assertFalse(group.containsKey("domain_resolver") || group.containsKey("detour"))
        assertEquals(listOf("other", "dns-1"), group["servers"]!!.jsonArray.map { it.jsonPrimitive.content })
        val parallel = DnsGroupPlan(next, 3).commit(listOf(0, 2), DnsGroupMode.PARALLEL, true, "", "")
        assertEquals("90s", parallel.last().group!!.winTtl)
        assertEquals("", parallel.last().group!!.errorTtl)
        assertEquals("parallel", parallel.last().group!!.mode)
    }

    @Test fun selectionCannotCrossAGraphCycleOrReintroduceAnInvalidArchive() {
        val source = """{"servers":[{"type":"local","tag":"local"},
            {"type":"group","tag":"A","servers":["local","absent"]},
            {"type":"group","tag":"B","servers":["A"]},
            {"type":"https","tag":"C","server":"dns.example","domain_resolver":"B"},
            {"type":"group","tag":"D","servers":["C"]}]}"""
        val plan = DnsGroupPlan(DnsDraft.read(source), 1)
        assertEquals(1, plan.missing)
        assertEquals(listOf(0), plan.selected)
        assertEquals(listOf("local"), plan.pool.filter(plan::allowed).map { it.tag })
        for (selection in listOf(emptyList(), listOf(0, 0), listOf(1), listOf(0, 2), listOf(3), listOf(4), listOf(5))) {
            assertTrue(runCatching { plan.commit(selection, DnsGroupMode.STABLE, false, "", "") }.isFailure)
        }
        for (ttl in listOf("0s", "-12s", "2147483648s", "29", "s", "0.5s", "garbage")) {
            assertTrue(runCatching { plan.commit(listOf(0), DnsGroupMode.STABLE, false, ttl, "") }.isFailure)
        }
        val fixed = plan.commit(listOf(0), DnsGroupMode.STABLE, false, "1s", "")
        val written = DnsDraft.writeAll(source, fixed)!!
        assertFalse("absent" in written)
        assertEquals(0, DnsGroupPlan(DnsDraft.read(written), 1).missing)
    }

    @Test fun upperBoundIsIdenticalToTheExpertAssemblerLimitAndUnknownModesAreRejected() {
        val rows = (0..64).map { DnsServerDraft(it, "udp", "test-$it", "192.0.2.1", "") }
        val plan = DnsGroupPlan(rows, null)
        val chosen = plan.commit((0..63).toList(), DnsGroupMode.PARALLEL, true, "", "")
        assertTrue(DnsDraft.validAll(chosen))
        assertTrue(runCatching { plan.commit((0..64).toList(), DnsGroupMode.STABLE, false, "", "") }.isFailure)
        for (bad in listOf(
            raw.replace("\"extra\"", "\"mode\":\"x\",\"extra\""),
            raw.replace("\"servers\":\"dns-1\"", "\"servers\":[\"dns-1\",\"dns-1\"]")
        )) {
            assertFalse(DnsDraft.validAll(DnsDraft.read(bad)))
            assertTrue(DnsDependency.dangling(buildJsonObject { put("dns", Json.parseToJsonElement(bad)) }).isNotEmpty())
        }
    }
}
