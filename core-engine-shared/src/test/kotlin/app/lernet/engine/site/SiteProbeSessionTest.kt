package app.lernet.engine.site

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.compile.SiteProbeAccounts
import app.lernet.routing.CompiledRoute
import app.lernet.routing.CompiledRule
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.MatchKind
import app.lernet.routing.RouteAction
import app.lernet.routing.RuleMatch
import app.lernet.routing.Specificity
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteProbeSessionTest {
    private val main = NormalizedOutbound("main", "proxy", "socks", """{"type":"socks","server":"192.0.2.9","server_port":443}""")
    private val spare = NormalizedOutbound("spare", "proxy", "socks", """{"type":"socks","server":"192.0.2.10","server_port":443}""")
    private val profile = SiteExit("main", "Основная")
    private val socket = LocalProxyAccess(18080, "ordinary-user", "ordinary-pass")
    private val context = SiteContext(1, BoostNetwork("wifi", "Тестовая сеть"), 1)
    private val boost = BoostRequest(
        "folder",
        FolderBoost(
            true,
            services = listOf(
                checkNotNull(
                    BoostService.draft("video", "Видео", "video.example", "")
                )
            )
        ),
        emptyMap(), "main",
        listOf(BoostMember("main", main), BoostMember("spare", spare))
    )

    @Test fun dedicatedReserveUsesSamePortButItsOwnCredentials() {
        val config = assembled(emptyList())
        val plan = checkNotNull(config.boost)
        val mainTag = config.proxyTag
        val reserveTag = plan.candidates[1].tag
        val credentials = SiteProbeAccounts.fromInstalled(config.json, setOf(mainTag, reserveTag))
        assertEquals(setOf(mainTag, reserveTag), credentials.keys)
        val reserve = credentials.getValue(reserveTag)
        assertEquals(socket.port, reserve.port)
        assertNotEquals(socket.username, reserve.username)
        assertNotEquals(socket.password, reserve.password)
        assertEquals(socket, LocalListeners.appProxy(config.json))
        assertNotEquals(socket, credentials.getValue(mainTag))
        assertTrue(SiteProbeAccounts.fromInstalled(config.json, emptySet()).isEmpty())
        assertEquals(
            setOf(mainTag),
            SiteProbeAccounts.fromInstalled(config.json.replace(reserveTag, "other-tag"), setOf(mainTag, reserveTag)).keys
        )
        assertEquals(SiteRoute.VPN, runtime(emptyList()).route(address("video.example")))
    }

    @Test fun currentConfigAndNetworkAreRequiredBeforeConsumingABudget() = runTest {
        var current = true
        var admitted = 0
        val config = assembled(emptyList())
        val source = checkNotNull(
            SiteProbeSession.installed(
                SiteProbeSession.InstalledVpn(
                    config.json,
                    RunMode.FULL_VPN,
                    config.proxyTag,
                    profile,
                    config.boost,
                    mapOf("spare" to "Резерв"),
                ),
                context,
                isStillCurrent = { current },
                takeBudget = {
                    admitted++
                    false
                },
            )
        )
        assertEquals(listOf("spare"), source.reserves.map { it.id })
        assertEquals(SiteProbeOutcome.DEFERRED, source.measure("spare", address("video.example")).outcome)
        assertEquals(1, admitted)
        current = false
        assertFalse(source.current("main"))
        assertEquals(SiteProbeOutcome.UNAVAILABLE, source.measure("spare", address("video.example")).outcome)
        assertEquals(1, admitted)
    }

    @Test fun directAndBlockAndUncertainProtectionTakePrecedenceOverBoost() = runTest {
        val rules = listOf(
            rule("direct", RuleMatch(domains = listOf("docs.video.example")), RouteAction.DIRECT),
            rule("blocked", RuleMatch(domains = listOf("private.video.example")), RouteAction.BLOCK)
        )
        val source = runtime(rules)
        assertEquals(SiteRoute.DIRECT, source.route(address("docs.video.example")))
        assertEquals(SiteRoute.BLOCK, source.route(address("private.video.example")))
        assertEquals(SiteRoute.VPN, source.route(address("video.example")))
        assertEquals(SiteProbeOutcome.UNAVAILABLE, source.measure("main", address("docs.video.example")).outcome)
        val ambiguous = runtime(listOf(rule("subnet", RuleMatch(ipCidrs = listOf("10.2.0.0/16")), RouteAction.BLOCK)))
        assertEquals(SiteRoute.UNKNOWN, ambiguous.route(address("video.example")))
        assertFalse(ambiguous.canMeasure(address("video.example")))
        assertEquals(SiteProbeOutcome.UNAVAILABLE, ambiguous.measure("main", address("video.example")).outcome)
    }

    @Test fun installedPolicyUsesKnownPhysicalNetworkAndKeepsMissingIdentityUncertain() {
        val office = ConnectionNetworkSelector("wifi", ssid = "CompanyOffice")
        val rule = rule("office", RuleMatch(), RouteAction.DIRECT).copy(
            body = JsonObject(
                mapOf(ConnectionNetworkSelector.FIELD to office.runtimeJson()),
            )
        )
        val site = address("video.example")
        assertEquals(SiteRoute.UNKNOWN, runtime(listOf(rule)).route(site))
        val company = context.copy(underlay = ConnectionNetworkFacts(transport = "wifi", ssid = "CompanyOffice"))
        val public = context.copy(underlay = ConnectionNetworkFacts(transport = "wifi", ssid = "Public"))
        assertEquals(SiteRoute.DIRECT, runtime(listOf(rule), company).route(site))
        assertTrue(runtime(listOf(rule), public).canMeasure(site))
    }

    @Test fun aRuleForAnotherProgramDoesNotStopTheLerNetRequest() {
        val matches = RuleMatch(processes = listOf("Browser.exe"))
        val rules = listOf(rule("browser", matches, RouteAction.DIRECT))
        val application = assembled(rules, platform = EnginePlatform.WINDOWS)
        fun source(process: String?) = checkNotNull(
            SiteProbeSession.installed(
                SiteProbeSession.InstalledVpn(
                    application.json,
                    RunMode.FULL_VPN,
                    application.proxyTag,
                    profile,
                    application.boost,
                    emptyMap(),
                ),
                context,
                isStillCurrent = { true },
                takeBudget = { false },
                processName = process,
            )
        )
        val address = address("video.example")
        assertEquals(SiteRoute.UNKNOWN, source(null).route(address))
        assertEquals(SiteRoute.DIRECT, source("Browser.exe").route(address))
        assertTrue(source("LerNET.exe").canMeasure(address))
    }

    @Test fun failedOptionalValidationDoesNotAlterTheOrdinaryConnection() {
        val proposal = proposal(emptyList())
        val kept = proposal.checkOptionalSite { false }
        assertEquals(proposal.json, kept.json)
        val source = checkNotNull(
            SiteProbeSession.installed(
                SiteProbeSession.InstalledVpn(
                    kept.json,
                    RunMode.FULL_VPN,
                    kept.proxyTag,
                    profile,
                    kept.boost,
                    mapOf("spare" to "Резерв"),
                ),
                context,
                isStillCurrent = { true },
                takeBudget = { false },
            )
        )
        assertEquals(emptyList<SiteExit>(), source.reserves)
        assertEquals(SiteRoute.VPN, source.route(address("video.example")))
        assertFalse(source.canMeasure(address("video.example")))
    }

    @Test fun anExpensiveDiagnosticGraphLeavesTheOrdinaryRouteIntact() {
        val rules = (0 until 2048).map { index ->
            rule(
                "host-$index", RuleMatch(domainSuffixes = listOf("node-$index.fixture.example")),
                if (index % 2 == 0) RouteAction.PROXY else RouteAction.BLOCK
            )
        }
        val compiled = proposal(rules)
        assertTrue(compiled.isValid)
        assertNull(compiled.guardedSiteJson)
        assertTrue(compiled.json.contains("node-2047.fixture.example"))
        assertEquals(compiled.json, compiled.checkOptionalSite { error("Optional check must be skipped") }.json)
    }

    @Test fun acceptsBothFeaturesInOneCheckAndKeepsBoostWhenOnlySiteCheckIsRefused() {
        val proposal = proposal(emptyList())
        val checked = mutableListOf<String>()
        val both = proposal.checkOptionalRoutes({ true }, { checked.add(it) }) { error("Boost should stay available") }
        assertEquals(listOf(proposal.guardedSiteJson), checked)
        assertEquals(proposal.guardedSiteJson, both.json)
        val onlyBoost = proposal.checkOptionalRoutes({ true }, { it == proposal.json }) { error("Boost should stay available") }
        assertEquals(proposal.json, onlyBoost.json)
        assertEquals(proposal.boost, onlyBoost.boost)
    }

    @Test fun siteConnectionsHaveASeparateIdentityFromOrdinaryTrafficAndBoost() {
        val tag = "lernet-site-probe-1"
        assertTrue(SiteProbeTraffic.isConnection("mixed/app-in", chain = listOf("proxy", tag)))
        assertTrue(SiteProbeTraffic.isConnection("app-in", outbound = tag))
        assertFalse(SiteProbeTraffic.isConnection("app-in", chain = listOf("proxy")))
        assertFalse(SiteProbeTraffic.isConnection("tun-in", outbound = tag))
        assertTrue(
            SiteProbeTraffic.isLogLine(
                "ERROR [1 10ms] connection: open connection to video.example:443 using outbound/selector[$tag]: " +
                    "TLS handshake: connection reset by peer"
            )
        )
        assertFalse(SiteProbeTraffic.isLogLine("ERROR outbound/vless[proxy]: TLS handshake: connection reset by peer"))
    }

    private fun rule(id: String, match: RuleMatch, action: RouteAction) =
        CompiledRule(id, Specificity(MatchKind.CATCH_ALL, 0, 0), match, action)

    private fun proposal(
        rules: List<CompiledRule>,
        platform: EnginePlatform = EnginePlatform.ANDROID
    ) =
        ConfigAssembler.assemble(
            main, CompiledRoute(rules, RouteAction.PROXY, emptyList()), RunMode.FULL_VPN, "warn",
            options = AssemblyOptions(
                appProxy = socket,
                boost = boost,
                platform = platform,
            ),
        )

    private fun assembled(
        rules: List<CompiledRule>,
        platform: EnginePlatform = EnginePlatform.ANDROID
    ) =
        proposal(rules, platform).checkOptionalSite { true }

    private fun runtime(rules: List<CompiledRule>, network: SiteContext = context): SiteProbeSession {
        val config = assembled(rules)
        assertTrue(config.errors.toString(), config.isValid)
        return checkNotNull(
            SiteProbeSession.installed(
                SiteProbeSession.InstalledVpn(
                    config.json,
                    RunMode.FULL_VPN,
                    config.proxyTag,
                    profile,
                    config.boost,
                    mapOf("spare" to "Резерв"),
                ),
                network,
                isStillCurrent = { true },
                takeBudget = { false },
            )
        )
    }

    private fun address(value: String) = checkNotNull(SiteAddress.parse(value))
}
