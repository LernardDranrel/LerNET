package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.routing.CompiledRoute
import app.lernet.routing.CompiledRule
import app.lernet.routing.MatchKind
import app.lernet.routing.RouteAction
import app.lernet.routing.RuleMatch
import app.lernet.routing.Specificity
import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostCompileTest {
    private fun proxy(id: String) = NormalizedOutbound(
        id, "vpn", "socks",
        """{"type":"socks","server":"127.0.0.1","server_port":12001}"""
    )
    private val service = requireNotNull(BoostService.draft("video", "Видео", "VIDEO.example. cdn.video.example", ""))
    private val settings = FolderBoost(enabled = true, services = listOf(service))
    private val request = BoostRequest(
        "media", settings, mapOf("work" to "DE", "reserve" to "NL"), "work",
        listOf(BoostMember("work", proxy("work")), BoostMember("reserve", proxy("reserve")))
    )

    @Test
    fun membershipIncludesACassetteWithoutAnOutboundButOnlyIndependentExitsCanCarryTraffic() {
        val ids = setOf("work", "reserve", "external", "absent")
        val external = BoostMember("external", NormalizedOutbound("local", "on-device", "direct", """{"type":"direct"}"""))
        val assembled = ConfigAssembler.assemble(
            proxy("work"), CompiledRoute(emptyList(), RouteAction.PROXY, emptyList()), RunMode.PROXY, "warn",
            options = AssemblyOptions(boost = request.copy(members = request.members + external, folderMemberIds = ids)),
        )
        val plan = requireNotNull(assembled.boost)
        assertEquals(listOf("work", "reserve"), plan.candidates.map { it.profileId })
        assertEquals(ids, plan.memberIds)
        assertFalse(assembled.json.contains("on-device"))
        assertFalse(assembled.json.contains("absent"))
        assertTrue(assembled.boostNote.orEmpty().contains("неподходящих выходов 2"))
    }

    @Test fun optInRoundTripsAndTransferKeepsSettingsWithoutConsent() {
        val original = FolderConnection(boost = settings)
        assertEquals(original, FolderConnection.decode(original.encode()))
        assertEquals(FolderBoost(), FolderConnection.decode("{} ").boost)
        assertEquals(settings.copy(enabled = false), original.withoutBoostConsent().boost)
        assertEquals(listOf("video.example", "cdn.video.example"), service.domains)
        assertNull(BoostService.draft("x", "x", "video.example", "https://different.example/"))
        assertNull(BoostService.draft("x", "x", "video.example", "https://user:pass@video.example/"))
        assertNotNull(settings.copy(services = listOf(service, service.copy(id = "other"))).validationError())
    }

    @Test fun explicitDirectBlockAndNamedChannelStillPrecedeBoostDefault() {
        fun rule(id: String, domain: String, action: RouteAction, pipe: String = "") = CompiledRule(
            id,
            Specificity(MatchKind.EXACT_DOMAIN, 0, 0), RuleMatch(domains = listOf(domain)), action, pipe
        )
        val route = CompiledRoute(
            listOf(
                rule("direct", "direct.video.example", RouteAction.DIRECT),
                rule("blocked", "block.video.example", RouteAction.BLOCK),
                rule("pipe", "pipe.video.example", RouteAction.PROXY, "Special"),
                rule("ordinary", "cdn.video.example", RouteAction.PROXY)
            ),
            RouteAction.PROXY, emptyList()
        )
        val compiled = ConfigAssembler.assemble(
            proxy("work"),
            route,
            RunMode.PROXY,
            "warn",
            options = AssemblyOptions(boost = request),
        )
        assertTrue(compiled.errors.toString(), compiled.isValid)
        val plan = requireNotNull(compiled.boost)
        val json = Json.parseToJsonElement(compiled.json).jsonObject
        val rules = json.getValue("route").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
        val serviceTag = plan.routes.single().selector
        val firstBoost = rules.indexOfFirst { it["outbound"]?.jsonPrimitive?.content == serviceTag }
        val protected = rules.filter { it["domain"] != null }.take(3)
        assertEquals(3, protected.size)
        assertTrue(protected.all { rules.indexOf(it) < firstBoost })
        assertEquals("direct", protected[0]["outbound"]!!.jsonPrimitive.content)
        assertEquals("reject", protected[1]["action"]!!.jsonPrimitive.content)
        assertNotEquals(serviceTag, protected[2]["outbound"]!!.jsonPrimitive.content)
        val selectors = json.getValue("outbounds").jsonArray.map { it.jsonObject }.associateBy { it["tag"]?.jsonPrimitive?.content }
        assertEquals("false", selectors.getValue(serviceTag)["interrupt_exist_connections"]!!.jsonPrimitive.content)
        assertEquals("block", selectors.getValue(plan.blockedTag)["type"]!!.jsonPrimitive.content)
        assertEquals("vpn", json.getValue("route").jsonObject["final"]!!.jsonPrimitive.content)
    }

    @Test fun aDisabledFolderProducesExactlyTheOrdinaryConfiguration() {
        val route = CompiledRoute(emptyList(), RouteAction.PROXY, emptyList())
        val plain = ConfigAssembler.assemble(proxy("work"), route, RunMode.FULL_VPN, "warn")
        val disabled = ConfigAssembler.assemble(
            proxy("work"), route, RunMode.FULL_VPN, "warn",
            options = AssemblyOptions(boost = request.copy(settings = settings.copy(enabled = false))),
        )
        assertEquals(plain.json, disabled.json)
        assertNull(disabled.boost)
    }

    @Test fun emptyAutoFolderCompilesAndRecoversFromUnavailableOptionalStorage() {
        val autoSettings = FolderBoost(enabled = true)
        assertNull(autoSettings.validationError())
        assertTrue(autoSettings.discoversDomains)
        val legacy = Json.decodeFromString<FolderBoost>(
            """{"enabled":true,"services":[{"id":"video","name":"Видео",
            "domains":["video.example"],"probeUrl":"https://video.example/"}]}"""
        )
        assertFalse(legacy.discoversDomains)
        val combined = legacy.copy(discoverOtherDomains = true)
        assertEquals(combined, FolderConnection.decode(FolderConnection(boost = combined).encode()).boost)

        val root = Files.createTempDirectory("lernet-auto-compile")
        val clear = CompiledRule(
            "direct", Specificity(MatchKind.EXACT_DOMAIN, 0, 0),
            RuleMatch(domains = listOf("private.example")), RouteAction.DIRECT, ""
        )
        val route = CompiledRoute(listOf(clear), RouteAction.PROXY, emptyList())
        val compiled = ConfigAssembler.assemble(
            proxy("work"), route, RunMode.PROXY, "warn",
            options = AssemblyOptions(
                boost = request.copy(settings = autoSettings, automaticRuleDirectory = root.toString()),
            ),
        )
        assertTrue(compiled.errors.toString(), compiled.isValid)
        val plan = requireNotNull(compiled.boost)
        assertTrue(plan.routes.isEmpty())
        val exit = requireNotNull(plan.automatic).exits.single()
        val config = Json.parseToJsonElement(compiled.json).jsonObject
        val routing = config.getValue("route").jsonObject
        val rules = routing.getValue("rules").jsonArray.map { it.jsonObject }
        val direct = rules.indexOfFirst {
            it["domain"]?.jsonArray?.any { value -> value.jsonPrimitive.content == "private.example" } == true
        }
        val automatic = rules.indexOfFirst { it["outbound"]?.jsonPrimitive?.content == exit.outboundTag }
        assertTrue(direct >= 0 && automatic > direct)
        assertEquals("tcp", rules[automatic]["network"]?.jsonPrimitive?.content)
        assertEquals("443", rules[automatic]["port"]?.jsonPrimitive?.content)
        assertEquals("local", routing.getValue("rule_set").jsonArray.single().jsonObject["type"]?.jsonPrimitive?.content)

        assertTrue(plan.prepareAutomaticRoutes())
        assertEquals("""{"version":3,"rules":[]}""", Files.readString(Paths.get(exit.file)))
        assertEquals(compiled.json, prepareRestoredBoost(compiled.json, plan, null).json)
        Files.delete(Paths.get(exit.file))
        Files.createDirectory(Paths.get(exit.file))
        Files.writeString(Paths.get(exit.file).resolve("block-replacement"), "fixture")
        val restored = prepareRestoredBoost(compiled.json, plan, null)
        assertNull(restored.plan)
        assertEquals(request.folderId, restored.pause?.folderId)
        val ordinary = Json.parseToJsonElement(restored.json).jsonObject.getValue("route").jsonObject
        assertEquals(rules.filterIndexed { index, _ -> index != automatic }, ordinary.getValue("rules").jsonArray)
        assertTrue(ordinary.getValue("rule_set").jsonArray.isEmpty())
        assertEquals(routing.getValue("final"), ordinary.getValue("final"))
    }

    @Test fun nativeRejectionFallsBackToTheOriginalRouteWithoutDroppingTheFolder() {
        val route = CompiledRoute(emptyList(), RouteAction.PROXY, emptyList())
        val listener = LocalProxyAccess(20_801, "test", "loopback-only")
        fun compile(boost: BoostRequest?) = ConfigAssembler.assemble(
            proxy("work"), route, RunMode.FULL_VPN, "warn",
            options = AssemblyOptions(appProxy = listener, boost = boost),
        )
        val enabled = compile(request)
        val result = enabled.checkOptionalBoost({ checked ->
            assertEquals(enabled.json, checked)
            false
        }) { compile(null) }
        assertEquals(compile(null).json, result.json)
        assertNull(result.boost)
        assertEquals(request.folderId, result.boostPause?.folderId)
        assertTrue(result.boostPause?.reason.orEmpty().contains("основной конфиг"))
        assertSame(enabled, enabled.checkOptionalBoost({ true }) { error("The accepted plan needs no rebuild") })
    }
}
