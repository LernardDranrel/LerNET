package app.lernet.ui.routes

import android.content.res.Resources
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.text.SchemaWords
import app.lernet.routing.PatternSign
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.RouteChannelSource
import app.lernet.ui.controls.RouteChannelSources

/** Distinguish identically named rules at the moment the user joins two terminals. */
internal fun wireSourceTitle(node: RuleNodeRecord, label: String, resources: Resources): String {
    if (node.isElseRule() || node.title.isBlank()) return label
    val (kind, raw) = RulePreview.firstToken(node.shownConditions()) ?: return label
    val plain = RulePreview.plain(kind, raw, resources.getString(R.string.field_geo_private))
    val shown = if (PatternSign.negated(raw)) resources.getString(R.string.field_geo_negated, plain) else plain
    return if (shown.isBlank() || label.equals(shown, true)) label else "$label · $shown"
}

private fun wireTrail(from: RuleNodeRecord, byId: Map<String, RuleNodeRecord>): List<RuleNodeRecord> {
    val path = mutableListOf<RuleNodeRecord>()
    val seen = hashSetOf<String>()
    var node: RuleNodeRecord? = from
    while (node != null && seen.add(node.id)) {
        path += node
        node = node.parentId?.let(byId::get)
    }
    return path.asReversed()
}

@Composable
internal fun wireSourcePath(source: RuleNodeRecord, rows: List<RuleNodeRecord>): String {
    val resources = LocalResources.current
    return wireTrail(source, rows.associateBy { it.id }).map { node ->
        wireSourceTitle(node, ruleHeadline(node), resources)
    }.joinToString("  ›  ")
}

/** One catalogue for the pads and the accessible alternative, independent of the viewport. */
internal class PcbWirePlan(
    private val rows: List<RuleNodeRecord>,
    selection: String?,
    channels: List<String>,
    private val titles: Map<String, String>,
    private val resources: Resources,
) {
    private val byId = rows.associateBy { it.id }
    private val parent = selection?.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)?.let(byId::get)
    val source = parent?.id?.let(CanvasIds::rule) ?: CanvasIds.ROOT
    val title = parent?.let { wireSourceTitle(it, titles.getValue(it.id), resources) } ?: SchemaWords.ROOT_TITLE

    private fun trail(from: RuleNodeRecord) = wireTrail(from, byId)

    val targets = buildMap {
        if (parent != null && rows.none { it.parentId == parent.id }) {
            for (name in channels) {
                if (parent.action.equals("proxy", true) && parent.pipeName == name) continue
                put(CanvasIds.pipe(name), resources.getString(R.string.wire_channel, name))
            }
        }
        val ancestors = parent?.let { trail(it).mapTo(hashSetOf()) { n -> n.id } }.orEmpty()
        for (row in rows) {
            if (row.id in ancestors || row.parentId == parent?.id || row.isElseRule()) continue
            put(CanvasIds.rule(row.id), resources.getString(R.string.wire_rule, titles.getValue(row.id)))
        }
    }

    fun connection(edge: SchemaEdge): RouteChannelSource {
        val pipe = edge.kind == SchemaEdgeKind.PIPE
        val rule = if (pipe) edge.fromId else edge.toId
        val node = byId.getValue(CanvasIds.ruleKey(rule))
        val path = trail(node)
        val label = path.joinToString("  ›  ") { wireSourceTitle(it, titles.getValue(it.id), resources) }
        val destination = if (pipe) resources.getString(R.string.wire_channel, CanvasIds.pipeKey(edge.toId)) else null
        return RouteChannelSource(
            id = if (pipe) "pipe:${node.id}" else "branch:${node.id}",
            path = if (destination != null) "$label  →  $destination" else "${SchemaWords.ROOT_TITLE}  ›  $label",
            tokens = node.shownConditions().blocks.flatMap { it.displayValues() },
            inactive = if (path.any { !it.enabled }) resources.getString(R.string.wire_source_off) else null,
        )
    }

    fun choices() = targets.map { (id, name) ->
        val row = id.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)?.let(byId::get)
        if (row == null) {
            RouteChannelSource(id, name, emptyList())
        } else {
            val path = trail(row)
            val prefix = path.dropLast(1).joinToString("  ›  ") { titles.getValue(it.id) }
            RouteChannelSource(
                id, if (prefix.isEmpty()) name else "$name  ·  $prefix",
                row.shownConditions().blocks.flatMap { it.displayValues() },
                if (path.any { !it.enabled }) resources.getString(R.string.wire_source_off) else null
            )
        }
    }
}

@Composable
internal fun WireInputPicker(plan: PcbWirePlan, join: (CanvasLink) -> Unit, existing: (() -> Unit)?, close: () -> Unit) {
    InstrumentDialog(
        close, title = {
            Text(
                stringResource(R.string.wire_out, plan.title), Modifier.testTag("wire_inputs_title"), maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }, text = {
            RouteChannelSources(remember(plan) { plan.choices() }, { target ->
                close()
                join(CanvasLink(plan.source, target))
            }, emptyMessage = stringResource(R.string.wire_empty), searchLabel = stringResource(R.string.wire_filter))
        }, confirmButton = {
            InstrumentAuxKey(close, Modifier.testTag("wire_inputs_close")) { Text(stringResource(R.string.cancel)) }
        },
        dismissButton = existing?.let { show ->
            { InstrumentAuxKey(show, Modifier.testTag("wire_existing")) { Text(stringResource(R.string.wire_existing)) } }
        }
    )
}

@Composable
internal fun ExistingWirePicker(
    plan: PcbWirePlan,
    candidates: List<SchemaEdge>,
    pick: (SchemaEdge) -> Unit,
    close: () -> Unit,
) {
    val choices = remember(plan, candidates) { candidates.map { plan.connection(it) to it } }
    InstrumentDialog(close, title = { Text(stringResource(R.string.wire_pick_connection)) }, text = {
        RouteChannelSources(choices.map { it.first }, { id ->
            choices.singleOrNull { it.first.id == id }?.second?.let(pick)
        }, searchLabel = stringResource(R.string.wire_filter))
    }, confirmButton = {
        InstrumentAuxKey(close, Modifier.testTag("wire_existing_close")) { Text(stringResource(R.string.cancel)) }
    })
}
