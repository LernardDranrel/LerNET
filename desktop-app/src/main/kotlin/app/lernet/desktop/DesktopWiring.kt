package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteChannelSource
import app.lernet.ui.controls.RouteChannelSources

internal class DesktopWireTools(
    val draft: DesktopRouteDraft,
    val channels: Set<String>,
    val review: (DesktopWireChange) -> Unit,
)

internal class WireToolbar(
    val choose: () -> Unit,
    val finish: () -> Unit,
    val selected: InspectedWire? = null,
    val dialogOpen: Boolean = false,
)

internal class InspectedWire(
    val wire: ExistingWire,
    val clear: () -> Unit,
    val disconnect: () -> Unit,
) {
    val label get() = wire.row.path
}

internal data class ExistingWire(
    val ends: Pair<String, String>,
    val node: StoredRule,
    val channel: String?,
    val row: RouteChannelSource,
)

/** Two branches may have the same title. Keep one actual condition in the review and the copper selection. */
private fun wireTitle(rule: StoredRule): String {
    val name = displayTitle(rule)
    val match = rule.asBranch().conditions.blocks.firstNotNullOfOrNull { it.displayValues().firstOrNull() }
    return if (match.isNullOrBlank() || name.contains(match, ignoreCase = true)) name else "$name · $match"
}

/** Only the attached tree is visible electrically. Hidden descendants still count as children. */
internal class DesktopWirePlan(
    val draft: DesktopRouteDraft,
    val channels: Set<String>,
    sourceId: String?,
) {
    private val attached = RouteTree.keepAttached(draft.rules, StoredRule::id, StoredRule::parentId)
    private val byId = attached.associateBy { it.id }
    private val source = byId[sourceId]
    val key = sourceId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    val title = source?.let(::wireTitle) ?: "Весь трафик"
    val label = "Куда подключить «$title»?"
    private val changes = linkedMapOf<String, () -> DesktopWireChange>()
    val choices = buildList {
        if (sourceId != null && source == null) return@buildList
        if (source != null && attached.none { it.parentId == source.id }) {
            for (name in channels) {
                if (name.isBlank() || source.action.equals("PROXY", true) && source.pipeName == name) continue
                val port = PolicyCanvasKeys.channel(name)
                changes[port] = { JoinWire(draft, source, channel = name) }
                add(RouteChannelSource(port, "Канал · $name", emptyList()))
            }
        }
        val ancestors = path(source).mapTo(hashSetOf()) { it.id }
        for (row in attached) {
            if (row.id in ancestors || row.parentId == sourceId || DesktopRouteTree.isElse(row)) continue
            val chain = path(row)
            val port = PolicyCanvasKeys.node(row.id)
            val route = chain.joinToString("  ›  ", transform = ::displayTitle)
            changes[port] = { JoinWire(draft, source, branch = row) }
            add(
                RouteChannelSource(
                    port, "Вложить правило · $route",
                    row.asBranch().conditions.blocks.flatMap { it.displayValues() },
                    if (chain.any { !it.enabled }) "Ветка выключена" else null
                )
            )
        }
    }
    val inputs = choices.associate { it.id to "Вход · ${it.path}" }

    private fun path(row: StoredRule?): List<StoredRule> {
        val chain = mutableListOf<StoredRule>()
        val seen = hashSetOf<String>()
        var node = row
        while (node != null && seen.add(node.id)) {
            chain += node
            node = byId[node.parentId]
        }
        return chain.asReversed()
    }

    fun request(port: String): DesktopWireChange? = changes[port]?.invoke()

    val existing by lazy {
        val parents = attached.mapNotNullTo(hashSetOf()) { it.parentId }
        buildMap {
            for (node in attached) {
                val key = PolicyCanvasKeys.node(node.id)
                val from = node.parentId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
                val ancestry = path(node)
                val title = ancestry.joinToString(" › ", transform = ::wireTitle)
                val values = node.asBranch().conditions.blocks.flatMap { it.displayValues() }
                val inactive = if (ancestry.any { !it.enabled }) "Ветка выключена" else null
                val branch = RouteChannelSource("branch:${node.id}", "Весь трафик › $title", values, inactive)
                put(from to key, ExistingWire(from to key, node, null, branch))
                val pipe = node.pipeName
                if (node.id in parents || !node.action.equals("PROXY", true) || pipe.isBlank() || pipe !in channels) continue
                val ends = key to PolicyCanvasKeys.channel(pipe)
                val socket = RouteChannelSource("pipe:${node.id}", "$title → Канал · $pipe", values, inactive)
                put(ends, ExistingWire(ends, node, pipe, socket))
            }
        }
    }

    fun disconnect(wire: ExistingWire): DesktopWireChange? =
        if (existing[wire.ends] == wire) DisconnectWire(draft, wire) else null
}

/** Keep an old dialog from changing a later edit to the same rule, even when the owner didn't change. */
internal sealed interface DesktopWireChange {
    val unplug: String
    val title: String
    val detail: String
    val confirm: String
    fun edit(now: DesktopRouteDraft, available: Set<String>): DesktopRouteTree.Edit
}

private fun changedBoard(now: DesktopRouteDraft) =
    DesktopRouteTree.Edit(now.rules, "Схема изменилась. Выберите соединение ещё раз.")

