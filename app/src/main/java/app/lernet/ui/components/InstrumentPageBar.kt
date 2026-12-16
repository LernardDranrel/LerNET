package app.lernet.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentRail

/** Navigation stays on the title row. A crowded command bank gets its own row. */
@Composable
internal fun InstrumentPageBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit,
    minimumTitleWidth: Dp = 132.dp,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(
        Modifier.fillMaxWidth().instrumentRail().windowInsetsPadding(
            WindowInsets.statusBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
        )
    ) {
        Layout(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), content = {
            Box { navigationIcon() }
            Box { ProvideTextStyle(MaterialTheme.typography.titleLarge) { title() } }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }) { slots, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val nav = slots[0].measure(loose)
            val tools = slots[2].measure(loose)
            val gap = 8.dp.roundToPx()
            val free = (constraints.maxWidth - nav.width - gap).coerceAtLeast(0)
            val stack = tools.width > 0 && free - tools.width - gap < (minimumTitleWidth * fontScale).roundToPx()
            val titleWidth = if (stack || tools.width == 0) free else (free - tools.width - gap).coerceAtLeast(0)
            val heading = slots[1].measure(loose.copy(maxWidth = titleWidth))
            val line = maxOf(44.dp.roundToPx(), nav.height, heading.height, if (stack) 0 else tools.height)
            val toolsY = if (stack) line + 4.dp.roundToPx() else (line - tools.height) / 2
            layout(constraints.maxWidth, if (stack) toolsY + tools.height else line) {
                nav.placeRelative(0, (line - nav.height) / 2)
                heading.placeRelative(nav.width + gap, (line - heading.height) / 2)
                tools.placeRelative(constraints.maxWidth - tools.width, toolsY)
            }
        }
        HorizontalDivider(color = LightGuide.outlineMuted)
    }
}
