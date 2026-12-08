package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.routing.CompiledRoute
import app.lernet.routing.CompiledRule
import app.lernet.routing.MatchKind
import app.lernet.routing.RouteAction
import app.lernet.routing.RuleMatch
import app.lernet.routing.Specificity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class BoostCompileTest {
    private fun proxy(id: String) = NormalizedOutbound(id, "vpn", "socks",
        """{"type":"socks","server":"127.0.0.1","server_port":12001}""")
    private val service = requireNotNull(BoostService.draft("video", "Видео", "VIDEO.example. cdn.video.example", ""))
    private val settings = FolderBoost(enabled = true, services = listOf(service))
    private val request = BoostRequest("media", settings, mapOf("work" to "DE", "reserve" to "NL"), "work",
        listOf(BoostMember("work", proxy("work")), BoostMember("reserve", proxy("reserve"))))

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
        fun rule(id: String, domain: String, action: RouteAction, pipe: String = "") = CompiledRule(id,
            Specificity(MatchKind.EXACT_DOMAIN, 0, 0), RuleMatch(domains = listOf(domain)), action, pipe)
        val route = CompiledRoute(listOf(rule("direct", "direct.video.example", RouteAction.DIRECT),
            rule("blocked", "block.video.example", RouteAction.BLOCK),
            rule("pipe", "pipe.video.example", RouteAction.PROXY, "Special"),
            rule("ordinary", "cdn.video.example", RouteAction.PROXY)), RouteAction.PROXY, emptyList())
        val compiled = ConfigAssembler.assemble(proxy("work"), route, RunMode.PROXY, "warn", boost = request)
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
        val disabled = ConfigAssembler.assemble(proxy("work"), route, RunMode.FULL_VPN, "warn",
            boost = request.copy(settings = settings.copy(enabled = false)))
        assertEquals(plain.json, disabled.json)
        assertNull(disabled.boost)
    }

    @Test fun nativeRejectionFallsBackToTheOriginalRouteWithoutDroppingTheFolder() {
        val route = CompiledRoute(emptyList(), RouteAction.PROXY, emptyList())
        val listener = LocalProxyAccess(20_801, "test", "loopback-only")
        fun compile(boost: BoostRequest?) = ConfigAssembler.assemble(proxy("work"), route, RunMode.FULL_VPN, "warn",
            appProxy = listener, boost = boost)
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
