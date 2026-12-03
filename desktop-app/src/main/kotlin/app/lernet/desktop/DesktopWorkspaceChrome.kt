package app.lernet.desktop

import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.controls.libraryObjectSurface

import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.WorkspaceModeSwitch

/** Global status shown in the window strip on every page (G1): the same words on both platforms. */
internal data class WorkspaceStatus(val text: String, val tone: StatusTone = StatusTone.NEUTRAL)

internal enum class StatusTone { NEUTRAL, OK, PROGRESS, PROBLEM, HOLD }

internal data class DesktopHeaderActions(
    val library: (() -> Unit)? = null,
    val inspector: (() -> Unit)? = null,
    val settings: (() -> Unit)? = null,
    val libraryDocked: Boolean = false,
    val inspectorDocked: Boolean = false,
)

internal val LocalDesktopHeaderActions = androidx.compose.runtime.staticCompositionLocalOf { DesktopHeaderActions() }

/** Presentation only: selecting a workspace never starts or stops the network. */
@Composable
internal fun DesktopModeTabs(
    expert: Boolean,
    onSelect: (Boolean) -> Unit,
    status: WorkspaceStatus? = null,
    reducedMotion: Boolean = false,
    onStatusClick: (() -> Unit)? = null,
    showBrand: Boolean = false,
) {
    val actions = LocalDesktopHeaderActions.current
    Column(Modifier.fillMaxWidth().instrumentRail().testTag("workspace_header")) {
      BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 13.dp, vertical = 4.dp), contentAlignment = Alignment.Center,
      ) {
        val rightKeys = listOfNotNull(actions.inspector, actions.settings).size
        val keysWidth = (rightKeys * 40).dp
        val labelScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val switchWidth = (maxWidth - (keysWidth + 6.dp) * 2).coerceIn(88.dp, 162.dp * labelScale)
        val sideWidth = ((maxWidth - switchWidth) / 2 - 6.dp).coerceAtLeast(0.dp)
        Row(Modifier.align(Alignment.CenterStart).widthIn(max = sideWidth), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            actions.library?.let { PanelToggle(true, actions.libraryDocked, it) }
            if (showBrand && sideWidth >= if (actions.library == null) 78.dp else 122.dp) WorkspaceBrand()
        }
        WorkspaceModeSwitch(
            expert, "VPN", "Эксперт", "Режим работы", onSelect,
            modifier = Modifier.width(switchWidth),
            minSegmentHeight = 28.dp, reducedMotion = reducedMotion,
        )
        Row(Modifier.align(Alignment.CenterEnd).widthIn(max = sideWidth), horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
        val statusWidth = sideWidth - keysWidth
        if (status != null && status.text.isNotBlank() && statusWidth >= 32.dp) {
            val color = when (status.tone) {
                StatusTone.OK -> LightGuide.success
                StatusTone.PROGRESS -> LightGuide.accent
                StatusTone.PROBLEM -> LightGuide.problem
                StatusTone.HOLD -> LightGuide.hold
                StatusTone.NEUTRAL -> LightGuide.muted
            }
            Row(
                Modifier.widthIn(max = minOf(145.dp, statusWidth)).background(LightGuide.well, InstrumentShapes.small)
                    .border(1.dp, LightGuide.rim, InstrumentShapes.small).semantics { contentDescription = status.text }
                    .then(if (onStatusClick != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onStatusClick) else Modifier)
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(7.dp).background(color, CircleShape))
                if (statusWidth >= 78.dp) Text(status.text, color = LightGuide.ink, fontSize = 11.sp,
                    lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        actions.inspector?.let { PanelToggle(false, actions.inspectorDocked, it) }
        actions.settings?.let { open -> InstrumentIconKey(open, Modifier.size(36.dp).testTag("top_settings")
            .semantics { contentDescription = "Настройки" }) { SettingsGlyph() } }
        }
      }
      HorizontalDivider(color = LightGuide.rim)
    }
}

@Composable
private fun SettingsGlyph() {
    Canvas(Modifier.size(17.dp)) {
        val teeth = Path()
        for (i in 0 until 32) {
            val angle = (i - .5) * Math.PI / 16
            val radius = size.minDimension * if (i % 4 in 1..2) .45f else .34f
            val x = center.x + kotlin.math.cos(angle).toFloat() * radius
            val y = center.y + kotlin.math.sin(angle).toFloat() * radius
            if (i == 0) teeth.moveTo(x, y) else teeth.lineTo(x, y)
        }
        teeth.close()
        drawPath(teeth, LightGuide.ink, style = Stroke(1.25.dp.toPx()))
        drawCircle(LightGuide.ink, size.minDimension * .16f, style = Stroke(1.25.dp.toPx()))
    }
}

@Composable
private fun WorkspaceBrand(modifier: Modifier = Modifier, title: String = "LerNET", subtitle: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(
            Modifier.size(29.dp).background(LightGuide.background, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) { Text("L", color = LightGuide.ink, fontSize = 17.sp, fontWeight = FontWeight.Black) }
        Column {
            Text(title, color = LightGuide.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle) Text("для Windows", color = LightGuide.muted, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun DesktopWorkspaceSidebar(
    width: androidx.compose.ui.unit.Dp = 196.dp,
    title: String = "LerNET",
    showBrand: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.width(width).fillMaxHeight().instrumentRail().testTag("workspace_library")) {
      Column(Modifier.fillMaxWidth().fillMaxHeight().padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
        if (showBrand) {
            WorkspaceBrand(title = title, subtitle = true)
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.weight(1f)) { content() }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = LightGuide.rim)
        Spacer(Modifier.height(7.dp))
        Text("LerNET v$APP_VERSION", color = LightGuide.muted, fontSize = 11.sp)
      }
      VerticalDivider(Modifier.align(Alignment.CenterEnd), color = LightGuide.rim)
    }
}

@Composable
internal fun WorkspaceNavigationItem(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    badge: String? = null,
    icon: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        icon()
        Text(
            title, color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (badge != null) {
            Spacer(Modifier.weight(1f))
            Text(badge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
internal fun WorkspaceNavigationHeader(title: String) {
    Text(
        title.uppercase(), Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
    )
}


@Composable
internal fun LibraryRow(modifier: Modifier, selected: Boolean, lifted: Boolean = false, target: Boolean = false,
    content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.libraryObjectSurface(selected, lifted, target), content = content)
}
