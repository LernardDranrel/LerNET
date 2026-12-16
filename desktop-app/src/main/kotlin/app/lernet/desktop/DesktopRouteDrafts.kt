package app.lernet.desktop

import app.lernet.routing.RouteHistory
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteSteps
import app.lernet.routing.policy.PolicyCanvasPoint

internal data class DesktopRouteDraft(
    val baseline: List<StoredRule>,
    val rules: List<StoredRule>,
    val baselineLayout: Map<String, PolicyCanvasPoint>,
    val layout: Map<String, PolicyCanvasPoint>,
    val baselineExtras: Map<String, PolicyCanvasPoint> = emptyMap(),
    val extras: Map<String, PolicyCanvasPoint> = baselineExtras,
    val baselineGroup: String? = null,
) {
    val dirty get() = rules != baseline || layout != baselineLayout || extras != baselineExtras
}

internal class DesktopRouteDrafts(private val shelf: DesktopShelf) {
    private val routeDrafts = mutableMapOf<String, DesktopRouteDraft>()

    // Eviction releases only previous versions. The current draft of every owner remains available.
    private val routeHistories = object : LinkedHashMap<String, RouteHistory<DesktopRouteDraft>>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RouteHistory<DesktopRouteDraft>>) = size > 8
    }

    private fun publishedDraft(ownerId: String): DesktopRouteDraft {
        val saved = shelf.state.value.saved
        val rules = saved.rules.filter { it.profileId == ownerId }
        val layout = VpnRuleLayout.read(saved, ownerId)
        return DesktopRouteDraft(
            rules, rules, layout, layout, VpnRuleLayout.extras(saved, ownerId),
            baselineGroup = saved.profiles.firstOrNull { it.id == ownerId }?.groupId
        )
    }

    private fun DesktopRouteDraft.sameOrigin(other: DesktopRouteDraft) = baselineGroup == other.baselineGroup &&
        baseline == other.baseline &&
        baselineLayout == other.baselineLayout &&
        baselineExtras == other.baselineExtras

    fun get(ownerId: String): DesktopRouteDraft = synchronized(routeDrafts) {
        routeDrafts[ownerId] ?: publishedDraft(ownerId)
    }

    private fun storeDraft(ownerId: String, draft: DesktopRouteDraft) {
        if (draft.dirty) routeDrafts[ownerId] = draft else routeDrafts.remove(ownerId)
    }

    fun keep(ownerId: String, draft: DesktopRouteDraft) {
        synchronized(routeDrafts) {
            val current = get(ownerId)
            if (current.sameOrigin(draft)) {
                routeHistories.getOrPut(ownerId) { RouteHistory() }.record(current, draft)
            } else {
                routeHistories.remove(ownerId)
            }
            storeDraft(ownerId, draft)
        }
    }

    internal fun steps(ownerId: String, shown: DesktopRouteDraft) = synchronized(routeDrafts) {
        val versions = routeHistories[ownerId]
        if (versions == null || shown != get(ownerId) || !shown.sameOrigin(publishedDraft(ownerId))) {
            RouteSteps()
        } else {
            versions.steps(shown)
        }
    }

    internal fun step(ownerId: String, shown: DesktopRouteDraft, step: RouteStep): DesktopRouteDraft? = synchronized(routeDrafts) {
        if (shown != get(ownerId) || !shown.sameOrigin(publishedDraft(ownerId))) return@synchronized null
        routeHistories[ownerId]?.move(shown, step)?.also { storeDraft(ownerId, it) }
    }

    fun clear(ownerId: String) {
        synchronized(routeDrafts) {
            routeDrafts.remove(ownerId)
            routeHistories.remove(ownerId)
        }
    }

    fun commit(ownerId: String, edit: DesktopRouteDraft): Boolean = synchronized(shelf) {
        val saved = shelf.state.value.saved
        val write = DesktopRouteWrite(ownerId, edit)
        val problem = write.validate(saved)
        if (problem != null) {
            shelf.showMessage(problem)
            false
        } else {
            shelf.change(write::applyTo).also { if (it) clear(ownerId) }
        }
    }
}
