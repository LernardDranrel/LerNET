package app.lernet.routing.policy

import app.lernet.routing.FieldError
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.RouteTestSeries.Difference
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class RouteTestSeriesTest {
    private val facts = PolicySimulationInput(connectionObserved = false)
    private fun draft(text: String) = RouteTestSeries.parse(text, facts)
    private fun rule(id: String, target: PolicyTarget, port: Int? = null) =
        ProgramRule(
            buildJsonObject { port?.let { put("port", it) } }, PolicyExit(target),
            listOf(id), listOf(PolicyScope.Device), false
        )

    @Test fun literalsIdnAndBlankLinesHaveUnambiguousAddresses() {
        val batch = draft("\nПример.рф:443\r\n 10.1.1.2:1  \n[2001:db8::1]:65535\n2001:db8::1\nExample.ORG.\n")
        assertThat(batch.error).isNull()
        val inputs = batch.rows.map { it.input }
        assertThat(inputs.map { it.destinationPort }).containsExactly(443, 1, 65535, null, null).inOrder()
        assertThat(inputs.first().domain).isEqualTo("xn--e1afmkfd.xn--p1ai")
        assertThat(inputs[1].destinationIp).isEqualTo("10.1.1.2")
        assertThat(inputs[2].destinationIp).isEqualTo(inputs[3].destinationIp)
        assertThat(inputs.last().domain).isEqualTo("example.org")
        assertThat(draft(" ").rows.single().input).isEqualTo(facts)
    }

    @Test fun noSilentTruncationOrPartialChecks() {
        for (invalid in listOf(
            "https://example.test/a", "user@example.test", "ok.test:0", "[::1]:",
            "[::1]x", "[::1", "1.2.3.256", "value:65536", "bad:abc", "[]", "host:+1", "[example.test]"
        )) {
            val result = draft("ok.test\n\n" + invalid)
            assertThat(result.error).startsWith("Строка 3")
            assertThat(result.rows).isEmpty()
        }
        assertThat(draft("test\n".repeat(32)).rows).hasSize(32)
        assertThat(draft("test\n".repeat(33)).error).isNotNull()
        assertThat(draft("a".repeat(9_001)).error).isNotNull()
    }

    @Test fun comparisonFollowsFactsInsteadOfRowOrderAndKeepsUnknownDistinct() {
        val direct = rule("rest", PolicyTarget.Direct)
        val before = PolicyProgram(1, listOf(rule("special", PolicyTarget.Block, 443), direct))
        val after = PolicyProgram(
            2,
            listOf(
                rule("other", PolicyTarget.Block, 443),
                rule("override", PolicyTarget.CurrentExit, 80), direct
            )
        )
        val previous = RouteTestSeries.run(before, draft("a.test:80\nb.test:443\nc.test:20\nd.test"), emptyMap())
        val index = previous.associate { it.destination.input to it.preview }
        val replay = RouteTestSeries.run(after, draft("b.test:443\nc.test:20\na.test:80\na.test:81\nd.test"), index)
        assertThat(replay.map { it.difference }).containsExactly(
            Difference.PATH, Difference.SAME,
            Difference.EXIT, Difference.FIRST, Difference.SAME
        ).inOrder()
        assertThat(replay.last().preview.confidence).isEqualTo(PolicyPreviewConfidence.INCOMPLETE)
        assertThat(replay.last().preview.target).isNull()
        val more = RouteTestSeries.parse("a.test:80", facts.copy(geoCountry = "GB"))
        assertThat(RouteTestSeries.run(after, more, index).single().difference).isEqualTo(Difference.FIRST)
        assertThat(RouteTestSeries.run(PolicyProgram(3, listOf(direct)), draft("d.test"), index).single().difference)
            .isEqualTo(Difference.EVIDENCE)
    }

    @Test fun pairedDomainAndDestinationUseOnlyTheSuppliedIpAndExplicitPortsWin() {
        val common = facts.copy(destinationPort = 443, network = "tcp")
        val rows = RouteTestSeries.parse("пример.рф:8080 = 2001:db8::5\nplain.test=192.0.2.2\nother.test", common).rows
        assertThat(rows).hasSize(3)
        assertThat(rows.first().input.destinationPort).isEqualTo(8080)
        assertThat(rows.first().input.domain).isEqualTo("xn--e1afmkfd.xn--p1ai")
        assertThat(rows.first().input.destinationIp).isEqualTo(PolicyDestinationAddress.normalize("2001:db8::5"))
        assertThat(rows[1].input).isEqualTo(common.copy(domain = "plain.test", destinationIp = "192.0.2.2"))
        assertThat(rows.last().input.destinationIp).isNull()
        for (invalid in listOf("x = ", "a=host.example", "1.1.1.1=192.0.2.1", "x:53 = 1.2.3.4:53", "x=1.2.3.4=1.2.3.4")) {
            assertThat(draft(invalid).error).startsWith("Строка 1")
        }
    }

    @Test fun ordinaryVpnRulesCanWinBeforeTheBoardButNeverReplaceItsTrace() {
        val program = PolicyProgram(1, listOf(rule("tail", PolicyTarget.Block)))
        val android = VpnEntryRules(RoutePlatform.ANDROID, listOf(" com.mail ", "com.mail"))
        val windows = VpnEntryRules(RoutePlatform.WINDOWS, listOf("Mail.exe", "!Mail.exe", "C:\\Never\\Run.exe"))
        val addresses = "site.example:443\n10.1.2.3:53\nrouter.example=192.168.10.1\n[fd00::7]:443\n127.0.0.1"
        fun results(input: PolicySimulationInput, entry: VpnEntryRules?) =
            RouteTestSeries.run(program, RouteTestSeries.parse(addresses, input), emptyMap(), entry)
        val phone = facts.copy(packageName = "com.mail")
        val pc = facts.withWindowsProcess("C:\\Program Files\\Mail.exe")
        val excluded = results(phone, android)
        assertThat(excluded.all { it.preview.beforeBoard == VpnEntryDecision.EXCLUDED_PACKAGE }).isTrue()
        assertThat(excluded.all { it.preview.nodeIds == listOf("tail") && it.preview.target?.target == PolicyTarget.Block }).isTrue()
        assertThat(results(phone, null).all { it.preview.beforeBoard == null }).isTrue()
        assertThat(results(pc, windows).map { it.preview.beforeBoard }).containsExactly(
            VpnEntryDecision.DIRECT_PROGRAM, VpnEntryDecision.DNS, VpnEntryDecision.LOCAL_ADDRESS,
            VpnEntryDecision.LOCAL_ADDRESS, VpnEntryDecision.LOCAL_ADDRESS,
        ).inOrder()
        assertThat(results(pc.copy(protocol = "dns"), windows).first().preview.beforeBoard).isEqualTo(VpnEntryDecision.DNS)
        for (name in listOf("MAIL.EXE", " Mail.exe", "Run.exe", "C:\\Other\\Run.exe", null)) {
            assertThat(results(facts.withWindowsProcess(name), windows).first().preview.beforeBoard).isNull()
        }
        assertThat(results(facts.withWindowsProcess("!Mail.exe"), windows).first().preview.beforeBoard)
            .isEqualTo(VpnEntryDecision.DIRECT_PROGRAM)
        assertThat(results(facts.copy(packageName = "com.MAIL"), android).first().preview.beforeBoard).isNull()
        val previous = excluded.associate { it.destination.input to it.preview }
        val replay = RouteTestSeries.run(
            program, RouteTestSeries.parse(addresses, phone), previous,
            VpnEntryRules(RoutePlatform.ANDROID, emptyList())
        )
        assertThat(replay.all { it.changed && it.difference == Difference.PRIORITY }).isTrue()
        assertThat(replay.first().preview.beforeBoard).isNull()
        assertThat(replay[1].preview.beforeBoard).isEqualTo(VpnEntryDecision.DNS)
        val invalid = PolicyProgram(2, emptyList(), listOf(FieldError(null, "tree", "bad board")))
        val skipped = RouteTestSeries.run(invalid, draft("10.0.0.1:53"), emptyMap(), windows).single().preview
        assertThat(skipped.beforeBoard).isNull()
        assertThat(skipped.confidence).isEqualTo(PolicyPreviewConfidence.INVALID)
    }

    @Test fun traceIsBoundedButDoesNotLoseALateMissingFactOrPretendTheDefaultWon() {
        val rules = (0 until 127).map { rule("port-$it", PolicyTarget.Direct, 1000 + it) }
        val process = ProgramRule(
            buildJsonObject { put("process_name", "secret-process-name") }, PolicyExit(PolicyTarget.Block),
            listOf("extra"), listOf(PolicyScope.Device), true
        )
        val program = PolicyProgram(
            1, rules + process + rule("default", PolicyTarget.Direct) + rule("after", PolicyTarget.Block),
            inactiveNodeIds = setOf("windows-only")
        )
        val result = PolicyFlowMatcher.preview(program, facts)
        assertThat(result.target).isNull()
        assertThat(result.missingFacts).containsExactly("Порт назначения", "Имя процесса")
        val trace = requireNotNull(result.trace)
        assertThat(trace.checked).isEqualTo(129)
        assertThat(trace.total).isEqualTo(130)
        assertThat(trace.inactive).containsExactly("windows-only")
        assertThat(trace.rules.size).isAtMost(48)
        assertThat(trace.omitted).isEqualTo(trace.checked - trace.rules.size)
        assertThat(trace.rules.last().nodeIds).containsExactly("default")
        assertThat(trace.toString()).doesNotContain("secret-process-name")
        val known = PolicyFlowMatcher.preview(program, facts.copy(destinationPort = 1101, processName = "other"))
        val steps = requireNotNull(known.trace).rules
        assertThat(steps.last().ruleIndex).isEqualTo(101)
        assertThat(steps.first().fields.single().result).isEqualTo(PolicyMatchResult.NO_MATCH)
        assertThat(steps.last().fields.single().result).isEqualTo(PolicyMatchResult.MATCH)
    }
}
