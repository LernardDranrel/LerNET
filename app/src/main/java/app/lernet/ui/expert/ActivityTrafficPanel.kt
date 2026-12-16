package app.lernet.ui.expert

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.FlowTrafficRate
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.FlowTransferKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.routes.InstalledApplicationIcon
import kotlinx.coroutines.launch

@Composable
internal fun ActivityTrafficRow(
    connection: ExpertConnectionObservation,
    runtime: ExpertRuntimeState,
    rates: Map<String, FlowTrafficRate>,
    now: Long,
    onDetails: (Boolean) -> Unit,
) {
    val details = stringResource(R.string.expert_flow_details)
    val status = FlowStatus.read(connection.active, connection.state, connection.errorReason, connection.observedAtMs, now)
    PanelCard(
        Modifier.testTag("flow_record").clip(InstrumentShapes.medium).clickable(
            role = Role.Button,
            onClickLabel = details,
            onClick = { onDetails(false) }
        )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstalledApplicationIcon(connection.packageNames.singleOrNull())
            Text(
                connection.application ?: stringResource(R.string.expert_unknown_app),
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            Text("›", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
        }
        Text(
            recordedEndpoint(connection.destination, connection.destinationPort),
            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "${connection.network ?: stringResource(R.string.expert_value_unknown)} · " +
                "${connectionStateTitle(status)} · ${connection.decision}",
            color = when (status) {
                FlowStatus.FAILED -> MaterialTheme.colorScheme.error
                FlowStatus.STALE, FlowStatus.PENDING -> MaterialTheme.colorScheme.tertiary
                else -> Color.Unspecified
            },
            style = MaterialTheme.typography.bodySmall
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    ExpertWords.volume(
                        connection.uploadedBytes,
                        connection.downloadedBytes,
                        connection.countersKnown
                    ),
                    style = MaterialTheme.typography.labelSmall
                )
                rates[connection.id]?.takeIf {
                    connection.active == true &&
                        FlowStatus.fresh(connection.observedAtMs, now) &&
                        connection.identity == runtime.tun
                }?.let {
                    Text(ExpertWords.eventsRate(it.upload, it.download), style = MaterialTheme.typography.labelSmall)
                }
                val elapsed = FlowStatus.elapsedMs(
                    connection.startedAtMs, connection.active, connection.observedAtMs, connection.closedAtMs, now
                )
                Text(
                    if (elapsed == null) {
                        stringResource(R.string.expert_flow_unknown_duration)
                    } else {
                        stringResource(R.string.expert_flow_duration, elapsed / 1_000)
                    },
                    style = MaterialTheme.typography.labelSmall
                )
            }
            FlowTransferKey(connection.inspection) { onDetails(true) }
        }
    }
}

@Composable
internal fun ActivityTrafficPanel(
    title: String,
    flows: List<ExpertConnectionObservation>,
    modifier: Modifier,
    identity: Any?,
    anyRecorded: Boolean = flows.isNotEmpty(),
    row: @Composable (ExpertConnectionObservation) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var live by rememberSaveable(identity) { mutableStateOf(true) }
    val scrollable by remember(list) { derivedStateOf { list.canScrollBackward || list.canScrollForward } }
    LaunchedEffect(list.interactionSource) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start && scrollable) live = false }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
            .collect { moved -> if (moved) live = false }
    }
    LaunchedEffect(live, flows.firstOrNull()?.id) { if (live) list.scrollToItem(0) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("$title · ${flows.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            InstrumentChoice(live, {
                if (live) {
                    live = false
                } else {
                    scope.launch {
                        list.scrollToItem(0)
                        live = true
                    }
                }
            }, modifier = Modifier.testTag("flow_follow"), label = {
                Text(
                    if (live) ExpertWords.FOLLOW_ON_CHIP else ExpertWords.FOLLOW_OFF_CHIP
                )
            })
        }
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxWidth().padding(end = if (scrollable) 45.dp else 0.dp).testTag("flow_list"), state = list,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (flows.isEmpty()) {
                    item {
                        Text(
                            if (anyRecorded) {
                                ExpertWords.ACTIVITY_NO_MATCH
                            } else {
                                stringResource(
                                    R.string.expert_activity_empty
                                )
                            }
                        )
                    }
                }
                items(flows, key = { "${it.identity}:${it.id}" }) { row(it) }
            }
            if (scrollable) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                    ActivityScrollRail(list) { live = false }
                }
            }
        }
        Text(
            if (live) ExpertWords.FOLLOW_ON else ExpertWords.FOLLOW_OFF,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun ActivityScrollRail(list: LazyListState, suspendFollow: () -> Unit) {
    val scope = rememberCoroutineScope()
    val color = MaterialTheme.colorScheme.primary
    fun jump(index: Int): Boolean {
        val count = list.layoutInfo.totalItemsCount
        if (count < 1) return false
        suspendFollow()
        scope.launch { list.scrollToItem(index.coerceIn(0, count - 1)) }
        return true
    }
    Canvas(
        Modifier.width(48.dp).fillMaxHeight().testTag("flow_scroll_rail").semantics {
            contentDescription = "Прокрутка списка соединений"
            progressBarRangeInfo = ProgressBarRangeInfo(
                list.firstVisibleItemIndex.toFloat(),
                0f..(list.layoutInfo.totalItemsCount - 1).coerceAtLeast(1).toFloat()
            )
            setProgress { target -> target.isFinite() && jump(target.toInt()) }
        }.onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val start = list.firstVisibleItemIndex
            val step = (list.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
            when (it.key) {
                Key.MoveHome -> jump(0)
                Key.MoveEnd -> jump(list.layoutInfo.totalItemsCount - 1)
                Key.DirectionUp -> jump(start - 1)
                Key.DirectionDown -> jump(start + 1)
                Key.PageUp -> jump(start - step)
                Key.PageDown -> jump(start + step)
                else -> false
            }
        }.focusable().pointerInput(list) {
            detectTapGestures { point ->
                jump((point.y / size.height.coerceAtLeast(1) * (list.layoutInfo.totalItemsCount - 1)).toInt())
            }
        }.pointerInput(list) {
            var target = 0f
            detectVerticalDragGestures(onDragStart = { position ->
                target = position.y
            }, onVerticalDrag = { change, delta ->
                change.consume()
                target = (target + delta).coerceIn(0f, size.height.toFloat())
                jump((target / size.height.coerceAtLeast(1) * (list.layoutInfo.totalItemsCount - 1)).toInt())
            })
        }
    ) {
        val info = list.layoutInfo
        if (info.totalItemsCount > 0) {
            val ratio = (info.visibleItemsInfo.size.toFloat() / info.totalItemsCount).coerceIn(0f, 1f)
            val thumb = (size.height * ratio).coerceAtLeast(36.dp.toPx()).coerceAtMost(size.height)
            val fraction = list.firstVisibleItemIndex.toFloat() / (info.totalItemsCount - info.visibleItemsInfo.size).coerceAtLeast(1)
            drawRoundRect(
                color.copy(alpha = .12f), Offset(size.width / 2 - 2.dp.toPx(), 0f),
                Size(4.dp.toPx(), size.height), CornerRadius(4.dp.toPx())
            )
            drawRoundRect(
                color.copy(alpha = .7f),
                Offset(
                    size.width / 2 - 3.dp.toPx(),
                    (size.height - thumb) * fraction.coerceIn(0f, 1f)
                ),
                Size(6.dp.toPx(), thumb), CornerRadius(4.dp.toPx())
            )
        }
    }
}
