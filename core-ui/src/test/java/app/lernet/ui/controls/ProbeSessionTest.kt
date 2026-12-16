package app.lernet.ui.controls

import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeSessionTest {
    private val tree = PolicyTree(PolicyScope.Device)
    private val source = PcbProbeSource(emptyList(), RoutePlatform.ANDROID, catalog = PcbProbeCatalog(tree))
    private val memory = PcbProbeMemory()
    private val session = ProbeSession(memory)

    private fun request(): ProbeProgress.Request {
        session.form = session.form.copy(destination = "example.org:443")
        session.request(session.form.parse(source.platform), source.revision)
        return session.progress as ProbeProgress.Request
    }

    private fun compile() = BoardPacketPreview.vpn(
        listOf(RuleNode("tail", null, true, 0, RuleMatch(), RouteAction.BLOCK)),
        PolicyScope.Device,
        RoutePlatform.ANDROID,
    )

    @Test fun obsoleteCompletionCannotReplaceTheComparisonOrPublishASelection() = runBlocking {
        var current = source.revision
        val changed = PcbProbeCatalog(tree, inventory = PcbLibraryRevision()).revision
        val input = request()
        assertFalse(session.canEdit)
        session.run(input, source, {
            current = changed
            compile()
        }, { current }) { error("Stale selection") }
        assertSame(ProbeProgress.Changed, session.progress)
        assertTrue(memory.last.isEmpty())
        assertNull(memory.selected)
        assertEquals("example.org:443", session.form.destination)
    }

    @Test fun failureAllowsRetryAndOnlyTheSecondSuccessOffersAComparison() = runBlocking {
        session.run(request(), source, { error("Bad input") }, { source.revision }) { error("Invalid selection") }
        assertSame(ProbeProgress.Failed, session.progress)
        assertTrue(session.canEdit)
        var published = 0
        repeat(2) { session.run(request(), source, ::compile, { source.revision }) { published++ } }
        assertEquals(1, published)
        val report = session.progress as ProbeProgress.Report
        assertEquals(1, report.previous.size)
        assertFalse(report.rows.single().changed)
        session.reveal(report.rows.single(), report.revision, null) { published++ }
        assertSame(ProbeProgress.Changed, session.progress)
        assertEquals(1, published)
        session.clear()
        assertTrue(memory.last.isEmpty())
        assertEquals("", session.form.destination)
    }
}
