package app.lernet.desktop

import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform

/** Check only the sections this draft writes. Preserve concurrent edits to the other sections. */
internal class DesktopRouteWrite(private val owner: String, private val edit: DesktopRouteDraft) {
    private val moved = edit.layout != edit.baselineLayout
    private val extrasChanged = edit.extras != edit.baselineExtras
    private val ids = edit.rules.mapTo(hashSetOf()) { it.id }

    fun validate(saved: StoredState): String? {
        val member = saved.profiles.firstOrNull { it.id == owner }
        return when {
            member == null && saved.groups.none { "grp_" + it.id == owner } ->
                "Конфиг или папка удалены. Маршруты не сохранены."
            member?.groupId != edit.baselineGroup ->
                "Кассету переместили. Черновик остался в редакторе. Сохраните копию через перенос схемы."
            member != null && SubscriptionFolders.owned(member.subscriptionUrl) ->
                "Конфиг подписки доступен для чтения. Измените правила папки."
            stale(saved) -> "Маршруты изменились в другом окне. Черновик не сохранён."
            invalidIds(saved) -> "Черновик содержит некорректные правила."
            edit.rules != edit.baseline -> ruleError()
            else -> null
        }
    }

    private fun stale(saved: StoredState): Boolean {
        if (saved.rules.filter { it.profileId == owner } != edit.baseline) return true
        if (moved && VpnRuleLayout.read(saved, owner) != edit.baselineLayout) return true
        return extrasChanged && VpnRuleLayout.extras(saved, owner) != edit.baselineExtras
    }

    private fun invalidIds(saved: StoredState): Boolean {
        if (ids.size != edit.rules.size || ids.any { it.isBlank() }) return true
        return edit.rules.any { it.profileId != owner } || saved.rules.any { it.profileId != owner && it.id in ids }
    }

    private fun ruleError(): String? {
        val validation = runCatching {
            val nodes = DesktopRouteTree.executableRules(edit.rules, "else-$owner")
            RouteCompiler.compile(nodes, RoutePlatform.WINDOWS)
        }.getOrNull()
        if (validation?.isValid == true) return null
        return validation?.errors?.firstOrNull()?.message ?: "Проверьте условия и вложенность правил."
    }

    fun applyTo(saved: StoredState): StoredState {
        val all = saved.rules.filterNot { it.profileId == owner } + edit.rules
        val removed = edit.baseline.mapTo(hashSetOf()) { it.id } - ids
        val result = saved.copy(rules = all, rulePositions = saved.rulePositions - removed)
        if (!moved && !extrasChanged && removed.isEmpty()) return result
        val layout = if (moved) edit.layout else VpnRuleLayout.read(saved, owner)
        return VpnRuleLayout.write(result, owner, layout, edit.extras.takeIf { extrasChanged })
    }
}
