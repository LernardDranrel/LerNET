package app.lernet.engine.policy

import app.lernet.config.transfer.TransferOutbound
import app.lernet.engine.compile.EngineDefaults
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyOutboundGraphTest : PolicyAssemblyFixture() {
    private fun graph(vararg entries: TransferOutbound) = PolicyOutboundGraph(
        profile("de").copy(outbounds = entries.toList(), selectedOutboundId = entries.first().id),
        "root", EngineDefaults(), linkedSetOf(),
    )

    private fun selector(tag: String, members: String) = TransferOutbound(
        tag, tag, "selector", """{"type":"selector","tag":"$tag","outbounds":[$members]}""",
    )

    @Test fun sharedDependenciesAreEmittedOnceBeforeConsumersAndRetainCapabilities() {
        val result = graph(
            selector("root", """"a","b""""),
            selector("a", """"tcp","local""""),
            selector("b", """"local","tcp""""),
            TransferOutbound("tcp", "tcp", "http", """{"type":"http","tag":"tcp","server":"example.invalid"}"""),
            TransferOutbound("local", "local", "direct", """{"type":"direct","tag":"local"}"""),
        )
        assertEquals(listOf("tcp", "local", "a", "b", "root").map(result.tags::getValue), result.outbounds.keys.toList())
        assertTrue(result.canDialDirect)
        assertTrue(result.tcpOnly)
    }

    @Test fun aProxyWithADirectUnderlayStillUsesTheProxy() {
        val result = graph(
            TransferOutbound("proxy", "proxy", "socks", """{"type":"socks","tag":"proxy","detour":"lan"}"""),
            TransferOutbound("lan", "lan", "direct", """{"type":"direct","tag":"lan"}"""),
        )
        assertFalse(result.canDialDirect)
        assertEquals(result.tags.getValue("lan"), result.outbounds.getValue("root").getValue("detour").jsonPrimitive.content)
    }

    @Test(expected = AssemblyProblem::class)
    fun anIncompleteDependencyIsACycleEvenWhenOtherBranchesAreComplete() {
        graph(
            selector("root", """"first","second""""),
            TransferOutbound("first", "first", "direct", """{"type":"direct","tag":"first"}"""),
            selector("second", """"first","root""""),
        )
    }
}