private class JoinWire(
    private val before: DesktopRouteDraft,
    private val source: StoredRule?,
    private val branch: StoredRule? = null,
    private val channel: String? = null,
) : DesktopWireChange {
    override val unplug = if (channel == null) "" else source?.pipeName.orEmpty()
    override val title = if (channel != null) "Изменить выход?" else "Перенести ветку?"
    override val confirm = "Соединить"
    private val parent = source?.let { "«${wireTitle(it)}»" } ?: "«Весь трафик»"
    override val detail = when {
        channel != null && source != null ->
            "Сейчас $parent — ${actionLabelDesktop(source)}. После применения схемы трафик пойдёт через канал «$channel»."
        branch != null -> buildString {
            append("Перенесём «${wireTitle(branch)}» вместе с дочерними правилами в $parent.")
            if (source != null && before.rules.none { it.parentId == source.id }) {
                append(" Прежний выход «${actionLabelDesktop(source)}» останется в «Иначе».")
            }
        }
        else -> ""
    }

    override fun edit(now: DesktopRouteDraft, available: Set<String>): DesktopRouteTree.Edit {
        if (before != now || !stillAvailable(now, available)) return changedBoard(now)
        val changed = if (channel != null && source != null) {
            source.copy(action = "PROXY", pipeName = channel)
        } else {
            branch?.copy(parentId = source?.id, sortIndex = Int.MAX_VALUE) ?: return changedBoard(now)
        }
        return DesktopRouteTree.save(now.rules, changed)
    }

    private fun stillAvailable(now: DesktopRouteDraft, available: Set<String>): Boolean {
        val key = channel?.let(PolicyCanvasKeys::channel) ?: branch?.id?.let(PolicyCanvasKeys::node) ?: return false
        val valid = DesktopWirePlan(now, available, source?.id).request(key) as? JoinWire ?: return false
        return source == valid.source && branch == valid.branch && channel == valid.channel
    }
}

private class DisconnectWire(
    private val before: DesktopRouteDraft,
    private val wire: ExistingWire,
) : DesktopWireChange {
    private val rule = wire.node
    override val unplug = wire.channel.orEmpty()
    override val title = if (wire.channel != null) "Отсоединить выход?" else "Снять ветку со схемы?"
    override val confirm = "Отсоединить"

    // The fallback inspected below is the same one that will be installed after the confirmation.
    private val result = if (wire.channel != null) {
        DesktopRouteTree.Edit(
            before.rules.map { if (it.id == rule.id) it.copy(pipeName = "") else it },
        )
    } else {
        DesktopRouteTree.detach(before.rules, rule.id, replaceOtherwise = true)
    }

    override val detail = buildString {
        append(wire.row.path)
        append("\n\n")
        when {
            result.error != null -> append(result.error)
            wire.channel != null ->
                append("Правило останется на схеме. Вместо канала «${wire.channel}» будет использоваться основной выход VPN.")
            else -> {
                append(
                    "Ветка и её дочерние правила останутся в разделе «Вне схемы». После применения они не будут участвовать в выборе пути."
                )
                if (DesktopRouteTree.isElse(rule)) {
                    val fallback = result.rules.single {
                        it.profileId == rule.profileId &&
                            it.parentId == rule.parentId &&
                            DesktopRouteTree.isElse(it)
                    }
                    append("\n\nНовое «Иначе» на этом уровне — ${actionLabelDesktop(fallback)}.")
                }
            }
        }
    }

    override fun edit(now: DesktopRouteDraft, available: Set<String>): DesktopRouteTree.Edit {
        if (before != now || DesktopWirePlan(now, available, null).existing[wire.ends] != wire) return changedBoard(now)
        return result
    }
}

@Composable
internal fun WireInputPicker(
    plan: DesktopWirePlan,
    join: (String) -> Unit,
    existing: (() -> Unit)?,
    close: () -> Unit,
) {
    InstrumentDialog(
        close, title = {
            Text(plan.label, Modifier.testTag("wire_inputs_title"), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }, text = {
            RouteChannelSources(
                plan.choices, { target ->
                    close()
                    join(target)
                },
                emptyMessage = "Подходящих входов нет. Выберите другую плату или добавьте правило.",
                searchLabel = "Правило, условие или канал"
            )
        }, confirmButton = {
            InstrumentAuxKey(close, Modifier.testTag("wire_inputs_close")) { Text("Отмена") }
        },
        dismissButton = existing?.let { show ->
            { InstrumentAuxKey(show, Modifier.testTag("wire_existing")) { Text("Уже соединены") } }
        }
    )
}

@Composable
internal fun ExistingWirePicker(
    choices: List<ExistingWire>,
    select: (ExistingWire) -> Unit,
    close: () -> Unit,
) {
    InstrumentDialog(close, title = { Text("Какое соединение?") }, text = {
        RouteChannelSources(choices.map { it.row }, { key ->
            choices.singleOrNull { it.row.id == key }?.let(select)
        }, searchLabel = "Правило, условие или канал")
    }, confirmButton = {
        InstrumentAuxKey(close, Modifier.testTag("wire_existing_close")) { Text("Отмена") }
    })
}

@Composable
internal fun WireChangeDialog(change: DesktopWireChange, close: () -> Unit, apply: () -> Unit) {
    InstrumentDialog(close, title = { Text(change.title) }, scroll = rememberScrollState(), text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(change.detail)
            Text(
                "Изменится только черновик. До сохранения можно отменить действие.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
            )
        }
    }, confirmButton = {
        InstrumentCommand(apply, Modifier.testTag("wire_place")) { Text(change.confirm) }
    }, dismissButton = {
        InstrumentAuxKey(close, Modifier.testTag("wire_stay")) { Text("Отмена") }
    })
}
