package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.engine.RunMode
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RouteAction
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostEligibilityTest {
    private val service = requireNotNull(BoostService.draft("video", "Видео", "media.example", ""))
    private val settings = FolderBoost(enabled = true, services = listOf(service))

    private fun proxy(id: String, port: Int = 443, extra: String = "") = NormalizedOutbound(
        id, "private-tag", "socks",
        """{"type":"socks","tag":"private-tag","server":"private.example","server_port":$port$extra}""",
    )

    private fun slots(rows: Map<String, NormalizedOutbound?>): SavedBoostExits =
        SavedBoostExits.from(rows.toList(), { it.first }, { it.second })

    @Test
    fun onlyOutboundsAcceptedByTheAssemblerAreShownAsSuitable() = runTest {
        val members = linkedMapOf(
            "work" to proxy("work"),
            "spare" to proxy("spare", 7218),
            "empty" to null,
            "direct" to NormalizedOutbound("direct", "private-direct", "direct", """{"type":"direct"}"""),
            "corrupt" to proxy("corrupt").copy(singBoxJson = "{"),
            "mismatch" to proxy("mismatch").copy(type = "trojan"),
            "port" to proxy("invalid", 67_000),
            "chain" to proxy("chain", extra = ",\"detour\":\"sensitive\""),
            "bound" to proxy("bound", extra = ",\"${ExternalExitProfiles.INTERFACE_FIELD}\":\"sensitive\""),
        )
        val library = slots(members)
        val info = library.inventory(members.keys, null)
        assertEquals(
            listOf(
                BoostEligibility.READY, BoostEligibility.READY, BoostEligibility.NO_SELECTION,
                BoostEligibility.TYPE, BoostEligibility.DAMAGED, BoostEligibility.DAMAGED,
                BoostEligibility.ADDRESS, BoostEligibility.DETOUR, BoostEligibility.INTERFACE,
            ),
            info.entries.values.toList(),
        )
        val request = BoostRequest(
            "folder", settings, emptyMap(), "work",
            members.mapNotNull { (id, exit) -> exit?.let { BoostMember(id, it) } },
            folderMemberIds = members.keys,
        )
        val assembled = ConfigAssembler.assemble(
            requireNotNull(members["work"]), CompiledRoute(emptyList(), RouteAction.PROXY, emptyList()), RunMode.FULL_VPN, "warn",
            options = AssemblyOptions(boost = request),
        )
        assertTrue(assembled.errors.toString(), assembled.isValid)
        val plan = requireNotNull(assembled.boost)
        assertEquals(members.keys, plan.memberIds)
        assertEquals(info.entries.filterValues { it == BoostEligibility.READY }.keys, plan.candidates.map { it.profileId }.toSet())
        assertEquals(2, info.eligible)
        assertEquals(9, info.total)
        assertFalse(assembled.json.contains("sensitive"))
        assertFalse(info.toString().contains("private"))
        assertFalse(BoostExitOptions.inspect(members["work"]).toString().contains("private"))
    }

    @Test
    fun addingAReserveAndReplacingTheRunningExitHaveDifferentConsequences() = runTest {
        val active = mapOf("a" to proxy("one"), "b" to proxy("backup", 444), "c" to null)
        val current = slots(active)
        val hashes = current.fingerprints(setOf("a", "b")).mapValues { requireNotNull(it.value) }
        val installed = BoostInstallation(
            listOf(service), false, true, emptyMap(), memberIds = active.keys, fingerprints = hashes, primaryId = "a",
        )
        val before = current.inventory(active.keys, installed)
        assertTrue(before.additional.isEmpty())
        assertTrue(before.changed.isEmpty())
        assertTrue(before.sameSelection(slots(active + ("unrelated" to proxy("x"))).inventory(active.keys, installed)))
        val extra = active + ("c" to proxy("new", 8833))
        val now = slots(extra).inventory(active.keys, installed)
        assertEquals(setOf("c"), now.additional)
        assertFalse(now.primaryChanged)
        assertFalse(before.sameSelection(now))
        val changed = slots(extra + ("a" to proxy("one", 9443))).inventory(active.keys, installed)
        assertEquals(setOf("a"), changed.changed)
        assertTrue(changed.primaryChanged)
        assertFalse(changed.sameSelection(now))
        val absent = slots(active - "a").inventory(active.keys, installed)
        assertEquals(BoostEligibility.NO_SELECTION, absent.entries["a"])
        assertTrue(absent.primaryChanged)
        assertNull(current.fingerprints(setOf("unavailable"))["unavailable"])
    }

    @Test
    fun unrelatedProfilesAreNeverParsedToExplainAFolder() = runTest {
        val inspected = mutableListOf<Int>()
        val library = SavedBoostExits.from((1..100).toList(), Int::toString) {
            inspected += it
            proxy(it.toString())
        }
        val ids = setOf("4", "13", "88", "not present")
        val info = library.inventory(ids, null)
        assertEquals(listOf(4, 13, 88), inspected)
        assertEquals(3, info.eligible)
        assertEquals(BoostEligibility.NO_SELECTION, info.entries["not present"])
    }
}
