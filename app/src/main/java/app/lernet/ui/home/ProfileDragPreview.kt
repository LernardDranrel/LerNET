package app.lernet.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.lernet.R
import app.lernet.config.model.LibraryLabels
import app.lernet.ui.controls.InstrumentLamp
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.icons.LerNetSymbols
import kotlin.math.roundToInt

/** The entire top row is a target. Its controls give way to a single socket during a drag. */
@Composable
internal fun ShelfDock(folder: Boolean, over: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("library_dock"),
        color = if (over) LightGuide.selection else LightGuide.well, shape = InstrumentShapes.small,
        border = BorderStroke(1.dp, if (over) LightGuide.accent else LightGuide.outline)
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            LibraryMediaGlyph(folder)
            Text(
                "Вставить в пульт", Modifier.weight(1f), color = LightGuide.ink,
                style = MaterialTheme.typography.labelLarge
            )
            InstrumentLamp(if (over) LightGuide.success else LightGuide.muted)
        }
    }
}

@Composable
internal fun ProfileDragPreview(
    drag: ProfileDrag,
    bounds: Rect,
    docked: Boolean,
    drop: DrawerDrop?,
    zone: DrawerDropZone?,
    names: LibraryLabels,
) {
    val density = LocalDensity.current
    val width = with(density) { bounds.width.toDp().coerceIn(120.dp, 250.dp) }
    val maxX = (bounds.width - with(density) { width.toPx() }).coerceAtLeast(0f)
    val freeX = drag.pointer.x - bounds.left - drag.grabOffset.x
    val snapX = zone?.let { it.bounds.left - bounds.left + with(density) { 8.dp.toPx() } }
    val targetX = (snapX ?: freeX).coerceIn(0f, maxX)
    val x = if (LocalInstrumentMotionReduced.current) targetX else animateFloatAsState(targetX, label = "profile-drag-snap").value
    var height by remember { mutableIntStateOf(0) }
    val hint = landingHint(drag, docked, drop, zone, names)
    Surface(
        modifier = Modifier
            .offset {
                val gap = 6.dp.toPx()
                val above = (zone?.bounds?.top ?: 0f) - bounds.top - gap - height
                val preferred = when {
                    docked -> gap
                    zone == null -> drag.pointer.y - bounds.top - drag.grabOffset.y
                    above >= 0f -> above
                    else -> zone.bounds.bottom - bounds.top + gap
                }
                val top = preferred.coerceIn(0f, (bounds.height - height).coerceAtLeast(0f))
                IntOffset(x.roundToInt(), top.roundToInt())
            }
            .onSizeChanged { height = it.height }
            .width(width)
            .testTag("library_drag_preview")
            .zIndex(2f),
        color = LightGuide.panel,
        shape = InstrumentShapes.medium,
        border = BorderStroke(1.dp, if (docked || drop != null) LightGuide.accent else LightGuide.outline),
        shadowElevation = 10.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(LerNetSymbols.drag(), contentDescription = null, tint = LightGuide.muted)
            Column {
                Text(
                    drag.name, color = LightGuide.ink, style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(
                    hint, style = MaterialTheme.typography.labelMedium, color = LightGuide.accent,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun landingHint(
    drag: ProfileDrag,
    docked: Boolean,
    drop: DrawerDrop?,
    zone: DrawerDropZone?,
    names: LibraryLabels,
): String {
    val adjacent = zone?.profileId?.let(names.profiles::get)
    return when {
        docked -> "Отпустите для выбора"
        !drag.canMove -> "Перетащите к пульту вверху"
        drop == null -> stringResource(R.string.drawer_drag_target_hint)
        adjacent != null -> (if (drop.after) "После " else "Перед ") + adjacent
        drop.groupId == null -> stringResource(R.string.drawer_ungrouped)
        else -> "В папку «${names.folders[drop.groupId].orEmpty()}»"
    }
}
