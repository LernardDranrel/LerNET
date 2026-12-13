package app.lernet.routing.policy

import app.lernet.routing.policy.RouteTestSeries.Difference
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class RouteTestSeriesTest {
    private val facts = PolicySimulationInput(connectionObserved = false)
    private fun draft(text: String) = RouteTestSeries.parse(text, facts)
    private fun rule(id: String, target: PolicyTarget, port: Int? = null) =
        ProgramRule(buildJsonObject { port?.let { put("port", it) } }, PolicyExit(target),
            listOf(id), listOf(PolicyScope.Device), false)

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
        for (invalid in listOf("https://example.test/a", "user@example.test", "ok.test:0", "[::1]:",
            "[::1]x", "[::1", "1.2.3.256", "value:65536", "bad:abc", "[]", "host:+1", "[example.test]")) {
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
        val after = PolicyProgram(2, listOf(rule("other", PolicyTarget.Block, 443),
            rule("override", PolicyTarget.CurrentExit, 80), direct))
        val previous = RouteTestSeries.run(before, draft("a.test:80\nb.test:443\nc.test:20\nd.test"), emptyMap())
        val index = previous.associate { it.destination.input to it.preview }
        val replay = RouteTestSeries.run(after, draft("b.test:443\nc.test:20\na.test:80\na.test:81\nd.test"), index)
        assertThat(replay.map { it.difference }).containsExactly(Difference.PATH, Difference.SAME,
            Difference.EXIT, Difference.FIRST, Difference.SAME).inOrder()
        assertThat(replay.last().preview.confidence).isEqualTo(PolicyPreviewConfidence.INCOMPLETE)
        assertThat(replay.last().preview.target).isNull()
        val more = RouteTestSeries.parse("a.test:80", facts.copy(geoCountry = "GB"))
        assertThat(RouteTestSeries.run(after, more, index).single().difference).isEqualTo(Difference.FIRST)
        assertThat(RouteTestSeries.run(PolicyProgram(3, listOf(direct)), draft("d.test"), index).single().difference)
            .isEqualTo(Difference.EVIDENCE)
    }
}
