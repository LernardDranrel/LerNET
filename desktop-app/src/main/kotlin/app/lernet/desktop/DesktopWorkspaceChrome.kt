package app.lernet.desktop

import app.lernet.ui.controls.InstrumentKey

import androidx.compose.foundation.border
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.WorkspaceModeSwitch

/** Global status shown in the window strip on every page (G1): the same words on both platforms. */
internal data class WorkspaceStatus(val text: String, val tone: StatusTone = StatusTone.NEUTRAL)

internal enum class StatusTone { NEUTRAL, OK, PROGRESS, PROBLEM, HOLD }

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
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(52.dp).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        val switchWidth = minOf(maxWidth, 204.dp)
        val sideWidth = (maxWidth - switchWidth) / 2 - 12.dp
        if (showBrand && sideWidth >= 98.dp) {
            WorkspaceBrand(Modifier.align(Alignment.CenterStart))
        }
        WorkspaceModeSwitch(
            expert, "VPN", "Эксперт", "Режим работы", onSelect,
            modifier = Modifier.width(switchWidth),
            reducedMotion = reducedMotion,
        )
        if (status != null && status.text.isNotBlank() && sideWidth >= 84.dp) {
            val color = when (status.tone) {
                StatusTone.OK -> LightGuide.success
                StatusTone.PROGRESS -> LightGuide.accent
                StatusTone.PROBLEM -> LightGuide.problem
                StatusTone.HOLD -> LightGuide.hold
                StatusTone.NEUTRAL -> LightGuide.muted
            }
            Row(
                Modifier.align(Alignment.CenterEnd).widthIn(max = minOf(300.dp, sideWidth))
                    .then(if (onStatusClick != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onStatusClick) else Modifier)
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(7.dp).background(color, CircleShape))
                Text(status.text, color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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
    onOpenNetwork: () -> Unit,
    width: androidx.compose.ui.unit.Dp = 196.dp,
    title: String = "LerNET",
    showBrand: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.width(width).fillMaxHeight().background(MaterialTheme.colorScheme.surface)
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 24.dp),
    ) {
        if (showBrand) {
            WorkspaceBrand(title = title, subtitle = true)
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.weight(1f)) { content() }
        Spacer(Modifier.height(12.dp))
        InstrumentKey(onClick = onOpenNetwork, modifier = Modifier.fillMaxWidth()) { Text("Анализ сети ↗", fontSize = 12.sp) }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))
        Text("LerNET v$APP_VERSION", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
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
    val shape = RoundedCornerShape(6.dp)
    val color = when {
        lifted -> LightGuide.elevated
        selected || target -> LightGuide.selection
        else -> androidx.compose.ui.graphics.Color.Transparent
    }
    Column(modifier.background(color, shape).then(
        if (target || selected) Modifier.border(1.dp, if (target) LightGuide.success else LightGuide.bevel, shape)
        else Modifier
    ), content = content)
}
