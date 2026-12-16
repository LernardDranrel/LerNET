package app.lernet.ui.controls

import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.TransferCodec
import app.lernet.routing.policy.PolicyTarget

private data class Summary(
    val rules: Int,
    val channels: Int,
    val disabled: Int,
    val detached: Int,
    val direct: Int,
    val redirects: Int,
    val protected: Int,
    val pins: Int,
)

private fun RouteScheme.summary(): Summary {
    val items = rules.orEmpty()
    val nodes = tree?.nodes.orEmpty()
    val named = (items.map { it.pipeName } + layout.keys.filter { it.startsWith("pipe:") }.map { it.removePrefix("pipe:") })
        .filter(String::isNotBlank).distinct()
    return Summary(
        count, if (expert) channels.size else named.size,
        items.count { !it.enabled } + nodes.count { !it.enabled },
        items.count { it.parentId == TransferCodec.ORPHAN_PARENT } + nodes.count { it.detached },
        items.count { it.action.equals("direct", true) } + nodes.count { it.target == PolicyTarget.Direct },
        nodes.count { it.redirect != null }, nodes.count { it.protected },
        tree?.positions?.size ?: layout.keys.count { it.startsWith("pin:") }
    )
}

internal data class SchemeComparison(val before: RouteScheme, val after: RouteScheme, val rows: List<Triple<String, Int, Int>>)

internal fun compareSchemes(before: RouteScheme, after: RouteScheme): SchemeComparison {
    val a = before.summary()
    val b = after.summary()
    return SchemeComparison(
        before, after,
        buildList {
            fun row(label: String, old: Int, new: Int, always: Boolean = false) {
                if (always || old != 0 || new != 0) add(Triple(label, old, new))
            }
            row("Правила", a.rules, b.rules, always = true)
            row("Каналы", a.channels, b.channels)
            row("Правила «Напрямую»", a.direct, b.direct)
            row("С защитой", a.protected, b.protected)
            row("Переадресации", a.redirects, b.redirects)
            row("Выключены", a.disabled, b.disabled)
            row("Отсоединённые ветки", a.detached, b.detached)
            row("Закреплённые узлы", a.pins, b.pins)
        }
    )
}
