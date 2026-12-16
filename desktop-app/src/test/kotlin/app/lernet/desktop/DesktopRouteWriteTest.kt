package app.lernet.desktop

import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DesktopRouteWriteTest {
    private val owner = "grp_lab"
    private val rule = StoredRule("fallback", owner, sortIndex = 0)
    private val rules = listOf(rule)
    private val source = StoredState(groups = listOf(StoredGroup("lab", "Lab")), rules = rules)
    private val draft = DesktopRouteDraft(rules, rules, emptyMap(), emptyMap())
    private val key = PolicyCanvasKeys.node(rule.id)
    private val moved = mapOf(key to PolicyCanvasPoint(100f, 60f))

    @Test fun addingASocketDoesNotRollBackANodeMovedInAnotherWindow() {
        val edited = VpnRuleLayout.keepingSocket(draft, "Archive")
        val fresh = VpnRuleLayout.write(source, owner, moved)
        val pending = DesktopRouteWrite(owner, edited)
        assertThat(pending.validate(fresh)).isNull()
        val written = pending.applyTo(fresh)
        assertThat(VpnRuleLayout.read(written, owner)).isEqualTo(moved)
        assertThat(VpnRuleLayout.extras(written, owner)).isEqualTo(edited.extras)
    }

    @Test fun twoMovesOfTheSameBoardRequireANewReview() {
        val fresh = VpnRuleLayout.write(source, owner, moved)
        val pending = DesktopRouteWrite(owner, draft.copy(layout = mapOf(key to PolicyCanvasPoint(40f, 130f))))
        assertThat(pending.validate(fresh)).contains("другом окне")
    }

    @Test fun movingOneRulePreservesANewIdleSocket() {
        val extras = VpnRuleLayout.keepingSocket(draft, "Archive").extras
        val fresh = VpnRuleLayout.write(source, owner, emptyMap(), extras)
        val pending = DesktopRouteWrite(owner, draft.copy(layout = moved))
        assertThat(pending.validate(fresh)).isNull()
        val written = pending.applyTo(fresh)
        assertThat(VpnRuleLayout.extras(written, owner)).isEqualTo(extras)
        assertThat(VpnRuleLayout.read(written, owner)).isEqualTo(moved)
    }
}
