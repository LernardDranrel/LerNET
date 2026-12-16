package app.lernet.ui.routes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.RouteChannelSource
import app.lernet.ui.controls.RouteChannelSources
import app.lernet.ui.theme.LerNetWarn

/** A named channel has one block; every attached terminal rule with that name feeds it. */
internal fun channelSources(nodes: List<RuleNodeRecord>, name: String): List<RuleNodeRecord> {
    val ids = CanvasGraph.namedPipeLinks(nodes)
        .filter { it.toId == CanvasIds.pipe(name) }
        .map { CanvasIds.ruleKey(it.fromId) }
        .toSet()
    return RouteFolders.attached(nodes).filter { it.id in ids }
}

/** Two inlets joining a ring; only shown when a channel is shared. */
@Composable
internal fun ChannelPortalMark(count: Int, modifier: Modifier = Modifier) {
    val color = LerNetWarn
    val description = stringResource(R.string.route_channel_shared, count)
    Canvas(modifier.size(18.dp).semantics { contentDescription = description }) {
        val stroke = 1.7.dp.toPx()
        val mid = size.height / 2f
        val left = size.width * .08f
        val join = size.width * .47f
        val ring = Offset(size.width * .73f, mid)
        drawLine(color, Offset(left, size.height * .2f), Offset(join, mid), stroke, StrokeCap.Round)
        drawLine(color, Offset(left, size.height * .8f), Offset(join, mid), stroke, StrokeCap.Round)
        drawLine(color, Offset(join, mid), Offset(size.width * .57f, mid), stroke, StrokeCap.Round)
        drawCircle(color, radius = size.width * .21f, center = ring, style = Stroke(stroke))
    }
}

@Composable
internal fun ChannelDetailsDialog(
    name: String,
    nodes: List<RuleNodeRecord>,
    onOpen: (String) -> Unit,
    onDelete: (() -> Unit)? = null,
    onMove: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sources = rememberChannelSources(name, nodes)
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.route_channel_title, name)) },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (sources.size > 1) ChannelPortalMark(sources.size)
                    Text(
                        stringResource(R.string.route_channel_sources, sources.size),
                        modifier = Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (onMove != null) {
                        InstrumentIconKey(
                            onMove,
                            Modifier.testTag("channel_move")
                        ) {
                            KeyIcon(
                                KeyGlyph.Locate,
                                description = stringResource(R.string.pcb_position)
                            )
                        }
                    }
                }
                RouteChannelSources(sources, {
                    onDismiss()
                    onOpen(it)
                }, Modifier.weight(1f, fill = false))
            }
        },
        confirmButton = {
            InstrumentAuxKey(
                onClick = onDismiss,
                modifier = Modifier.testTag("channel_source_close")
            ) { Text(stringResource(R.string.close)) }
        },
        dismissButton = onDelete?.let { remove ->
            {
                InstrumentAuxKey(
                    onClick = remove,
                    modifier = Modifier.testTag("channel_unused_delete")
                ) { Text(stringResource(R.string.route_pipe_delete)) }
            }
        },
    )
}

@Composable
private fun rememberChannelSources(name: String, nodes: List<RuleNodeRecord>): List<RouteChannelSource> {
    val otherwise = stringResource(R.string.rule_else_name)
    val fallback = stringResource(R.string.rule_fallback_name)
    val windows = stringResource(R.string.route_windows_only)
    val off = stringResource(R.string.wire_source_off)
    return remember(name, nodes, otherwise, fallback, windows, off) {
        val byId = nodes.associateBy { it.id }
        val conditions = nodes.associate { it.id to it.shownConditions() }
        val headings = nodes.associate { rule ->
            rule.id to RulePreview.displayTitle(
                rule.title, rule.isElseRule(), otherwise, fallback, RulePreview.firstToken(conditions.getValue(rule.id))?.second,
            )
        }
        val inactive = androidInactiveRuleIds(nodes)
        channelSources(nodes, name).map { source ->
            val trail = mutableListOf<RuleNodeRecord>()
            var current: RuleNodeRecord? = source
            val visited = hashSetOf<String>()
            while (current != null && visited.add(current.id)) {
                trail += current
                current = current.parentId?.let(byId::get)
            }
            RouteChannelSource(
                source.id, trail.asReversed().joinToString("  ›  ") { headings.getValue(it.id) },
                conditions.getValue(source.id).blocks.flatMap { it.displayValues() },
                when {
                    source.id in inactive -> windows
                    trail.any { !it.enabled } -> off
                    else -> null
                }
            )
        }
    }
}
